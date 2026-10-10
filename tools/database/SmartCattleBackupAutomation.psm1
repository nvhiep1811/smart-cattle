#requires -Version 7.0
Set-StrictMode -Version Latest
$ErrorActionPreference='Stop'
$script:BackupModule=Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackup.psm1') -Force -PassThru
$script:EmptyAwsConfig=Join-Path $PSScriptRoot 'aws-backup-empty.config'

function Assert-AutomationPath {
    param([string]$Path)
    if (![IO.Path]::IsPathFullyQualified($Path) -or ($Path -split '[\\/]') -contains '..' -or ($Path -split '[\\/]') -match '^\.env(?:\.|$)') { throw 'Absolute non-traversing non-app-env path required' }
    & $script:BackupModule {param($p) Assert-NoReparsePath $p} $Path
}

function Assert-ProtectedAutomationFile {
    param([string]$Path)
    Assert-AutomationPath $Path
    if (!(Test-Path -LiteralPath $Path)) { throw 'Protected path reference does not exist' }
    if ($IsWindows) {
        $acl=Get-Acl -LiteralPath $Path
        $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User.Value
        $allowed=@($sid,'S-1-5-18','S-1-5-32-544')
        if (!$acl.AreAccessRulesProtected -or $acl.GetOwner([Security.Principal.SecurityIdentifier]).Value -notin $allowed) { throw 'File requires protected operator ACL' }
        foreach($rule in $acl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
            if ($rule.AccessControlType -eq 'Allow' -and $rule.IdentityReference.Value -notin $allowed) { throw 'File grants access outside the backup operator' }
        }
    } else {
        if (([int][IO.File]::GetUnixFileMode($Path) -band 63) -ne 0) { throw 'File requires operator-only permissions' }
    }
}

function Read-AutomationJson {
    param([string]$Path,[int]$MaximumBytes=32768)
    Assert-AutomationPath $Path
    if ((Get-Item -LiteralPath $Path).Length -gt $MaximumBytes) { throw 'Oversized automation document' }
    $text=[IO.File]::ReadAllText($Path)
    $doc=[Text.Json.JsonDocument]::Parse($text)
    function CheckKeys($element) {
        if ($element.ValueKind.ToString() -eq 'Object') {
            $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
            foreach($p in $element.EnumerateObject()) { if(!$seen.Add($p.Name)){throw 'Duplicate JSON field'}; CheckKeys $p.Value }
        } elseif ($element.ValueKind.ToString() -eq 'Array') { foreach($e in $element.EnumerateArray()){CheckKeys $e} }
    }
    try { CheckKeys $doc.RootElement } finally { $doc.Dispose() }
    return ConvertFrom-Json -InputObject $text -AsHashtable
}

