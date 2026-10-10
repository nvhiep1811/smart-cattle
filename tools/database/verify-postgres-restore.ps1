#requires -Version 7.0
param(
    [string]$Container='smartcattle-phase2c-pg',
    [string]$OutputDirectory='D:/KLTN/smart-cattle/backups/restore-drills',
    [ValidateRange(30,3600)][int]$TimeoutSeconds=600,
    [switch]$DryRun
)
$ErrorActionPreference='Stop'
if ($Container -cne 'smartcattle-phase2c-pg') { throw 'Drill is restricted to the existing SmartCattle test container' }
$expectedRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../backups/restore-drills'))
if (![IO.Path]::IsPathFullyQualified($OutputDirectory) -or [IO.Path]::GetFullPath($OutputDirectory) -ine $expectedRoot) { throw 'Drill output must be the owned repository backup area' }
Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackup.psm1') -Force
$module=Get-Module SmartCattleBackup
& $module {
    param($container,$output,$timeout,$dry,$repoRoot)
    $docker=Resolve-BackupTool docker
    $ports=(Invoke-BackupProcess $docker @('inspect','--format','{{json .NetworkSettings.Ports}}',$container) @{} $timeout).Stdout | ConvertFrom-Json
    if ($ports.'5432/tcp'[0].HostPort -cne '55432') { throw 'Unexpected PostgreSQL test endpoint' }
    $keygen=Resolve-BackupTool age-keygen
    Invoke-BackupProcess $keygen @('--version') @{} $timeout | Out-Null
    if ($dry) {
        $context=New-BackupContext $container 'postgres' 'postgres' $output $null $timeout $true
        [pscustomobject]@{DryRun=$true;Endpoint='test55432';Actions=@('create two fixture databases','JDBC migration/seed','encrypted backup/restore','JDBC verification','owned cleanup');Authentication='not checked'}
        return
    }
    $config=(Invoke-BackupProcess $docker @('inspect','--format','{{json .Config.Env}}',$container) @{} $timeout).Stdout | ConvertFrom-Json
    $settings=@{}
    foreach ($line in $config) { $parts=$line.Split('=',2); $settings[$parts[0]]=$parts[1] }
    $password=ConvertTo-SecureString $settings.POSTGRES_PASSWORD -AsPlainText -Force
    $user=$settings.POSTGRES_USER
    $context=$null; $source=$null; $target=$null; $identity=$null
    $report=[ordered]@{status='FAILED';encryption='NOT_RUN';restore='NOT_RUN';verification='NOT_RUN';cleanup='PENDING';remainingTargets=@();startedAt=[DateTimeOffset]::UtcNow.ToString('o')}
    $timer=[Diagnostics.Stopwatch]::StartNew()
    try {
        $report.gate='preflight'
        $context=New-BackupContext $container 'postgres' $user $output $password $timeout $false
        $source="sc_restore_src_$($context.RunId)"; $target="sc_restore_dst_$($context.RunId)"
        $report.runId=$context.RunId; $report.serverMajor=$context.ServerMajor
        # Persist names before mutation; cleanup also requires matching database marker.
        $ledger=Join-Path $context.RunDirectory 'ownership.json'
        [IO.File]::WriteAllText($ledger,(@{runId=$context.RunId;containerId=$context.ContainerId;source=$source;target=$target} | ConvertTo-Json))
        Invoke-OwnedSql $context 'postgres' "CREATE DATABASE `"$source`"" | Out-Null
        Invoke-OwnedSql $context 'postgres' "COMMENT ON DATABASE `"$source`" IS 'smartcattle-backup:$($context.RunId)'" | Out-Null
        $context.Database=$source
        $identity=Assert-OwnedBackupPath $context.RunDirectory (Join-Path $context.RunDirectory 'identity.txt')
        Invoke-BackupProcess $keygen @('--output',$identity) @{} $timeout | Out-Null
        Protect-BackupPath $identity
        $recipient=(Invoke-BackupProcess $keygen @('-y',$identity) @{} $timeout).Stdout.Trim()
        $fixtureEnv=@{POSTGRES_RESTORE_RUN_ID=$context.RunId;POSTGRES_RESTORE_SOURCE_DB=$source;POSTGRES_RESTORE_TARGET_DB=$target;POSTGRES_RESTORE_USER=$user;POSTGRES_RESTORE_PASSWORD=$settings.POSTGRES_PASSWORD}
        $pwsh=Resolve-BackupTool pwsh
        $fixtureCommand="Set-Location -LiteralPath '$($repoRoot.Replace("'","''"))/services/core-service'; & mvn -q '-Dtest=PostgresRestoreFixtureToolTest' test; exit `$LASTEXITCODE"
        $report.gate='fixture-seed'
        $fixtureEnv.POSTGRES_RESTORE_FIXTURE_MODE='seed'
        Invoke-BackupProcess $pwsh @('-NoProfile','-Command',$fixtureCommand) $fixtureEnv $timeout | Out-Null
        $report.gate='encrypted-backup'
        $backup=Invoke-PostgresBackup $context (Join-Path $context.RunDirectory 'bundle') $recipient
        $report.encryption='PASS'
        $report.gate='real-negative-boundaries'
        $negativeRoot=Assert-OwnedBackupPath $context.RunDirectory (Join-Path $context.RunDirectory 'negative-bundle')
        [void][IO.Directory]::CreateDirectory($negativeRoot)
        $wrongIdentity=Assert-OwnedBackupPath $context.RunDirectory (Join-Path $context.RunDirectory 'wrong-identity.txt')
        try {
            Copy-Item -LiteralPath $backup.ManifestPath -Destination (Join-Path $negativeRoot 'manifest.json')
            Copy-Item -LiteralPath $backup.ArchivePath -Destination (Join-Path $negativeRoot 'database.dump.age')
            $corrupt=[IO.File]::Open((Join-Path $negativeRoot 'database.dump.age'),[IO.FileMode]::Open,[IO.FileAccess]::ReadWrite)
            try { $first=$corrupt.ReadByte(); $corrupt.Position=0; $corrupt.WriteByte([byte]($first -bxor 1)) } finally { $corrupt.Dispose() }
            Invoke-BackupProcess $keygen @('--output',$wrongIdentity) @{} $timeout | Out-Null
            Protect-BackupPath $wrongIdentity
            $cases=@(
                @{name='corrupt-ciphertext';target=$target;manifest=(Join-Path $negativeRoot 'manifest.json');identity=$identity},
                @{name='wrong-identity';target=$target;manifest=$backup.ManifestPath;identity=$wrongIdentity},
                @{name='existing-target';target='postgres';manifest=$backup.ManifestPath;identity=$identity},
                @{name='source-equals-target';target=$source;manifest=$backup.ManifestPath;identity=$identity}
            )
            foreach ($case in $cases) {
                $rejected=$false
                try { Invoke-PostgresRestore $context $case.target $case.manifest $case.identity | Out-Null } catch { $rejected=$true }
                if (!$rejected -or (Invoke-OwnedSql $context 'postgres' "SELECT EXISTS(SELECT 1 FROM pg_database WHERE datname='$target')") -ne 'f') { throw 'Negative restore gate failed' }
            }
            $report.negativeBoundaries='PASS: corrupt ciphertext, wrong identity, existing target, same source/target'
        } finally {
            foreach ($file in @($wrongIdentity,(Join-Path $negativeRoot 'manifest.json'),(Join-Path $negativeRoot 'database.dump.age'))) {
                if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath (Assert-OwnedBackupPath $context.RunDirectory $file) -Force }
            }
            if (Test-Path -LiteralPath $negativeRoot) { Remove-Item -LiteralPath $negativeRoot }
        }
        $report.gate='restore-new-database'
        $restored=Invoke-PostgresRestore $context $target $backup.ManifestPath $identity
        $report.restore=$restored.RestoreStatus
        $report.gate='fixture-verify'
        $fixtureEnv.POSTGRES_RESTORE_FIXTURE_MODE='verify'
        Invoke-BackupProcess $pwsh @('-NoProfile','-Command',$fixtureCommand) $fixtureEnv $timeout | Out-Null
        $report.verification='PASS'
        $report.status='PASS'
    } catch { $report.status='FAILED'; $report.failure='A required gate failed; no provider/application side effects were started' }
    finally {
        $settings.POSTGRES_PASSWORD=$null; $password=$null
        if ($context) {
            $remaining=[Collections.Generic.List[string]]::new()
            foreach ($database in @($target,$source)) {
                if (!$database) { continue }
                try {
                    Remove-OwnedDrillDatabase $context $database $ledger | Out-Null
                } catch { $remaining.Add($database) }
            }
            $artifacts=Remove-OwnedBackupArtifacts $context
            foreach ($left in $artifacts.RemainingTargets) { $remaining.Add($left) }
            if ($identity -and $context.JobsStopped -and (Test-Path -LiteralPath $identity)) { Remove-Item -LiteralPath (Assert-OwnedBackupPath $context.RunDirectory $identity) -Force }
            elseif ($identity -and (Test-Path -LiteralPath $identity)) { $remaining.Add($identity) }
            $report.cleanup=$(if ($remaining.Count) {'PENDING'} else {'PASS'})
            $report.remainingTargets=@($remaining.ToArray())
            if ($remaining.Count) { $report.status='FAILED' }
            $report.durationSeconds=[Math]::Round($timer.Elapsed.TotalSeconds,3)
            $report.endedAt=[DateTimeOffset]::UtcNow.ToString('o')
            $reportPath=Join-Path $context.RunDirectory 'restore-verification.json'
            [IO.File]::WriteAllText($reportPath,($report | ConvertTo-Json -Depth 6))
            [pscustomobject]@{Status=$report.status;ReportPath=$reportPath;Cleanup=$report.cleanup;RemainingTargets=$report.remainingTargets}
        }
    }
    if ($report.status -ne 'PASS') { throw 'Restore drill did not pass; see sanitized report (when preflight succeeded)' }
} $Container $OutputDirectory $TimeoutSeconds $DryRun.IsPresent ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..')))
