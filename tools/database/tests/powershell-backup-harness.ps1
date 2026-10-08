param([Parameter(Mandatory)][string]$Scenario)
$ErrorActionPreference = 'Stop'
Import-Module (Join-Path $PSScriptRoot '../SmartCattleBackup.psm1') -Force
$module = Get-Module SmartCattleBackup
$root = Join-Path ([IO.Path]::GetTempPath()) ('smartcattle-backup-test-' + [Guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($root)
try {
    & $module {
        param($scenario, $root)
        $script:calls = [Collections.Generic.List[object]]::new()
        $script:scenario = $scenario
        $script:root = $root
        $script:canary = Join-Path $root 'keep.txt'
        [IO.File]::WriteAllText($script:canary, 'keep')
        $context = [pscustomobject]@{ RunId = [Guid]::NewGuid().ToString('N'); Container='test-pg'; Database='source_fixture'; User='test_user'; Docker=(Get-Command pwsh).Source; Age=(Get-Command pwsh).Source; RunDirectory=$root; RemoteDirectory='/tmp/smartcattle-backup-test'; RemoteCreated=$false; DryRun=$false; TimeoutSeconds=30; ServerMajor=16; DumpMajor=16; RestoreMajor=16; ContainerId='test-container-id'; Image='test-image'; Password=('CANARY_SECRET_123' | ConvertTo-SecureString -AsPlainText -Force); JobsStopped=$true; StartedAt=[DateTimeOffset]::UtcNow }
        $context.RemoteDirectory="/tmp/smartcattle-backup-$($context.RunId)"
        if ($scenario -ne 'process-boundaries') {
            function script:Invoke-BackupProcess {
                param($FilePath, [string[]]$Arguments, $Environment, $TimeoutSeconds)
                $tool = if ($Arguments -contains 'rev-parse' -or $Arguments -contains 'status') {'git'} elseif ($Arguments -contains 'pg_dump') {'pg_dump'} elseif ($Arguments -contains 'pg_restore') {'pg_restore'} elseif ($Arguments -contains 'cp') {'cp'} elseif ($Arguments -contains 'mkdir') {'mkdir'} elseif ($Arguments -contains 'rm') {'rm'} elseif ($Arguments -contains '--decrypt') {'age-decrypt'} else {'age'}
                $script:calls.Add(@{tool=$tool; args=@($Arguments); operation=if ($tool -eq 'mkdir') {'mkdir'} elseif ($tool -eq 'rm') {'remove'} else {'cli'}})
                if ($Arguments -contains 'inspect') { return [pscustomobject]@{ExitCode=0;Stdout='test-container-id';Stderr=''} }
                if ($script:scenario -in @('secret-failure','delayed-job') -and $tool -eq 'pg_dump') { throw 'External process failed' }
                if ($script:scenario -eq 'wrong-key' -and $tool -eq 'age-decrypt') { throw 'External process failed' }
                if ($tool -eq 'cp') {
                    $dest = $Arguments[-1]
                    if (!$dest.StartsWith('test-pg:') -and !$dest.StartsWith('test-container-id:')) { [IO.File]::WriteAllBytes($dest, [byte[]](80,71,68,77,80,0,1,2,255)) }
                }
                if ($tool -eq 'pg_restore' -and $Arguments -contains '--list') {
                    $major=if ($script:scenario -eq 'archive-major') {15} else {16}
                    return [pscustomobject]@{ExitCode=0;Stdout="; Dumped from database version: $major.14`n; Dumped by pg_dump version: 16.14`n";Stderr=''}
                }
                if ($tool -eq 'pg_restore' -and $Arguments -contains '--file=/dev/null' -and $script:scenario -eq 'archive-payload') { throw 'Corrupt archive payload' }
                if ($tool -eq 'age' -or $tool -eq 'age-decrypt') {
                    $index = [Array]::IndexOf($Arguments,'--output')
                    [IO.File]::WriteAllBytes($Arguments[$index+1],[byte[]](97,103,101,0,1,2,255))
                }
                return [pscustomobject]@{ExitCode=0; Stdout=''; Stderr=''}
            }
            function script:Invoke-OwnedSql {
                param($Context,$Database,$Sql)
                $op = if ($Sql.StartsWith('CREATE DATABASE')) {'create_database'} elseif ($Sql.StartsWith('DROP DATABASE')) {'drop_database'} else {'sql'}
                $script:calls.Add(@{tool='psql'; args=@($Sql); operation=$op})
                if ($Sql.Contains('pg_database') -and $Sql.Contains('EXISTS')) { return $(if ($script:scenario -in @('existing-target','cleanup-marker')) {'t'} else {'f'}) }
                if ($Sql.StartsWith('CREATE DATABASE') -and $script:scenario -eq 'racing-target') { throw 'Database exists' }
                if ($Sql.StartsWith('CREATE DATABASE') -and $script:scenario -eq 'lost-create-ack') { throw 'Acknowledgement lost' }
                if ($Sql.Contains('count(*)')) { return '0' }
                return ''
            }
            function script:Initialize-BackupCredential { param($Context); $Context.RemoteCreated=$true }
        }
        $ok=$false; $failure=''; $manifest=$null; $timeoutDetected=$false; $boundedOutput=$false; $environmentRestored=$false; $finalized=$null; $publicResults=@()
        try {
            switch ($scenario) {
                'public-cleanup-pending' {
                    # Run the actual public entrypoints in child pwsh. Only their
                    # external/context adapters are replaced; finalizer body is real.
                    $helpers=@('Complete-BackupResult','Assert-OwnedBackupPath','Assert-NoReparsePath') | ForEach-Object {
                        "function $_ {`n$((Get-Command $_).ScriptBlock.ToString())`n}"
                    }
                    $fake=@'
function New-BackupContext { $run=Join-Path $PSScriptRoot ([Guid]::NewGuid().ToString('N')); [void][IO.Directory]::CreateDirectory($run); [pscustomobject]@{RunId='fixture-run';RunDirectory=$run} }
function Invoke-PostgresBackup { [pscustomobject]@{BackupStatus='PASS';ArchivePath='fixture-ciphertext'} }
function Invoke-PostgresRestore { [pscustomobject]@{RestoreStatus='PASS';TargetDatabase='fixture_target'} }
function Remove-OwnedBackupArtifacts { [pscustomobject]@{CleanupStatus='PENDING';RemainingTargets=@('/tmp/owned-fixture')} }
'@
                    [IO.File]::WriteAllText((Join-Path $root 'SmartCattleBackup.psm1'),($fake + "`n" + ($helpers -join "`n")))
                    foreach ($entry in @('backup-postgres.ps1','restore-postgres.ps1')) {
                        $path=Join-Path $root $entry
                        Copy-Item -LiteralPath (Join-Path (Split-Path (Get-Module SmartCattleBackup).Path -Parent) $entry) -Destination $path
                        $args=@('-NoProfile','-File',$path,'-Container','fixture','-User','fixture_user')
                        if($entry -eq 'backup-postgres.ps1') { $args+=@('-Database','fixture_source','-OutputDirectory',$root,'-Recipient','fixture') }
                        else { $args+=@('-TargetDatabase','fixture_target','-ManifestPath','fixture','-IdentityPath','fixture','-StagingDirectory',$root) }
                        $start=[Diagnostics.ProcessStartInfo]::new((Get-Command pwsh).Source)
                        $start.UseShellExecute=$false; $start.CreateNoWindow=$true; $start.RedirectStandardOutput=$true; $start.RedirectStandardError=$true
                        foreach($arg in $args){$start.ArgumentList.Add($arg)}
                        $proc=[Diagnostics.Process]::new(); $proc.StartInfo=$start
                        try {
                            [void]$proc.Start()
                            $out=[SmartCattle.BackupPipe]::Read($proc.StandardOutput); $err=[SmartCattle.BackupPipe]::Read($proc.StandardError)
                            if(!$proc.WaitForExit(30000)) { $proc.Kill($true); $proc.WaitForExit(); throw 'Owned entrypoint test timed out' }
                            $publicResults+=@{entry=$entry;exitCode=$proc.ExitCode;stdout=$out.GetAwaiter().GetResult();stderr=$err.GetAwaiter().GetResult()}
                        } finally { $proc.Dispose() }
                    }
                    $ok=$true
                }
                'cleanup-pending-result' {
                    $context.RemoteCreated=$true; $context.JobsStopped=$false
                    $result=[pscustomobject]@{RunId=$context.RunId;ArchivePath='owned-ciphertext';BackupStatus='PASS'}
                    # Capture direct console summary separately from the harness JSON.
                    $before=[Console]::Out; $writer=[IO.StringWriter]::new()
                    try { [Console]::SetOut($writer); Complete-BackupResult $context $result | Out-Null } catch { $failure=$_.Exception.Message }
                    finally { [Console]::SetOut($before); $writer.Dispose() }
                    $finalized=$result
                    $ok=!$failure
                }
                { $_ -in @('cleanup-marker','cleanup-ledger','cleanup-active-job') } {
                    $source="sc_restore_src_$($context.RunId)"
                    $ledger=Join-Path $root 'ownership.json'
                    [IO.File]::WriteAllText($ledger,(@{runId=$context.RunId;containerId=$(if ($scenario -eq 'cleanup-ledger') {'foreign-id'} else {'test-container-id'});source=$source;target="sc_restore_dst_$($context.RunId)"} | ConvertTo-Json))
                    if ($scenario -eq 'cleanup-active-job') { $context.JobsStopped=$false }
                    Remove-OwnedDrillDatabase $context $source $ledger | Out-Null
                    $ok=$true
                }
                'process-boundaries' {
                    $exe=(Get-Command pwsh).Source
                    try { Invoke-BackupProcess $exe @('-NoProfile','-Command','Start-Sleep -Seconds 40') @{} 1 | Out-Null } catch { $timeoutDetected=$_.Exception.Message -match 'timeout' }
                    $before=[Environment]::GetEnvironmentVariable('BACKUP_CHILD_TEST')
                    $p=Invoke-BackupProcess $exe @('-NoProfile','-Command',"[Console]::Write(('x' * 200000))") @{BACKUP_CHILD_TEST='child'} 30
                    $boundedOutput=$p.Stdout.Length -le 65536
                    $environmentRestored=[Environment]::GetEnvironmentVariable('BACKUP_CHILD_TEST') -eq $before
                    $ok=$true
                }
                'injection' { New-BackupContext '-bad;echo' 'db;drop' 'user' (Join-Path $root 'run') $context.Password 30 $false | Out-Null }
                'path-escape' { Assert-OwnedBackupPath $root (Join-Path $root '../escape') | Out-Null }
                'junction' {
                    $other=Join-Path $root 'other'; [void][IO.Directory]::CreateDirectory($other)
                    $junction=Join-Path $root 'junction'
                    New-Item -ItemType Junction -Path $junction -Target $other | Out-Null
                    Assert-OwnedBackupPath $root (Join-Path $junction 'keep.txt') | Out-Null
                }
                'existing-output' {
                    $out=Join-Path $root 'bundle'; [void][IO.Directory]::CreateDirectory($out)
                    [IO.File]::WriteAllText((Join-Path $out 'database.dump.age'),'keep')
                    Invoke-PostgresBackup $context $out ('age1' + ('q'*58)) | Out-Null
                }
                'missing-age' { $context.Age=$null; Invoke-PostgresBackup $context (Join-Path $root 'bundle') ('age1' + ('q'*58)) | Out-Null }
                'dry-run' { $context.DryRun=$true; Invoke-PostgresBackup $context (Join-Path $root 'bundle') ('age1' + ('q'*58)) | Out-Null; $ok=$true }
                default {
                    $bundle=Join-Path $root 'bundle'
                    $backup=Invoke-PostgresBackup $context $bundle ('age1' + ('q'*58))
                    $manifest=Get-Content -LiteralPath $backup.ManifestPath -Raw | ConvertFrom-Json
                    if ($scenario -in @('backup','secret-failure','delayed-job')) { $ok=$true; break }
                    $script:calls.Clear()
                    $identity=Join-Path $root 'identity.txt'; [IO.File]::WriteAllText($identity,'fixture')
                    if ($scenario -eq 'corrupt') { [IO.File]::AppendAllText($backup.ArchivePath,'bad') }
                    if ($scenario -eq 'major-mismatch') { $manifest.serverMajor=17; [IO.File]::WriteAllText($backup.ManifestPath,($manifest | ConvertTo-Json -Depth 8)) }
                    if ($scenario -eq 'traversal-manifest') { $manifest.archive='../keep.txt'; [IO.File]::WriteAllText($backup.ManifestPath,($manifest | ConvertTo-Json -Depth 8)) }
                    Invoke-PostgresRestore $context 'restore_fixture' $backup.ManifestPath $identity | Out-Null
                    $ok=$true
                }
            }
        } catch { $failure=$_.Exception.Message }
        $cleanup=$null
        if ($scenario -notin @('injection','junction','path-escape','process-boundaries')) { $cleanup=Remove-OwnedBackupArtifacts $context }
        $attempt=Join-Path $root 'restore-attempt.json'
        @{ok=$ok; error=$failure; calls=@($script:calls.ToArray()); manifest=$manifest; plaintextRemaining=(Test-Path (Join-Path $root 'database.dump')); canaryPreserved=(Get-Content $script:canary -Raw) -eq 'keep'; artifactsCreated=(Test-Path (Join-Path $root 'bundle')); timeoutDetected=$timeoutDetected; boundedOutput=$boundedOutput; environmentRestored=$environmentRestored;cleanup=$cleanup;finalized=$finalized;jobsStopped=$context.JobsStopped;publicResults=$publicResults;attempt=$(if(Test-Path $attempt){Get-Content $attempt -Raw|ConvertFrom-Json}else{$null})} | ConvertTo-Json -Depth 12 -Compress
    } $Scenario $root
} finally {
    # This harness owns only this exact random temp directory. Do not follow its test junction.
    $junction=Join-Path $root 'junction'
    if (Test-Path -LiteralPath $junction) { Remove-Item -LiteralPath $junction -Force }
    if ([IO.Path]::GetFullPath($root).StartsWith([IO.Path]::GetFullPath([IO.Path]::GetTempPath()),[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $root -Leaf) -match '^smartcattle-backup-test-[a-f0-9]{32}$') { Remove-Item -LiteralPath $root -Recurse -Force }
}