function Read-BackupAutomationConfig {
    param([string]$Path,[switch]$DryRun)
    $c=Read-AutomationJson $Path
    # Existing v1 configs remain disabled locally unless the operator explicitly opts in.
    if(!$c.ContainsKey('LocalRetentionEnabled')){$c['LocalRetentionEnabled']=$false}
    $fields=@('Version','Enabled','AutomationId','Bucket','Prefix','Endpoint','AwsCliPath','AwsProfile','R2CredentialFile','DatabaseCredentialFile','Container','Database','BackupUser','AgeRecipient','OutputRoot','FreshnessHours','Attempts','TimeoutSeconds','MaxArchiveBytes','MinimumFreeBytes','Retention','LocalRetentionEnabled','Schedule')
    if($c.Count -ne $fields.Count -or @($fields|Where-Object{!$c.ContainsKey($_)}).Count){throw 'Invalid automation config fields; secrets are file references only'}
    if($c.Version -ne 1 -or $c.Enabled -isnot [bool] -or $c.AutomationId -cnotmatch '^[a-f0-9]{32}$' -or $c.Bucket -cne 'smartcattle-backups' -or $c.Prefix -cne 'db-backups/' -or $c.Endpoint -cnotmatch '^https://[a-f0-9]{32}\.r2\.cloudflarestorage\.com$'){throw 'Invalid backup ownership/bucket/prefix/endpoint'}
    & $script:BackupModule {param($c) Assert-BackupIdentifier $c.Database;Assert-BackupIdentifier $c.BackupUser} $c
    if($c.Container -cnotmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$' -or $c.AgeRecipient -cnotmatch '^age1[0-9a-z]{58}$' -or $c.AwsProfile -cnotmatch '^[a-zA-Z0-9_-]{1,64}$'){throw 'Invalid source/recipient/profile'}
    foreach($key in @('AwsCliPath','R2CredentialFile','DatabaseCredentialFile','OutputRoot')) { Assert-AutomationPath $c[$key] }
    if([IO.Path]::GetPathRoot($c.OutputRoot).TrimEnd('\','/') -eq $c.OutputRoot.TrimEnd('\','/')) {throw 'Output root cannot be a drive root'}
    $fullRoot=[IO.Path]::GetFullPath($c.OutputRoot).TrimEnd('\','/')
    foreach($broad in @([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..')),[Environment]::GetFolderPath('UserProfile'),[Environment]::GetFolderPath('Windows'),[IO.Path]::GetTempPath())){if($broad -and $fullRoot -ieq $broad.TrimEnd('\','/')){throw 'Output root cannot be a broad user/system/workspace directory'}}
    foreach($key in @('FreshnessHours','Attempts','TimeoutSeconds','MaxArchiveBytes','MinimumFreeBytes')){if($c[$key] -isnot [long] -and $c[$key] -isnot [int]){throw 'Integer config limits required'}}
    if($c.FreshnessHours -lt 1 -or $c.FreshnessHours -gt 168 -or $c.Attempts -lt 1 -or $c.Attempts -gt 5 -or $c.TimeoutSeconds -lt 10 -or $c.TimeoutSeconds -gt 600 -or $c.MaxArchiveBytes -lt 1 -or $c.MaxArchiveBytes -gt 4294967296 -or $c.MinimumFreeBytes -lt 0){throw 'Invalid bounded automation limits'}
    $r=$c.Retention
    if($c.LocalRetentionEnabled -isnot [bool]){throw 'Local retention requires an explicit boolean opt-in'}
    if($r -isnot [Collections.IDictionary]){throw 'Invalid retention policy'}
    # Operator attestation after a real mismatched-ETag canary, not proof merely
    # from sending a header. Older v1 configs fail closed for remote pruning.
    if(!$r.ContainsKey('ConditionalDeleteVerified')){$r['ConditionalDeleteVerified']=$false}
    if($r.Count -ne 6 -or @(@('Enabled','ConditionalDeleteVerified','KeepLast','KeepWeekly','MinimumAgeDays','ProtectedRunIds')|Where-Object{!$r.ContainsKey($_)}).Count -or $r.Enabled -isnot [bool] -or $r.ConditionalDeleteVerified -isnot [bool] -or $r.KeepLast -lt 1 -or $r.KeepLast -gt 366 -or $r.KeepWeekly -lt 0 -or $r.KeepWeekly -gt 52 -or $r.MinimumAgeDays -lt 1 -or $r.MinimumAgeDays -gt 3650){throw 'Invalid retention policy'}
    if($r.Enabled -and !$r.ConditionalDeleteVerified){throw 'Conditional DELETE capability must be verified on the actual endpoint before remote retention activation'}
    foreach($id in $r.ProtectedRunIds){if($id -cnotmatch '^[a-f0-9]{32}$'){throw 'Invalid protected run'}}
    $s=$c.Schedule
    if($s.Count -ne 3 -or @(@('Account','DailyAt','TimeZoneId')|Where-Object{!$s.ContainsKey($_)}).Count -or !$s.Account -or $s.DailyAt -cnotmatch '^(?:[01][0-9]|2[0-3]):[0-5][0-9]$' -or $s.TimeZoneId -cne 'SE Asia Standard Time'){throw 'Invalid explicit schedule'}
    if(!$DryRun){
        if(!$c.Enabled){throw 'Automation is disabled; operator activation required'}
        foreach($p in @($Path,$c.R2CredentialFile,$c.DatabaseCredentialFile)){Assert-ProtectedAutomationFile $p}
        if(!(Test-Path -LiteralPath $c.AwsCliPath -PathType Leaf)){throw 'Trusted AWS CLI executable missing'}
    }
    return $c
}

function Invoke-OffsiteCli {
    param($Config,[string[]]$Arguments)
    # Own process adapter: bounded pipes reuse the hardened backup runtime.
    # Isolate ALL AWS/PG credential/config vars; only the dedicated file/profile may win.
    $start=[Diagnostics.ProcessStartInfo]::new()
    $start.FileName=$Config.AwsCliPath; $start.UseShellExecute=$false; $start.CreateNoWindow=$true
    $start.RedirectStandardOutput=$true; $start.RedirectStandardError=$true
    foreach($key in @($start.Environment.Keys)){if($key.ToUpperInvariant() -notin @('PATH','SYSTEMROOT','WINDIR','COMSPEC','TEMP','TMP','USERPROFILE','HOME','PROGRAMFILES','PROGRAMFILES(X86)','PROGRAMDATA','PATHEXT','LANG','LC_ALL')){[void]$start.Environment.Remove($key)}}
    # Empty config must stay empty; never execute credential_process/SSO/profile plugins.
    if(@([IO.File]::ReadAllLines($script:EmptyAwsConfig)|Where-Object{$_.Trim() -and !$_.Trim().StartsWith('#')}).Count){throw 'Dedicated AWS config is not empty; refused'}
    $start.Environment['AWS_SHARED_CREDENTIALS_FILE']=$Config.R2CredentialFile
    $start.Environment['AWS_CONFIG_FILE']=$script:EmptyAwsConfig
    $start.Environment['AWS_PROFILE']=$Config.AwsProfile
    $start.Environment['AWS_EC2_METADATA_DISABLED']='true'
    $start.Environment['AWS_MAX_ATTEMPTS']='1'
    $start.Environment['AWS_PAGER']=''
    $start.Environment['AWS_REQUEST_CHECKSUM_CALCULATION']='when_required'
    $start.Environment['AWS_RESPONSE_CHECKSUM_VALIDATION']='when_required'
    foreach($arg in $Arguments){$start.ArgumentList.Add($arg)}
    $process=[Diagnostics.Process]::new();$process.StartInfo=$start
    try {
        if(!$process.Start()){throw 'Unable to start owned AWS CLI'}
        $stdout=[SmartCattle.BackupPipe]::Read($process.StandardOutput);$stderr=[SmartCattle.BackupPipe]::Read($process.StandardError)
        if(!$process.WaitForExit($Config.TimeoutSeconds*1000)){$process.Kill($true);$process.WaitForExit();return [pscustomobject]@{ExitCode=124;Stdout='';Stderr='Owned CLI timeout'}}
        return [pscustomobject]@{ExitCode=$process.ExitCode;Stdout=$stdout.GetAwaiter().GetResult();Stderr=$stderr.GetAwaiter().GetResult()}
    } finally {$process.Dispose()}
}

function Invoke-OffsiteRequest {
    param($Config,[string]$Operation,[string[]]$Arguments,[switch]$AllowFailure)
    $args=@('s3api',$Operation,'--bucket',$Config.Bucket)+$Arguments+@('--endpoint-url',$Config.Endpoint,'--region','auto','--profile',$Config.AwsProfile,'--no-cli-pager','--output','json','--cli-connect-timeout','10','--cli-read-timeout',[string]$Config.TimeoutSeconds)
    # get-object outfile must be the final positional argument, including in adapters.
    if($Operation -eq 'get-object'){$args=@('s3api',$Operation,'--bucket',$Config.Bucket)+$Arguments[0..($Arguments.Length-2)]+@('--endpoint-url',$Config.Endpoint,'--region','auto','--profile',$Config.AwsProfile,'--no-cli-pager','--output','json','--cli-connect-timeout','10','--cli-read-timeout',[string]$Config.TimeoutSeconds,$Arguments[-1])}
    $result=Invoke-OffsiteCli $Config $args
    if(!$AllowFailure -and $result.ExitCode -ne 0){throw 'Offsite CLI failed; provider output withheld'}
    return $result
}

function Get-OffsiteHead {
    param($Config,[string]$Key)
    $result=Invoke-OffsiteRequest $Config 'head-object' @('--key',$Key) -AllowFailure
    if($result.ExitCode -ne 0){
        if($result.Stderr -match '\((404|NoSuchKey|NotFound)\) when calling (?:the )?HeadObject operation'){return $null}
        throw 'Offsite HEAD uncertain; not proof of object absence'
    }
    return ConvertFrom-Json -InputObject $result.Stdout -AsHashtable
}

function Assert-OffsiteIdentity {
    param($Config,$Head,[string]$RunId,[string]$Kind,[string]$Hash='',[long]$Bytes=-1)
    if(!$Head -or !$Head.ContainsKey('Metadata') -or $Head.Metadata.owner -cne $Config.AutomationId -or $Head.Metadata.run -cne $RunId -or $Head.Metadata.kind -cne $Kind -or $Head.Metadata.sha256 -cnotmatch '^[a-f0-9]{64}$' -or !$Head.ETag -or $Head.ContentLength -lt 1 -or ($Hash -and $Head.Metadata.sha256 -cne $Hash) -or ($Bytes -ge 0 -and $Head.ContentLength -ne $Bytes)){throw 'Existing offsite object identity/content mismatch; preserved'}
}

function Assert-AgeCiphertext {
    param([string]$Path)
    $file=[IO.File]::OpenRead($Path)
    try{$bytes=[byte[]]::new(22);$n=$file.Read($bytes,0,$bytes.Length);if($n -ne 22 -or [Text.Encoding]::ASCII.GetString($bytes) -cne "age-encryption.org/v1`n"){throw 'Only native age ciphertext may leave the host'}}finally{$file.Dispose()}
}

function New-VerificationDirectory {
    param($Config)
    $path=Assert-OwnedBackupPath $Config.OutputRoot (Join-Path $Config.OutputRoot ('verify-'+[Guid]::NewGuid().ToString('N')))
    [void][IO.Directory]::CreateDirectory($path)
    & $script:BackupModule {param($p) Protect-BackupPath $p} $path
    return $path
}

function Remove-VerificationDirectory {
    param($Config,[string]$Path)
    $path=Assert-OwnedBackupPath $Config.OutputRoot $Path
    if((Split-Path $path -Leaf) -cnotmatch '^verify-[a-f0-9]{32}$'){throw 'Verification cleanup ownership mismatch'}
    foreach($name in @('database.dump.age','manifest.json')){ $file=Assert-OwnedBackupPath $path (Join-Path $path $name); if(Test-Path -LiteralPath $file){Remove-Item -LiteralPath $file -Force} }
    # No recursive cleanup: unknown files are preserved and rmdir fails the operation.
    [IO.Directory]::Delete($path,$false)
}

function Receive-VerifiedObject {
    param($Config,[string]$RunId,[string]$Kind,[string]$Directory,$Head)
    Assert-OffsiteIdentity $Config $Head $RunId $Kind
    $limit=if($Kind -eq 'manifest.json'){16384}else{$Config.MaxArchiveBytes}
    if($Head.ContentLength -gt $limit){throw 'Offsite object exceeds verification bound'}
    $path=Assert-OwnedBackupPath $Directory (Join-Path $Directory $Kind)
    if(Test-Path -LiteralPath $path){throw 'Verification destination already exists'}
    $key="$($Config.Prefix)$($Config.AutomationId)/$RunId/$Kind"
    Invoke-OffsiteRequest $Config 'get-object' @('--key',$key,'--if-match',$Head.ETag,$path) | Out-Null
    if((Get-Item -LiteralPath $path).Length -ne $Head.ContentLength -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant() -cne $Head.Metadata.sha256){throw 'Offsite download SHA256/size verification failed'}
    $after=Get-OffsiteHead $Config $key
    Assert-OffsiteIdentity $Config $after $RunId $Kind $Head.Metadata.sha256 $Head.ContentLength
    if($after.ETag -cne $Head.ETag){throw 'Offsite object changed during verification'}
    return $path
}

function Publish-OwnedObject {
    param($Config,[string]$RunId,[string]$Kind,[string]$Path,[bool]$AllowCreate=$true)
    $key="$($Config.Prefix)$($Config.AutomationId)/$RunId/$Kind"
    $bytes=(Get-Item -LiteralPath $Path).Length;$hash=(Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
    $meta=@{owner=$Config.AutomationId;run=$RunId;kind=$Kind;sha256=$hash}|ConvertTo-Json -Compress
    for($attempt=1;$attempt -le $Config.Attempts;$attempt++){
        $head=Get-OffsiteHead $Config $key
        if(!$head){
            if(!$AllowCreate){throw 'Known verified object is missing/retired; never recreate automatically'}
            # Ambiguous ACK reconciles the SAME key. No overwrite, even on races/retries.
            Invoke-OffsiteRequest $Config 'put-object' @('--key',$key,'--body',$Path,'--if-none-match','*','--metadata',$meta,'--content-type',$(if($Kind -eq 'manifest.json'){'application/json'}else{'application/octet-stream'})) -AllowFailure | Out-Null
            $head=Get-OffsiteHead $Config $key
        }
        if($head){
            Assert-OffsiteIdentity $Config $head $RunId $Kind $hash $bytes
            $dir=New-VerificationDirectory $Config
            try{Receive-VerifiedObject $Config $RunId $Kind $dir $head | Out-Null}finally{Remove-VerificationDirectory $Config $dir}
            return
        }
    }
    throw 'Bounded upload failed; owned ciphertext/ledger retained for explicit Resume'
}

function Write-AutomationLedger {
    param($Config,[string]$RunId,$Ledger,[switch]$New)
    $root=Assert-OwnedBackupPath $Config.OutputRoot (Join-Path $Config.OutputRoot $RunId)
    $path=Assert-OwnedBackupPath $root (Join-Path $root 'automation-ledger.json')
    $temp=Assert-OwnedBackupPath $root (Join-Path $root ('ledger-'+[Guid]::NewGuid().ToString('N')+'.tmp'))
    try {
        $stream=[IO.File]::Open($temp,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try{$data=[Text.Encoding]::UTF8.GetBytes(($Ledger|ConvertTo-Json -Compress));$stream.Write($data);$stream.Flush($true)}finally{$stream.Dispose()}
        & $script:BackupModule {param($p) Protect-BackupPath $p} $temp
        if($New -and (Test-Path -LiteralPath $path)){throw 'Known run ledger already exists; refusing overwrite'}
        [IO.File]::Move($temp,$path,!$New)
    } finally {if(Test-Path -LiteralPath $temp){Remove-Item -LiteralPath $temp -Force}}
}

function Invoke-LocalEncryptedBackup {
    param($Config)
    if(!$IsWindows){throw 'Scheduled DB credential requires Windows DPAPI/account binding'}
    $password=Import-Clixml -LiteralPath $Config.DatabaseCredentialFile
    if($password -isnot [Security.SecureString]){throw 'DB credential file must be an operator-bound SecureString CLIXML'}
    try { & (Join-Path $PSScriptRoot 'backup-postgres.ps1') -Container $Config.Container -Database $Config.Database -User $Config.BackupUser -OutputDirectory $Config.OutputRoot -Recipient $Config.AgeRecipient -Password $password -TimeoutSeconds ([Math]::Max(30,$Config.TimeoutSeconds)) }
    finally {$password.Dispose()}
}

function Publish-AutomationRun {
    param($Config,[string]$RunId)
    if($RunId -cnotmatch '^[a-f0-9]{32}$'){throw 'Explicit owned run ID required'}
    $root=Assert-OwnedBackupPath $Config.OutputRoot (Join-Path $Config.OutputRoot $RunId)
    $ledger=Read-AutomationJson (Assert-OwnedBackupPath $root (Join-Path $root 'automation-ledger.json'))
    if($ledger.Version -ne 1 -or $ledger.Owner -cne $Config.AutomationId -or $ledger.RunId -cne $RunId -or $ledger.Status -cnotin @('PENDING','VERIFIED') -or $ledger.CleanupStatus -cne 'PASS'){throw 'Run has no trusted completed local backup ownership; preserved'}
    $manifest=Assert-OwnedBackupPath $root (Join-Path $root 'bundle/manifest.json')
    $archive=Assert-OwnedBackupPath $root (Join-Path $root 'bundle/database.dump.age')
    $locks=@()
    try {
        foreach($path in @($archive,$manifest)){$locks+=[IO.File]::Open($path,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)}
        $bundle=& $script:BackupModule {param($p) Read-BackupManifest $p} $manifest
        if($bundle.Data.runId -cne $RunId -or $bundle.Data.sha256 -cne $ledger.ArchiveSha256 -or (Get-FileHash $manifest -Algorithm SHA256).Hash.ToLowerInvariant() -cne $ledger.ManifestSha256 -or $bundle.Data.bytes -gt $Config.MaxArchiveBytes){throw 'Owned local bundle changed or exceeds single-object bound'}
        Assert-AgeCiphertext $archive
        Publish-OwnedObject $Config $RunId 'database.dump.age' $archive ($ledger.Status -ceq 'PENDING')
        Publish-OwnedObject $Config $RunId 'manifest.json' $manifest ($ledger.Status -ceq 'PENDING')
        $ledger.Status='VERIFIED';Write-AutomationLedger $Config $RunId $ledger
        return [pscustomobject]@{Status='PASS';RunId=$RunId;Offsite='VERIFIED_DOWNLOAD_SHA256';Cleanup='PASS'}
    } finally {foreach($file in $locks){$file.Dispose()}}
}

function Get-OffsiteInventory {
    param($Config)
    $prefix="$($Config.Prefix)$($Config.AutomationId)/";$groups=@{};$token='';$seen=[Collections.Generic.HashSet[string]]::new()
    for($page=0;$page -lt 100;$page++){
        $args=@('--prefix',$prefix,'--max-keys','100','--no-paginate');if($token){$args+=@('--continuation-token',$token)}
        $data=(Invoke-OffsiteRequest $Config 'list-objects-v2' $args).Stdout|ConvertFrom-Json -AsHashtable
        $contents=if($data.ContainsKey('Contents')){$data['Contents']}else{@()}
        foreach($obj in $contents){
            if($obj.Key -cnotmatch ('^'+[regex]::Escape($prefix)+'([a-f0-9]{32})/(database\.dump\.age|manifest\.json)$')){throw 'Uncertain object in owned namespace; retention cannot proceed'}
            $id=$Matches[1];if(!$groups.ContainsKey($id)){$groups[$id]=[Collections.Generic.List[string]]::new()};$groups[$id].Add($Matches[2])
        }
        if(!$data.IsTruncated){return $groups}
        $token=$data.NextContinuationToken;if(!$token -or !$seen.Add($token)){throw 'Uncertain pagination; preserve all objects'}
    }
    throw 'Inventory exceeds bounded scan; preserve all objects'
}

function Get-VerifiedOffsiteBundle {
    param($Config,[string]$RunId)
    $dir=New-VerificationDirectory $Config
    try {
        $prefix="$($Config.Prefix)$($Config.AutomationId)/$RunId/"
        $archive=Get-OffsiteHead $Config ($prefix+'database.dump.age');$manifest=Get-OffsiteHead $Config ($prefix+'manifest.json')
        Receive-VerifiedObject $Config $RunId 'database.dump.age' $dir $archive|Out-Null
        $path=Receive-VerifiedObject $Config $RunId 'manifest.json' $dir $manifest
        $bundle=& $script:BackupModule {param($p) Read-BackupManifest $p} $path
        Assert-AgeCiphertext $bundle.ArchivePath
        if($bundle.Data.runId -cne $RunId){throw 'Remote manifest run mismatch'}
        $at=[DateTimeOffset]::Parse($bundle.Data.startedAt)
        $end=[DateTimeOffset]::Parse($bundle.Data.endedAt)
        if($end -lt $at -or $end -gt [DateTimeOffset]::UtcNow.AddMinutes(5)){throw 'Uncertain remote snapshot timestamp'}
        return [pscustomobject]@{RunId=$RunId;SnapshotAt=$at;Archive=$archive;Manifest=$manifest}
    } finally {Remove-VerificationDirectory $Config $dir}
}

function Get-BackupFreshness {
    param($Config)
    $inventory=Get-OffsiteInventory $Config;$valid=@();$uncertain=0
    foreach($id in $inventory.Keys){try{if($inventory[$id].Count -ne 2){throw 'Incomplete bundle'};$valid+=Get-VerifiedOffsiteBundle $Config $id}catch{$uncertain++}}
    if(!$valid.Count){return [pscustomobject]@{Status='MISSING';LastSuccessAt=$null;AgeHours=$null;UncertainBundles=$uncertain}}
    $latest=$valid|Sort-Object SnapshotAt -Descending|Select-Object -First 1
    $age=([DateTimeOffset]::UtcNow-$latest.SnapshotAt).TotalHours
    return [pscustomobject]@{Status=$(if($age -le $Config.FreshnessHours){'FRESH'}else{'STALE'});LastSuccessAt=$latest.SnapshotAt.ToString('o');AgeHours=[Math]::Round($age,2);UncertainBundles=$uncertain}
}

function Get-RetentionKeepSet {
    param($Config,$Bundles)
    $sorted=@($Bundles|Sort-Object SnapshotAt -Descending);$keep=[Collections.Generic.HashSet[string]]::new()
    foreach($b in @($sorted|Select-Object -First $Config.Retention.KeepLast)){[void]$keep.Add($b.RunId)}
    foreach($id in $Config.Retention.ProtectedRunIds){[void]$keep.Add($id)}
    $weeks=[Collections.Generic.HashSet[string]]::new()
    foreach($b in $sorted){$day=$b.SnapshotAt.UtcDateTime.Date;$week=$day.AddDays(-(([int]$day.DayOfWeek+6)%7)).ToString('yyyy-MM-dd');if($weeks.Count -lt $Config.Retention.KeepWeekly -and $weeks.Add($week)){[void]$keep.Add($b.RunId)}}
    return ,$keep
}

function Read-LocalRetentionRun {
    param($Config,[string]$RunId)
    if($RunId -cnotmatch '^[a-f0-9]{32}$'){throw 'Local retention run is outside the owned namespace'}
    $root=Assert-OwnedBackupPath $Config.OutputRoot (Join-Path $Config.OutputRoot $RunId)
    $directory=Assert-OwnedBackupPath $root (Join-Path $root 'bundle')
    $ledgerPath=Assert-OwnedBackupPath $root (Join-Path $root 'automation-ledger.json')
    foreach($p in @($root,$directory,$ledgerPath)){Assert-ProtectedAutomationFile $p}
    if(!(Test-Path -LiteralPath $directory -PathType Container) -or !(Test-Path -LiteralPath $ledgerPath -PathType Leaf)){throw 'Local retention ownership layout mismatch'}
    foreach($item in @(Get-ChildItem -LiteralPath $root -Force)){if($item.Name -cnotin @('bundle','automation-ledger.json')){throw 'Uncertain extra run file; preserve the entire local bundle'}}
    foreach($item in @(Get-ChildItem -LiteralPath $directory -Force)){if($item.Name -cnotin @('database.dump.age','manifest.json') -or $item.PSIsContainer){throw 'Uncertain extra bundle file; preserve the entire local bundle'}}
    $ledger=Read-AutomationJson $ledgerPath
    $fields=@('Version','Owner','RunId','Status','CleanupStatus','ArchiveSha256','ManifestSha256')
    if($ledger.Count -ne $fields.Count -or @($fields|Where-Object{!$ledger.ContainsKey($_)}).Count -or $ledger.Version -ne 1 -or $ledger.Owner -cne $Config.AutomationId -or $ledger.RunId -cne $RunId -or $ledger.Status -cne 'VERIFIED' -or $ledger.CleanupStatus -cne 'PASS' -or $ledger.ArchiveSha256 -cnotmatch '^[a-f0-9]{64}$' -or $ledger.ManifestSha256 -cnotmatch '^[a-f0-9]{64}$'){throw 'Local run has no matching completed verified ownership ledger'}
    $manifest=Assert-OwnedBackupPath $directory (Join-Path $directory 'manifest.json')
    $archive=Assert-OwnedBackupPath $directory (Join-Path $directory 'database.dump.age')
    if(!(Test-Path -LiteralPath $manifest -PathType Leaf) -or (Get-FileHash -LiteralPath $manifest).Hash.ToLowerInvariant() -cne $ledger.ManifestSha256){throw 'Local manifest metadata changed; preserve'}
    if(!(Test-Path -LiteralPath $archive)){return [pscustomobject]@{RunId=$RunId;Present=$false}} # Metadata-only run: no payload deletion or recreation.
    if(!(Test-Path -LiteralPath $archive -PathType Leaf) -or (Get-Item -LiteralPath $archive).Length -gt $Config.MaxArchiveBytes){throw 'Local ciphertext exceeds verification bound'}
    $bundle=& $script:BackupModule {param($p) Read-BackupManifest $p} $manifest
    Assert-AgeCiphertext $archive
    if($bundle.Data.runId -cne $RunId -or $bundle.Data.sha256 -cne $ledger.ArchiveSha256){throw 'Local ciphertext/manifest does not match the owned ledger'}
    return [pscustomobject]@{RunId=$RunId;Present=$true;Root=$root;ArchivePath=$archive;ManifestPath=$manifest;LedgerPath=$ledgerPath;Ledger=$ledger;Bytes=$bundle.Data.bytes}
}

function Remove-VerifiedLocalRetention {
    param($Config)
    if(!$Config.LocalRetentionEnabled){throw 'Local retention is disabled; separate operator opt-in required'}
    $entries=@(Get-ChildItem -LiteralPath $Config.OutputRoot -Force)
    if($entries.Count -gt 10000){throw 'Local retention exceeds bounded inventory; preserve'}
    $inventory=Get-OffsiteInventory $Config;$valid=@();$uncertain=0;$metadataOnly=0
    foreach($entry in $entries){
        if(!$entry.PSIsContainer -and $entry.Name -cin @('automation-owner.json','automation.lock')){continue}
        try {
            if(!$entry.PSIsContainer -or $entry.Name -cnotmatch '^[a-f0-9]{32}$'){throw 'Out-of-scope local entry; preserve'}
            $local=Read-LocalRetentionRun $Config $entry.Name
            if(!$local.Present){$metadataOnly++;continue}
            if(!$inventory.ContainsKey($local.RunId) -or $inventory[$local.RunId].Count -ne 2){throw 'No complete offsite counterpart; preserve local ciphertext'}
            # Fresh download/hash verification, not old ledger success or metadata alone.
            $remote=Get-VerifiedOffsiteBundle $Config $local.RunId
            if($remote.Archive.Metadata.sha256 -cne $local.Ledger.ArchiveSha256 -or $remote.Archive.ContentLength -ne $local.Bytes -or $remote.Manifest.Metadata.sha256 -cne $local.Ledger.ManifestSha256){throw 'Offsite bundle does not match local ownership hashes'}
            $valid+=[pscustomobject]@{RunId=$local.RunId;SnapshotAt=$remote.SnapshotAt;Local=$local;Remote=$remote}
        } catch {$uncertain++}
    }
    if($uncertain){throw 'Local retention cleanup PENDING: uncertain/out-of-scope runs preserved; no payload deletes attempted'}
    $keep=Get-RetentionKeepSet $Config $valid;$cutoff=[DateTimeOffset]::UtcNow.AddDays(-$Config.Retention.MinimumAgeDays);$deleted=0
    foreach($candidate in @($valid|Sort-Object SnapshotAt -Descending)){
        if($keep.Contains($candidate.RunId) -or $candidate.SnapshotAt -ge $cutoff){continue}
        $local=Read-LocalRetentionRun $Config $candidate.RunId
        if(!$local.Present -or $local.Ledger.ManifestSha256 -cne $candidate.Local.Ledger.ManifestSha256 -or $local.Ledger.ArchiveSha256 -cne $candidate.Local.Ledger.ArchiveSha256){throw 'Local retention changed after planning; preserved'}
        $locks=@()
        try {
            foreach($p in @($local.ManifestPath,$local.LedgerPath)){$locks+=[IO.File]::Open($p,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)}
            foreach($kind in @('database.dump.age','manifest.json')){
                $expected=if($kind -eq 'database.dump.age'){$candidate.Remote.Archive}else{$candidate.Remote.Manifest}
                $key="$($Config.Prefix)$($Config.AutomationId)/$($candidate.RunId)/$kind"
                $head=Get-OffsiteHead $Config $key
                Assert-OffsiteIdentity $Config $head $candidate.RunId $kind $expected.Metadata.sha256 $expected.ContentLength
                if($head.ETag -cne $expected.ETag){throw 'Offsite counterpart changed after verification; preserve local ciphertext'}
            }
            # Recheck layout/hash after provider I/O; the only destructive target is this fixed leaf.
            $checked=Read-LocalRetentionRun $Config $candidate.RunId
            if(!$checked.Present -or $checked.Ledger.ManifestSha256 -cne $local.Ledger.ManifestSha256 -or $checked.Ledger.ArchiveSha256 -cne $local.Ledger.ArchiveSha256){throw 'Local retention content changed before delete; preserved'}
            $payload=Assert-OwnedBackupPath $checked.Root $checked.ArchivePath
            [IO.File]::Delete($payload) # Nonrecursive; never ledger, manifest, directory, wildcard or extra files.
            if(Test-Path -LiteralPath $payload){throw 'Local retention deletion not verified; cleanup PENDING'}
            $deleted++
        } finally {foreach($file in $locks){$file.Dispose()}}
    }
    return [pscustomobject]@{Status='PASS';Cleanup='PASS';DeletedArchives=$deleted;MetadataOnlyRuns=$metadataOnly}
}

function Remove-VerifiedOffsiteRetention {
    param($Config)
    if(!$Config.Retention.Enabled){throw 'Retention requires separate explicit activation'}
    if(!$Config.Retention.ConditionalDeleteVerified){throw 'Conditional DELETE capability is unverified; no remote pruning'}
    $inventory=Get-OffsiteInventory $Config;$valid=@();$uncertain=0
    foreach($id in $inventory.Keys){try{if($inventory[$id].Count -ne 2){throw 'Incomplete bundle'};$valid+=Get-VerifiedOffsiteBundle $Config $id}catch{$uncertain++}}
    # Plan all candidates before any delete. One uncertain bundle aborts cleanup.
    if($uncertain){throw 'Retention cleanup PENDING: uncertain bundles preserved; no deletes attempted'}
    $sorted=@($valid|Sort-Object SnapshotAt -Descending);$keep=Get-RetentionKeepSet $Config $valid
    $cutoff=[DateTimeOffset]::UtcNow.AddDays(-$Config.Retention.MinimumAgeDays);$deleted=0
    foreach($b in $sorted){
        if($keep.Contains($b.RunId) -or $b.SnapshotAt -ge $cutoff){continue}
        foreach($kind in @('manifest.json','database.dump.age')){
            $head=if($kind -eq 'manifest.json'){$b.Manifest}else{$b.Archive};$key="$($Config.Prefix)$($Config.AutomationId)/$($b.RunId)/$kind"
            $current=Get-OffsiteHead $Config $key;Assert-OffsiteIdentity $Config $current $b.RunId $kind $head.Metadata.sha256 $head.ContentLength
            if($current.ETag -cne $head.ETag){throw 'Retention cleanup PENDING: concurrent object change; preserved'}
            Invoke-OffsiteRequest $Config 'delete-object' @('--key',$key,'--if-match',$head.ETag) -AllowFailure|Out-Null
            if(Get-OffsiteHead $Config $key){throw 'Retention cleanup PENDING: delete not verified; uncertain object preserved'}
        }
        $deleted++
    }
    return [pscustomobject]@{Status='PASS';Cleanup='PASS';DeletedBundles=$deleted;LocalRetention='NOT_REQUESTED'}
}

function Invoke-BackupAutomation {
    param([Parameter(Mandatory)][string]$ConfigPath,[ValidateSet('Backup','Resume','Monitor','Retention','LocalRetention')][string]$Mode='Backup',[string]$RunId,[switch]$DryRun)
    $config=Read-BackupAutomationConfig $ConfigPath -DryRun:$DryRun
    if($DryRun){return [pscustomobject]@{Status='DRY_RUN';Mode=$Mode;Bucket=$config.Bucket;Prefix=$config.Prefix;Actions=@('local age backup','conditional ciphertext upload','download SHA256 verification','manifest completion','offsite freshness');Authentication='NOT_CHECKED';Schedule='NOT_REGISTERED'}}
    $ownerPath=Assert-OwnedBackupPath $config.OutputRoot (Join-Path $config.OutputRoot 'automation-owner.json')
    if(!(Test-Path -LiteralPath $config.OutputRoot)){
        [void][IO.Directory]::CreateDirectory($config.OutputRoot)
        & $script:BackupModule {param($p) Protect-BackupPath $p} $config.OutputRoot
        $stream=[IO.File]::Open($ownerPath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
        try{$data=[Text.Encoding]::UTF8.GetBytes((@{Version=1;Owner=$config.AutomationId}|ConvertTo-Json -Compress));$stream.Write($data)}finally{$stream.Dispose()}
        & $script:BackupModule {param($p) Protect-BackupPath $p} $ownerPath
    }
    Assert-ProtectedAutomationFile $config.OutputRoot
    Assert-ProtectedAutomationFile $ownerPath
    $owner=Read-AutomationJson $ownerPath
    if($owner.Version -ne 1 -or $owner.Owner -cne $config.AutomationId){throw 'Output root is not owned by this automation; no ACL/content changes'}
    $lockPath=Assert-OwnedBackupPath $config.OutputRoot (Join-Path $config.OutputRoot 'automation.lock')
    $lock=$null
    try {
        $lock=[IO.File]::Open($lockPath,[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None)
        $drive=[IO.DriveInfo]::new([IO.Path]::GetPathRoot($config.OutputRoot));if($drive.AvailableFreeSpace -lt $config.MinimumFreeBytes){throw 'Insufficient configured disk headroom'}
        switch($Mode){
            'Backup' {
                $backup=Invoke-LocalEncryptedBackup $config
                if(!$backup -or $backup.BackupStatus -cne 'PASS' -or $backup.CleanupStatus -cne 'PASS' -or @($backup.RemainingTargets).Count){throw 'Local backup/cleanup gate failed; no offsite publish'}
                $id=$backup.RunId;if($id -cnotmatch '^[a-f0-9]{32}$'){throw 'Local backup ownership ID missing'}
                $root=Assert-OwnedBackupPath $config.OutputRoot (Join-Path $config.OutputRoot $id)
                if([IO.Path]::GetFullPath($backup.ManifestPath) -ine [IO.Path]::GetFullPath((Join-Path $root 'bundle/manifest.json')) -or [IO.Path]::GetFullPath($backup.ArchivePath) -ine [IO.Path]::GetFullPath((Join-Path $root 'bundle/database.dump.age'))){throw 'Local backup returned paths outside its owned bundle'}
                $ledger=@{Version=1;Owner=$config.AutomationId;RunId=$id;Status='PENDING';CleanupStatus='PASS';ArchiveSha256=(Get-FileHash $backup.ArchivePath -Algorithm SHA256).Hash.ToLowerInvariant();ManifestSha256=(Get-FileHash $backup.ManifestPath -Algorithm SHA256).Hash.ToLowerInvariant()}
                Write-AutomationLedger $config $id $ledger -New
                $result=Publish-AutomationRun $config $id
                $localResult=if($config.LocalRetentionEnabled){Remove-VerifiedLocalRetention $config}else{[pscustomobject]@{Status='DISABLED'}}
                $result|Add-Member -NotePropertyName LocalRetention -NotePropertyValue $localResult
                if($config.Retention.Enabled){Remove-VerifiedOffsiteRetention $config|Out-Null}
                return $result
            }
            'Resume' {return Publish-AutomationRun $config $RunId}
            'Monitor' {return Get-BackupFreshness $config}
            'LocalRetention' {return Remove-VerifiedLocalRetention $config}
            'Retention' {
                if(!$config.Retention.Enabled){throw 'Offsite retention requires explicit activation'}
                $localResult=if($config.LocalRetentionEnabled){Remove-VerifiedLocalRetention $config}else{[pscustomobject]@{Status='DISABLED'}}
                $result=Remove-VerifiedOffsiteRetention $config
                $result.LocalRetention=$localResult
                return $result
            }
        }
    } finally {if($lock){$lock.Dispose()}}
}

function Install-BackupAutomationSchedule {
    param([Parameter(Mandatory)][string]$ConfigPath,[switch]$Register,[Management.Automation.PSCredential]$Credential)
    $c=Read-BackupAutomationConfig $ConfigPath -DryRun:(!$Register)
    $pwsh=(Get-Command pwsh -CommandType Application -ErrorAction Stop|Select-Object -First 1).Source
    $entry=Join-Path $PSScriptRoot 'run-backup-automation.ps1'
    $tasks=@(foreach($mode in @('Backup','Monitor')){[pscustomobject]@{Name="SmartCattleBackup-$($c.AutomationId)-$mode";Mode=$mode;Executable=$pwsh;Arguments="-NoProfile -NonInteractive -File `"$entry`" -ConfigPath `"$ConfigPath`" -Mode $mode";Account=$c.Schedule.Account;Timing=$(if($mode -eq 'Backup'){$c.Schedule.DailyAt}else{'hourly'});TimeZone=$c.Schedule.TimeZoneId}})
    if(!$Register){return [pscustomobject]@{Status='PLAN_ONLY';Tasks=$tasks}}
    if(!$IsWindows -or (Get-TimeZone).Id -cne $c.Schedule.TimeZoneId){throw 'Scheduler requires the configured Windows timezone'}
    if(!$Credential -or $Credential.UserName -cne $c.Schedule.Account){throw 'Explicit matching task-account credential required'}
    foreach($task in $tasks){if(Get-ScheduledTask -TaskName $task.Name -ErrorAction SilentlyContinue){throw 'Task name already exists; no overwrite'}}
    foreach($task in $tasks){
        $action=New-ScheduledTaskAction -Execute $task.Executable -Argument $task.Arguments
        $trigger=if($task.Mode -eq 'Backup'){New-ScheduledTaskTrigger -Daily -At $c.Schedule.DailyAt}else{New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(5) -RepetitionInterval ([TimeSpan]::FromHours(1))}
        $settings=New-ScheduledTaskSettingsSet -MultipleInstances IgnoreNew -StartWhenAvailable -ExecutionTimeLimit ([TimeSpan]::FromHours(2))
        Register-ScheduledTask -TaskName $task.Name -Action $action -Trigger $trigger -Settings $settings -User $Credential.UserName -Password $Credential.GetNetworkCredential().Password -RunLevel Limited|Out-Null
    }
    return [pscustomobject]@{Status='REGISTERED';TaskNames=@($tasks.Name)}
}

Export-ModuleMember -Function Invoke-BackupAutomation,Install-BackupAutomationSchedule
