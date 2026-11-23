#requires -Version 7.0
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# Drain both pipes concurrently without retaining unbounded provider/process output.
if (!('SmartCattle.BackupPipe' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.Text;
using System.Threading.Tasks;
namespace SmartCattle {
    public static class BackupPipe {
        public static async Task<string> Read(StreamReader reader) {
            var result = new StringBuilder();
            var buffer = new char[4096];
            int count;
            while ((count = await reader.ReadAsync(buffer, 0, buffer.Length)) > 0) {
                int keep = Math.Min(count, 65536 - result.Length);
                if (keep > 0) result.Append(buffer, 0, keep);
            }
            return result.ToString();
        }
    }
}
'@
}

function Invoke-BackupProcess {
    param([string]$FilePath, [string[]]$Arguments, [hashtable]$Environment = @{}, [int]$TimeoutSeconds = 600)
    if (![IO.Path]::IsPathFullyQualified($FilePath) -or !(Test-Path -LiteralPath $FilePath -PathType Leaf)) { throw 'Trusted absolute executable is required' }
    $start = [Diagnostics.ProcessStartInfo]::new()
    $start.FileName = $FilePath
    $start.UseShellExecute = $false
    $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true
    $start.RedirectStandardError = $true
    foreach ($arg in $Arguments) { $start.ArgumentList.Add($arg) }
    foreach ($name in @('PGPASSWORD','PGDATABASE','PGHOST','PGPORT','PGUSER','PGSERVICE','PGSERVICEFILE','PGOPTIONS','PGPASSFILE')) { [void]$start.Environment.Remove($name) }
    foreach ($name in $Environment.Keys) { $start.Environment[$name] = [string]$Environment[$name] }
    $process = [Diagnostics.Process]::new()
    $process.StartInfo = $start
    try {
        if (!$process.Start()) { throw 'Unable to start owned process' }
        $stdout = [SmartCattle.BackupPipe]::Read($process.StandardOutput)
        $stderr = [SmartCattle.BackupPipe]::Read($process.StandardError)
        if (!$process.WaitForExit($TimeoutSeconds * 1000)) {
            $process.Kill($true)
            $process.WaitForExit()
            throw 'Owned process timeout; remote PostgreSQL job must be checked separately'
        }
        $out = $stdout.GetAwaiter().GetResult()
        $err = $stderr.GetAwaiter().GetResult()
        if ($process.ExitCode -ne 0) { throw 'External process failed; output withheld to protect credentials and database content' }
        return [pscustomobject]@{ ExitCode=$process.ExitCode; Stdout=$out; Stderr=$err }
    } finally { $process.Dispose() }
}

function Resolve-BackupTool {
    param([string]$Name)
    $command = Get-Command $Name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($command) { return $command.Source }
    if ($IsWindows -and $Name -in @('age','age-keygen')) {
        $link = Join-Path ([Environment]::GetFolderPath('ProgramFiles')) "WinGet/Links/$Name.exe"
        if (Test-Path -LiteralPath $link -PathType Leaf) { return $link }
    }
    throw "Required executable unavailable: $Name"
}

function Assert-BackupIdentifier {
    param([string]$Value)
    if ($Value -cnotmatch '^[a-z][a-z0-9_]{0,62}$') { throw 'Invalid database/user identifier' }
}

function Assert-NoReparsePath {
    param([string]$Path)
    $walk = [IO.Path]::GetFullPath($Path)
    while ($walk) {
        if (Test-Path -LiteralPath $walk) {
            if ((Get-Item -LiteralPath $walk -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Reparse/junction paths are not permitted' }
        }
        $parent = [IO.Path]::GetDirectoryName($walk.TrimEnd([IO.Path]::DirectorySeparatorChar))
        if (!$parent -or $parent -eq $walk) { break }
        $walk = $parent
    }
}

function Assert-OwnedBackupPath {
    param([string]$RunRoot, [string]$CandidatePath)
    foreach ($path in @($RunRoot,$CandidatePath)) {
        if (![IO.Path]::IsPathFullyQualified($path) -or ($path -split '[\\/]') -contains '..') { throw 'Absolute non-traversing path required' }
        Assert-NoReparsePath $path
    }
    $root = [IO.Path]::GetFullPath($RunRoot).TrimEnd([IO.Path]::DirectorySeparatorChar)
    $candidate = [IO.Path]::GetFullPath($CandidatePath)
    if (!$candidate.StartsWith($root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw 'Path is outside owned run directory' }
    return $candidate
}

function Protect-BackupPath {
    param([string]$Path)
    if ($IsWindows) {
        $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
        $item = Get-Item -LiteralPath $Path -Force
        $acl = if ($item.PSIsContainer) { [Security.AccessControl.DirectorySecurity]::new() } else { [Security.AccessControl.FileSecurity]::new() }
        $acl.SetAccessRuleProtection($true,$false)
        $acl.SetOwner($sid)
        if ($item.PSIsContainer) {
            $rule = [Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
        } else { $rule = [Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','Allow') }
        $acl.AddAccessRule($rule)
        Set-Acl -LiteralPath $Path -AclObject $acl
    } else {
        $mode = if (Test-Path -LiteralPath $Path -PathType Container) { [IO.UnixFileMode]448 } else { [IO.UnixFileMode]384 }
        [IO.File]::SetUnixFileMode($Path,$mode)
    }
}

function New-OwnedBackupDirectory {
    param([string]$Root,[string]$RunId)
    if ($RunId -cnotmatch '^[a-f0-9]{32}$') { throw 'Invalid run ownership identifier' }
    if (![IO.Path]::IsPathFullyQualified($Root) -or ($Root -split '[\\/]') -contains '..') { throw 'Absolute output directory required' }
    Assert-NoReparsePath $Root
    $directory = Assert-OwnedBackupPath $Root (Join-Path $Root $RunId)
    if (Test-Path -LiteralPath $directory) { throw 'Run directory already exists' }
    [void][IO.Directory]::CreateDirectory($directory)
    Protect-BackupPath $directory
    return $directory
}

function Invoke-BackupDocker {
    param($Context,[string[]]$Arguments)
    return Invoke-BackupProcess $Context.Docker $Arguments @{} $Context.TimeoutSeconds
}

function Invoke-OwnedSql {
    param($Context,[string]$Database,[string]$Sql)
    Assert-BackupIdentifier $Database
    $args = @('exec','--env',"PGPASSFILE=$($Context.RemoteDirectory)/pgpass",'--env',"PGAPPNAME=sc_backup_$($Context.RunId)_control",'--env','PGCONNECT_TIMEOUT=10',
        $Context.ContainerId,'psql','--host=127.0.0.1','--port=5432',"--username=$($Context.User)","--dbname=$Database",'--no-password','-X','-A','-t','--set=ON_ERROR_STOP=1','--command',$Sql)
    return (Invoke-BackupDocker $Context $args).Stdout.Trim()
}

function Initialize-BackupCredential {
    param($Context)
    if ($Context.RemoteCreated) { return }
    if (!$Context.Password) { throw 'Credential is required for live execution' }
    $local = Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $Context.RunDirectory 'pgpass')
    if (Test-Path -LiteralPath $local) { throw 'Credential staging already exists' }
    Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'mkdir','-m','0700',$Context.RemoteDirectory) | Out-Null
    $Context.RemoteCreated=$true
    $pointer=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($Context.Password)
    try {
        $password=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
        if ($password -match '[\r\n]') { throw 'Credential contains unsupported line breaks' }
        $escaped=$password.Replace('\','\\').Replace(':','\:')
        # Parent directory is already protected; never write password on a command line.
        [IO.File]::WriteAllText($local,"127.0.0.1:5432:*:$($Context.User):$escaped`n",[Text.UTF8Encoding]::new($false))
        Protect-BackupPath $local
        Invoke-BackupDocker $Context @('cp',$local,"$($Context.ContainerId):$($Context.RemoteDirectory)/pgpass") | Out-Null
        Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'chmod','600',"$($Context.RemoteDirectory)/pgpass") | Out-Null
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
        $password=$null; $escaped=$null
        if (Test-Path -LiteralPath $local) { Remove-Item -LiteralPath (Assert-OwnedBackupPath $Context.RunDirectory $local) -Force }
    }
}

function New-BackupContext {
    param([string]$Container,[string]$Database,[string]$User,[string]$RunDirectory,[Security.SecureString]$Password,[int]$TimeoutSeconds=600,[bool]$DryRun=$false)
    Assert-BackupIdentifier $Database; Assert-BackupIdentifier $User
    if ($Container -cnotmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$') { throw 'Invalid container name' }
    if ($TimeoutSeconds -lt 30 -or $TimeoutSeconds -gt 3600) { throw 'Timeout must be 30..3600 seconds' }
    $docker=Resolve-BackupTool docker; $age=Resolve-BackupTool age
    $runId=[Guid]::NewGuid().ToString('N')
    if (![IO.Path]::IsPathFullyQualified($RunDirectory)) { throw 'Absolute run root required' }
    Assert-NoReparsePath $RunDirectory
    $owned=Assert-OwnedBackupPath $RunDirectory (Join-Path $RunDirectory $runId)
    $context=[pscustomobject]@{RunId=$runId; Container=$Container; Database=$Database; User=$User; Docker=$docker; Age=$age; RunDirectory=$owned; RemoteDirectory="/tmp/smartcattle-backup-$runId"; RemoteCreated=$false; DryRun=$DryRun; TimeoutSeconds=$TimeoutSeconds; Password=$Password; ServerMajor=0; DumpMajor=0; RestoreMajor=0; ContainerId=''; Image=''; JobsStopped=$true; StartedAt=[DateTimeOffset]::UtcNow}
    # Inspect only nonsecret identity/state, never serialize Config.Env.
    $meta=(Invoke-BackupDocker $context @('inspect','--format','{"id":"{{.Id}}","image":"{{.Image}}","running":{{.State.Running}}}',$Container)).Stdout | ConvertFrom-Json
    if (!$meta.running) { throw 'Container is not running' }
    $context.ContainerId=$meta.id; $context.Image=$meta.image
    foreach ($tool in @('pg_dump','pg_restore')) {
        $version=(Invoke-BackupDocker $context @('exec',$context.ContainerId,$tool,'--version')).Stdout
        if ($version -notmatch 'PostgreSQL\) (\d+)\.') { throw 'Unknown PostgreSQL client version' }
        if ($tool -eq 'pg_dump') { $context.DumpMajor=[int]$Matches[1] } else { $context.RestoreMajor=[int]$Matches[1] }
    }
    Invoke-BackupProcess $age @('--version') @{} $TimeoutSeconds | Out-Null
    if ($context.DumpMajor -ne $context.RestoreMajor) { throw 'PostgreSQL clients must have matching major versions' }
    if ($DryRun) { return $context }
    if (!$context.Password) { $context.Password=Read-Host 'PostgreSQL password' -AsSecureString }
    $context.RunDirectory=New-OwnedBackupDirectory $RunDirectory $runId
    try {
        Initialize-BackupCredential $context
        $context.ServerMajor=[int][Math]::Floor([int](Invoke-OwnedSql $context 'postgres' 'SHOW server_version_num')/10000)
        if ($context.ServerMajor -ne $context.DumpMajor) { throw 'Server/client major mismatch' }
        return $context
    } catch {
        # Assignment in the caller never completes on initialization failure.
        # Finalize here while the exact owned context is still available, and
        # preserve the original failure even if evidence cannot be created.
        $initializationError=$_
        try { Complete-BackupResult $context $null -ContextInitializationFailed | Out-Null }
        finally { throw $initializationError }
    }
}

function Invoke-OwnedPostgresJob {
    param($Context,[string]$Database,[string]$Tool,[string[]]$Arguments)
    if (!$Context.JobsStopped) { throw 'Prior remote job is uncertain; operator verification required' }
    $app="sc_backup_$($Context.RunId)_$Tool"
    $Context.JobsStopped=$false
    try {
        Invoke-BackupDocker $Context (@('exec','--env',"PGPASSFILE=$($Context.RemoteDirectory)/pgpass",'--env',"PGAPPNAME=$app",'--env','PGCONNECT_TIMEOUT=10',
            $Context.ContainerId,$Tool,'--host=127.0.0.1','--port=5432',"--username=$($Context.User)","--dbname=$Database",'--no-password') + $Arguments) | Out-Null
        $Context.JobsStopped=$true
    } catch {
        try {
            Invoke-OwnedSql $Context 'postgres' "SELECT pg_cancel_backend(pid) FROM pg_stat_activity WHERE application_name='$app' AND usename='$($Context.User)' AND datname='$Database' AND backend_type='client backend'" | Out-Null
            # No backend is not proof that the Docker exec process has stopped:
            # it can be waiting to connect or still writing the archive. Only a
            # successful CLI completion proves termination in this implementation.
            # After any lost acknowledgement, retain remote staging for an operator.
        } catch { $Context.JobsStopped=$false }
        throw 'PostgreSQL job failed; inspect sanitized cleanup status before retrying'
    }
}

function Invoke-PostgresBackup {
    param($Context,[string]$OutputDirectory,[string]$Recipient)
    if (!$Context.JobsStopped) { throw 'Prior remote job is uncertain; operator verification required' }
    if (!$Context.Age -or !(Test-Path -LiteralPath $Context.Age -PathType Leaf)) { throw 'age is required before dump' }
    if ($Recipient -cnotmatch '^age1[0-9a-z]{58}$') { throw 'Explicit native age public recipient required' }
    $out=Assert-OwnedBackupPath $Context.RunDirectory $OutputDirectory
    if (Test-Path -LiteralPath $out) { throw 'Output bundle already exists; refusing overwrite' }
    if ($Context.DryRun) { return [pscustomobject]@{RunId=$Context.RunId;DryRun=$true;Actions=@('custom dump','age encrypt','publish new bundle');ServerAuthentication='not checked'} }
    Initialize-BackupCredential $Context
    if ($Context.ServerMajor -ne $Context.DumpMajor) { throw 'Server/client major mismatch' }
    [void][IO.Directory]::CreateDirectory($out); Protect-BackupPath $out
    $plain=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $Context.RunDirectory 'database.dump')
    if (Test-Path -LiteralPath $plain) { throw 'Plaintext staging already exists' }
    try {
        Invoke-OwnedPostgresJob $Context $Context.Database 'pg_dump' @('--format=custom',"--file=$($Context.RemoteDirectory)/database.dump")
        Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'pg_restore','--list',"$($Context.RemoteDirectory)/database.dump") | Out-Null
        Invoke-BackupDocker $Context @('cp',"$($Context.ContainerId):$($Context.RemoteDirectory)/database.dump",$plain) | Out-Null
        if ((Get-Item -LiteralPath $plain).Length -lt 1) { throw 'Dump is empty' }
        Protect-BackupPath $plain
        $archive=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $out 'database.dump.age')
        $manifestPath=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $out 'manifest.json')
        Invoke-BackupProcess $Context.Age @('--encrypt','--recipient',$Recipient,'--output',$archive,$plain) @{} $Context.TimeoutSeconds | Out-Null
        $size=(Get-Item -LiteralPath $archive).Length
        if ($size -lt 1) { throw 'Encrypted archive is empty' }
        $commit='unavailable'; $dirty=$true
        $git=Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($git) {
            try { $commit=(Invoke-BackupProcess $git.Source @('rev-parse','HEAD') @{} 30).Stdout.Trim(); $dirty=!!(Invoke-BackupProcess $git.Source @('status','--porcelain') @{} 30).Stdout } catch { }
        }
        $manifest=[ordered]@{version=1;runId=$Context.RunId;startedAt=$Context.StartedAt.ToString('o');endedAt=[DateTimeOffset]::UtcNow.ToString('o');sourceContainerId=$Context.ContainerId;sourceDatabase=$Context.Database;image=$Context.Image;serverMajor=$Context.ServerMajor;dumpMajor=$Context.DumpMajor;restoreMajor=$Context.RestoreMajor;gitCommit=$commit;dirty=$dirty;format='custom';archive='database.dump.age';bytes=$size;sha256=(Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()}
        $stream=[IO.File]::Open($manifestPath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try { $data=[Text.Encoding]::UTF8.GetBytes(($manifest | ConvertTo-Json -Depth 5)); $stream.Write($data) } finally { $stream.Dispose() }
        return [pscustomobject]@{RunId=$Context.RunId;BackupStatus='PASS';ManifestPath=$manifestPath;ArchivePath=$archive}
    } finally {
        if (Test-Path -LiteralPath $plain) { Remove-Item -LiteralPath (Assert-OwnedBackupPath $Context.RunDirectory $plain) -Force }
    }
}

function Read-BackupManifest {
    param([string]$Path)
    if (![IO.Path]::IsPathFullyQualified($Path)) { throw 'Absolute manifest path required' }
    Assert-NoReparsePath $Path
    if ((Get-Item -LiteralPath $Path).Length -gt 16384) { throw 'Oversized manifest' }
    # ConvertFrom-Json may reinterpret ISO timestamps in the local timezone. Preserve
    # string/number types explicitly, and reject duplicate keys instead of last-key-wins.
    $document=[Text.Json.JsonDocument]::Parse([IO.File]::ReadAllText($Path))
    $manifest=@{}
    try {
        foreach ($property in $document.RootElement.EnumerateObject()) {
            if ($manifest.ContainsKey($property.Name)) { throw 'Duplicate manifest field' }
            $value=switch ($property.Value.ValueKind.ToString()) {
                'String' { $property.Value.GetString() }
                'Number' { $property.Value.GetInt64() }
                'True' { $true }
                'False' { $false }
                default { throw 'Unsupported manifest value' }
            }
            $manifest[$property.Name]=$value
        }
    } finally { $document.Dispose() }
    $expected=@('version','runId','startedAt','endedAt','sourceContainerId','sourceDatabase','image','serverMajor','dumpMajor','restoreMajor','gitCommit','dirty','format','archive','bytes','sha256')
    if ($manifest.Count -ne $expected.Count -or @($expected | Where-Object {!$manifest.ContainsKey($_)}).Count) { throw 'Invalid manifest fields' }
    if ($manifest.version -ne 1 -or $manifest.format -cne 'custom' -or $manifest.archive -cne 'database.dump.age' -or $manifest.runId -cnotmatch '^[a-f0-9]{32}$' -or $manifest.sha256 -cnotmatch '^[a-f0-9]{64}$' -or $manifest.bytes -isnot [long] -or $manifest.bytes -le 0) { throw 'Invalid manifest values' }
    Assert-BackupIdentifier $manifest.sourceDatabase
    foreach ($name in @('serverMajor','dumpMajor','restoreMajor')) { if ($manifest[$name] -isnot [long] -or $manifest[$name] -lt 10 -or $manifest[$name] -gt 99) { throw 'Invalid manifest major version' } }
    foreach ($name in @('startedAt','endedAt')) { if ([DateTimeOffset]::Parse($manifest[$name]).Offset -ne [TimeSpan]::Zero) { throw 'Manifest timestamps must be UTC' } }
    $archive=Assert-OwnedBackupPath (Split-Path $Path -Parent) (Join-Path (Split-Path $Path -Parent) $manifest.archive)
    if ((Get-Item -LiteralPath $archive).Length -ne $manifest.bytes -or (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant() -cne $manifest.sha256) { throw 'Ciphertext integrity check failed' }
    return [pscustomobject]@{Data=$manifest;ArchivePath=$archive}
}

function Invoke-PostgresRestore {
    param($Context,[string]$TargetDatabase,[string]$ManifestPath,[string]$IdentityPath)
    if (!$Context.JobsStopped) { throw 'Prior remote job is uncertain; operator verification required' }
    Assert-BackupIdentifier $TargetDatabase
    $bundle=Read-BackupManifest $ManifestPath
    $m=$bundle.Data
    if ($m.sourceContainerId -ceq $Context.ContainerId -and $m.sourceDatabase -ceq $TargetDatabase) { throw 'Source and target must differ on this endpoint' }
    if ($m.serverMajor -ne $Context.DumpMajor -or $m.dumpMajor -ne $Context.DumpMajor -or $m.restoreMajor -ne $Context.RestoreMajor -or (!$Context.DryRun -and $Context.ServerMajor -ne $m.serverMajor)) { throw 'Archive/server/client major mismatch' }
    if (![IO.Path]::IsPathFullyQualified($IdentityPath) -or !(Test-Path -LiteralPath $IdentityPath -PathType Leaf)) { throw 'Explicit existing private identity required' }
    Assert-NoReparsePath $IdentityPath
    if ($Context.DryRun) { return [pscustomobject]@{RunId=$Context.RunId;TargetDatabase=$TargetDatabase;DryRun=$true;Actions=@('validate integrity','decrypt','create NEW database','single transaction restore');ServerAuthentication='not checked'} }
    Initialize-BackupCredential $Context
    if ((Invoke-OwnedSql $Context 'postgres' "SELECT EXISTS(SELECT 1 FROM pg_database WHERE datname='$TargetDatabase')") -ne 'f') { throw 'Target database already exists or could not be verified absent' }
    $plain=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $Context.RunDirectory 'decrypted.dump')
    if (Test-Path -LiteralPath $plain) { throw 'Restore staging already exists' }
    $creationState='NOT_CREATED'
    try {
        Invoke-BackupProcess $Context.Age @('--decrypt','--identity',$IdentityPath,'--output',$plain,$bundle.ArchivePath) @{} $Context.TimeoutSeconds | Out-Null
        Protect-BackupPath $plain
        Invoke-BackupDocker $Context @('cp',$plain,"$($Context.ContainerId):$($Context.RemoteDirectory)/decrypted.dump") | Out-Null
        Assert-PostgresArchive $Context "$($Context.RemoteDirectory)/decrypted.dump" $m.serverMajor $m.dumpMajor
        # CREATE is exclusive. A race failure never attaches to a database created by another actor.
        $attemptPath=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $Context.RunDirectory 'restore-attempt.json')
        $attempt=[ordered]@{runId=$Context.RunId;containerId=$Context.ContainerId;targetDatabase=$TargetDatabase;creationState='UNKNOWN'}
        $stream=[IO.File]::Open($attemptPath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try { $data=[Text.Encoding]::UTF8.GetBytes(($attempt | ConvertTo-Json)); $stream.Write($data) } finally { $stream.Dispose() }
        $creationState='UNKNOWN'
        Invoke-OwnedSql $Context 'postgres' "CREATE DATABASE `"$TargetDatabase`"" | Out-Null
        $creationState='CREATED'; $attempt.creationState=$creationState
        [IO.File]::WriteAllText($attemptPath,($attempt | ConvertTo-Json))
        Invoke-OwnedSql $Context 'postgres' "COMMENT ON DATABASE `"$TargetDatabase`" IS 'smartcattle-backup:$($Context.RunId)'" | Out-Null
        Invoke-OwnedPostgresJob $Context $TargetDatabase 'pg_restore' @('--exit-on-error','--single-transaction','--no-owner','--no-privileges',"$($Context.RemoteDirectory)/decrypted.dump")
        return [pscustomobject]@{RunId=$Context.RunId;TargetDatabase=$TargetDatabase;RestoreStatus='PASS';CleanupStatus='pending finalizer'}
    } catch {
        # UNKNOWN never establishes ownership: do not attach/drop or imply absence.
        throw "Restore failed; creationState=$creationState; attempted target=$TargetDatabase; run=$($Context.RunId). Inspect the run ledger before any retry or cleanup."
    } finally {
        if (Test-Path -LiteralPath $plain) { Remove-Item -LiteralPath (Assert-OwnedBackupPath $Context.RunDirectory $plain) -Force }
    }
}

function Assert-PostgresArchive {
    param($Context,[string]$RemoteArchive,[int]$ServerMajor,[int]$DumpMajor)
    $Context.JobsStopped=$false
    $toc=(Invoke-BackupDocker $Context @('exec','--env','LC_ALL=C',$Context.ContainerId,'pg_restore','--list',$RemoteArchive)).Stdout
    $Context.JobsStopped=$true
    if ($toc -notmatch '(?m)^;\s*Dumped from database version: (\d+)(?:\.|\s|$)' -or [int]$Matches[1] -ne $ServerMajor) { throw 'Archive database major mismatch' }
    if ($toc -notmatch '(?m)^;\s*Dumped by pg_dump version: (\d+)(?:\.|\s|$)' -or [int]$Matches[1] -ne $DumpMajor) { throw 'Archive dump major mismatch' }
    # Script mode (no --dbname) reads/decompresses every selected payload without
    # connecting to a database. Discard SQL inside the pinned Linux container.
    $Context.JobsStopped=$false
    Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'pg_restore','--exit-on-error','--file=/dev/null',$RemoteArchive) | Out-Null
    $Context.JobsStopped=$true
}

function Remove-OwnedDrillDatabase {
    param($Context,[string]$Database,[string]$LedgerPath)
    if ($Database -cnotin @("sc_restore_src_$($Context.RunId)","sc_restore_dst_$($Context.RunId)") -or !$Context.JobsStopped) { throw 'Drill cleanup ownership mismatch or active job' }
    $ledger=Assert-OwnedBackupPath $Context.RunDirectory $LedgerPath
    $saved=Get-Content -LiteralPath $ledger -Raw | ConvertFrom-Json
    $currentId=(Invoke-BackupProcess $Context.Docker @('inspect','--format','{{.Id}}',$Context.ContainerId) @{} $Context.TimeoutSeconds).Stdout.Trim()
    if ($saved.containerId -cne $currentId -or $saved.runId -cne $Context.RunId -or $Database -cnotin @($saved.source,$saved.target)) { throw 'Drill cleanup ownership ledger mismatch' }
    $exists=Invoke-OwnedSql $Context 'postgres' "SELECT EXISTS(SELECT 1 FROM pg_database WHERE datname='$Database')"
    if ($exists -eq 'f') { return 'ABSENT' }
    if ($exists -ne 't') { throw 'Drill cleanup ownership could not be verified' }
    $marker=Invoke-OwnedSql $Context 'postgres' "SELECT shobj_description(oid,'pg_database') FROM pg_database WHERE datname='$Database'"
    if ($marker -cne "smartcattle-backup:$($Context.RunId)") { throw 'Drill cleanup ownership marker mismatch' }
    Invoke-OwnedSql $Context 'postgres' "DROP DATABASE `"$Database`"" | Out-Null
    if ((Invoke-OwnedSql $Context 'postgres' "SELECT EXISTS(SELECT 1 FROM pg_database WHERE datname='$Database')") -ne 'f') { throw 'Owned database cleanup not verified' }
    return 'DROPPED'
}

function Remove-OwnedBackupArtifacts {
    param($Context)
    if ($Context.DryRun) { return [pscustomobject]@{CleanupStatus='NOT_NEEDED';RemainingTargets=@()} }
    $remaining=[Collections.Generic.List[string]]::new()
    foreach ($file in @('pgpass','database.dump','decrypted.dump')) {
        $path=Join-Path $Context.RunDirectory $file
        try {
            $path=Assert-OwnedBackupPath $Context.RunDirectory $path
            if (Test-Path -LiteralPath $path -ErrorAction Stop) { Remove-Item -LiteralPath $path -Force -ErrorAction Stop }
            # A successful delete call alone is not proof that staging is absent.
            if (Test-Path -LiteralPath $path -ErrorAction Stop) { $remaining.Add($path) }
        } catch {
            # Preserve the exact owned target, not raw filesystem/provider errors.
            # One denied deletion must not skip other local or safe remote cleanup.
            $remaining.Add($path)
        }
    }
    if ($Context.RemoteCreated) {
        if (!$Context.JobsStopped -or $Context.RemoteDirectory -cne "/tmp/smartcattle-backup-$($Context.RunId)") { $remaining.Add($Context.RemoteDirectory) }
        else {
            try {
                Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'rm','-f',"$($Context.RemoteDirectory)/pgpass","$($Context.RemoteDirectory)/database.dump","$($Context.RemoteDirectory)/decrypted.dump") | Out-Null
                Invoke-BackupDocker $Context @('exec',$Context.ContainerId,'rmdir',$Context.RemoteDirectory) | Out-Null
                $Context.RemoteCreated=$false
            } catch { $remaining.Add($Context.RemoteDirectory) }
        }
    }
    return [pscustomobject]@{CleanupStatus=$(if ($remaining.Count) {'PENDING'} else {'PASS'});RemainingTargets=@($remaining.ToArray())}
}

function Complete-BackupResult {
    param($Context,$Result,[switch]$ContextInitializationFailed)
    $cleanup=Remove-OwnedBackupArtifacts $Context
    if ($Result) {
        $Result | Add-Member -NotePropertyName CleanupStatus -NotePropertyValue $cleanup.CleanupStatus -Force
        $Result | Add-Member -NotePropertyName RemainingTargets -NotePropertyValue $cleanup.RemainingTargets -Force
        if ($cleanup.CleanupStatus -ne 'PENDING') { $Result }
    }
    if ($cleanup.CleanupStatus -eq 'PENDING' -or $ContextInitializationFailed) {
        # PowerShell formatting/pipeline assignment can discard success objects
        # when a later terminating error occurs. Keep bounded, nonsecret completion
        # evidence on disk and write JSON directly before raising the exit failure.
        $summary=[ordered]@{RunId=$Context.RunId;CleanupStatus=$cleanup.CleanupStatus;RemainingTargets=$cleanup.RemainingTargets}
        if ($ContextInitializationFailed) {
            # Whitelist ownership facts only; never serialize the context/password
            # or raw filesystem/provider exception text into recovery evidence.
            $summary.InitializationStatus='FAILED'
            $summary.ContainerId=$Context.ContainerId
            $summary.RunDirectory=$Context.RunDirectory
            $summary.RemoteDirectory=$Context.RemoteDirectory
        }
        if ($Result) {
            foreach ($name in @('BackupStatus','RestoreStatus','TargetDatabase','ArchivePath','ManifestPath')) {
                if ($Result.PSObject.Properties[$name]) { $summary[$name]=$Result.$name }
            }
        }
        $json=$summary | ConvertTo-Json -Depth 4 -Compress
        [Console]::Out.WriteLine($json)
        $path=Assert-OwnedBackupPath $Context.RunDirectory (Join-Path $Context.RunDirectory 'operation-result.json')
        $stream=[IO.File]::Open($path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try { $data=[Text.Encoding]::UTF8.GetBytes($json); $stream.Write($data) } finally { $stream.Dispose() }
        if (!$ContextInitializationFailed) {
            throw ("Owned staging cleanup pending; run=$($Context.RunId); remaining=" + ($cleanup.RemainingTargets -join ', '))
        }
    }
}

Export-ModuleMember -Function New-BackupContext,Assert-OwnedBackupPath,Invoke-BackupProcess,Invoke-PostgresBackup,Invoke-PostgresRestore,Remove-OwnedBackupArtifacts,Complete-BackupResult
