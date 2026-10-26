#requires -Version 7.0
param([Parameter(Mandatory)][string]$Scenario,[string]$NativeReportDirectory,
      [string]$LiveR2ConfigPath,[switch]$ApproveLiveR2)
$ErrorActionPreference='Stop'
if(($LiveR2ConfigPath -or $ApproveLiveR2) -and
   (!$ApproveLiveR2 -or !$LiveR2ConfigPath -or $Scenario -cne 'native-fixture')){
    throw 'Live R2 fixture requires explicit approval and the native-fixture scenario'
}
$path=Join-Path $PSScriptRoot '../SmartCattleBackupAutomation.psm1'
if (!(Test-Path -LiteralPath $path)) { @{ok=$false;error='Backup automation not implemented';calls=@();backupCalls=0} | ConvertTo-Json -Compress; exit 0 }
Import-Module $path -Force
$module=Get-Module SmartCattleBackupAutomation
$root=Join-Path ([IO.Path]::GetTempPath()) ('sc-offsite-test-' + [Guid]::NewGuid().ToString('N'))
$migrationRoot=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../../services/core-service/src/main/resources/db/migration'))
[void][IO.Directory]::CreateDirectory($root)
try {
    # Protect the enclosing directory before config, DPAPI credentials or age
    # identity exist. Leaf ACLs alone do not protect directory ownership/layout.
    & $module {param($p) & $script:BackupModule {param($target) Protect-BackupPath $target} $p} $root
    & $module {
        param($scenario,$root,$migrationRoot,$nativeReportDirectory,$liveR2ConfigPath)
        $script:store=@{}; $script:calls=[Collections.Generic.List[object]]::new(); $script:backupCalls=0
        $script:scenario=$scenario; $script:attempts=0; $script:taskWrites=0; $script:root=$root
        $script:oldArchiveHeads=0
        $script:runId='b'*32; $script:oldId='c'*32; $owner=if($liveR2ConfigPath){[Guid]::NewGuid().ToString('N')}else{'a'*32}
        $fixtureRootProtected=if($IsWindows){(Get-Acl -LiteralPath $root).AreAccessRulesProtected}else{(([int][IO.File]::GetUnixFileMode($root) -band 63) -eq 0)}
        function script:FixtureBundle($id,$hours=0) {
            $dir=Join-Path $script:root "output/$id/bundle"; [void][IO.Directory]::CreateDirectory($dir)
            $archive=Join-Path $dir 'database.dump.age'; $manifest=Join-Path $dir 'manifest.json'
            [IO.File]::WriteAllText($archive,"age-encryption.org/v1`nfixture-ciphertext")
            $date=[DateTimeOffset]::UtcNow.AddHours(-$hours).ToString('o')
            $data=[ordered]@{version=1;runId=$id;startedAt=$date;endedAt=$date;sourceContainerId='test-container';sourceDatabase='source_fixture';image='test-image';serverMajor=16;dumpMajor=16;restoreMajor=16;gitCommit='test';dirty=$false;format='custom';archive='database.dump.age';bytes=(Get-Item $archive).Length;sha256=(Get-FileHash $archive -Algorithm SHA256).Hash.ToLowerInvariant()}
            [IO.File]::WriteAllText($manifest,($data | ConvertTo-Json))
            return [pscustomobject]@{RunId=$id;ArchivePath=$archive;ManifestPath=$manifest;BackupStatus='PASS';CleanupStatus='PASS';RemainingTargets=@()}
        }
        function script:SeedRemote($id,$hours) {
            $bundle=FixtureBundle $id $hours
            foreach ($file in @('database.dump.age','manifest.json')) {
                $local=Join-Path (Split-Path $bundle.ManifestPath) $file; $bytes=[IO.File]::ReadAllBytes($local)
                $hash=(Get-FileHash $local -Algorithm SHA256).Hash.ToLowerInvariant()
                $script:store["db-backups/$('a'*32)/$id/$file"]=@{Bytes=$bytes;Metadata=@{owner=('a'*32);run=$id;sha256=$hash;kind=$file};ETag='"'+$hash+'"'}
            }
        }
        function script:SeedOwnedLocal($id,$hours) {
            SeedRemote $id $hours
            $run=Join-Path $script:root "output/$id"
            $bundle=Join-Path $run 'bundle'
            $ledger=Join-Path $run 'automation-ledger.json'
            $data=@{Version=1;Owner=('a'*32);RunId=$id;Status='VERIFIED';CleanupStatus='PASS';ArchiveSha256=(Get-FileHash (Join-Path $bundle 'database.dump.age')).Hash.ToLowerInvariant();ManifestSha256=(Get-FileHash (Join-Path $bundle 'manifest.json')).Hash.ToLowerInvariant()}
            [IO.File]::WriteAllText($ledger,($data|ConvertTo-Json))
            foreach($p in @($run,$bundle,$ledger)){& $script:BackupModule {param($p) Protect-BackupPath $p} $p}
        }
        if ($scenario -ne 'native-fixture') { function script:Invoke-LocalEncryptedBackup {
            param($Config)
            $script:backupCalls++
            $bundle=FixtureBundle $script:runId
            if($script:scenario -eq 'local-retention-backup'){
                # Mirror the hardened backup's protected new run/bundle, with no preexisting ledger.
                foreach($p in @((Split-Path (Split-Path $bundle.ManifestPath)),(Split-Path $bundle.ManifestPath))){& $script:BackupModule {param($p) Protect-BackupPath $p} $p}
            }
            if ($script:scenario -eq 'cleanup-pending') { $bundle.CleanupStatus='PENDING' }
            if ($script:scenario -eq 'plaintext') { [IO.File]::WriteAllText($bundle.ArchivePath,'PGDMP plaintext'); $data=Get-Content $bundle.ManifestPath -Raw | ConvertFrom-Json; $data.bytes=(Get-Item $bundle.ArchivePath).Length; $data.sha256=(Get-FileHash $bundle.ArchivePath).Hash.ToLowerInvariant(); [IO.File]::WriteAllText($bundle.ManifestPath,($data|ConvertTo-Json)) }
            if ($script:scenario -eq 'local-corrupt') { [IO.File]::AppendAllText($bundle.ArchivePath,'corrupt') }
            return $bundle
        } }
        if ($scenario -ne 'child-env' -and !$liveR2ConfigPath) {
            function script:Invoke-OffsiteCli {
                param($Config,[string[]]$Arguments)
                $op=$Arguments[1]; $keyIndex=[Array]::IndexOf($Arguments,'--key'); $key=if($keyIndex -ge 0){$Arguments[$keyIndex+1]}else{''}
                $conditionalIndex=[Array]::IndexOf($Arguments,'--if-none-match'); if($conditionalIndex -lt 0){$conditionalIndex=[Array]::IndexOf($Arguments,'--if-match')}
                $conditional=if($conditionalIndex -ge 0){$Arguments[$conditionalIndex+1]}else{$null}
                $script:calls.Add(@{op=$op;key=$key;conditional=$conditional;bucket=$Config.Bucket})
                $code=0; $out=@{}; $err=''
                if ($op -eq 'head-object') {
                    if($key -eq "db-backups/$('a'*32)/$script:oldId/database.dump.age"){
                        $script:oldArchiveHeads++
                        if($script:oldArchiveHeads -eq 3 -and $script:scenario -eq 'local-retention-remote-race'){$script:store[$key].ETag='"changed-after-verification"'}
                        if($script:oldArchiveHeads -eq 3 -and $script:scenario -eq 'local-retention-local-race'){[IO.File]::AppendAllText((Join-Path $script:root "output/$script:oldId/bundle/database.dump.age"),'changed-after-plan')}
                    }
                    if ($script:scenario -eq 'head-denied') { $code=1;$err='An error occurred (403) when calling the HeadObject operation' }
                    elseif (!$script:store.ContainsKey($key)) { $code=1;$err='An error occurred (404) when calling the HeadObject operation' }
                    else { $obj=$script:store[$key]; $out=@{ContentLength=$obj.Bytes.Length;Metadata=$obj.Metadata;ETag=$obj.ETag} }
                } elseif ($op -eq 'put-object') {
                    $script:attempts++
                    if ($conditional -ne '*') { throw 'Unsafe unconditioned put' }
                    if ($script:store.ContainsKey($key)) { $code=1;$err='PreconditionFailed' }
                    elseif ($script:scenario -eq 'resume' -or ($script:scenario -eq 'retry' -and $script:attempts -le 2)) { $code=1;$err='RequestTimeout' }
                    else {
                        $local=$Arguments[[Array]::IndexOf($Arguments,'--body')+1]
                        $metadata=$Arguments[[Array]::IndexOf($Arguments,'--metadata')+1] | ConvertFrom-Json -AsHashtable
                        $bytes=[IO.File]::ReadAllBytes($local); $hash=(Get-FileHash $local -Algorithm SHA256).Hash.ToLowerInvariant()
                        $script:store[$key]=@{Bytes=$bytes;Metadata=$metadata;ETag='"'+$hash+'"'}
                        if ($script:scenario -eq 'lost-ack' -and $script:attempts -eq 1) { $code=1;$err='RequestTimeout' }
                    }
                } elseif ($op -eq 'get-object') {
                    if (!$script:store.ContainsKey($key)) { $code=1;$err='NoSuchKey' }
                    else {
                        $obj=$script:store[$key]
                        if ($conditional -cne $obj.ETag) { $code=1;$err='PreconditionFailed' }
                        else {
                            $bytes=$obj.Bytes
                            if (($script:scenario -in @('corrupt-download','retention-corrupt','local-retention-remote-corrupt') -and $key.EndsWith('.age')) -or ($script:scenario -eq 'manifest-corrupt' -and $key.EndsWith('manifest.json'))) { $bytes=[byte[]](1,2,3) }
                            [IO.File]::WriteAllBytes($Arguments[-1],$bytes)
                            if($script:scenario -eq 'verification-cleanup'){[IO.File]::WriteAllText((Join-Path (Split-Path $Arguments[-1]) 'preserve-unknown.txt'),'uncertain')}
                        }
                    }
                } elseif ($op -eq 'list-objects-v2') {
                    $prefix=$Arguments[[Array]::IndexOf($Arguments,'--prefix')+1]
                    $out=@{IsTruncated=$false;Contents=@($script:store.Keys | Where-Object {$_.StartsWith($prefix)} | Sort-Object | ForEach-Object {@{Key=$_;LastModified=[DateTimeOffset]::UtcNow.ToString('o')}})}
                    if($script:scenario -eq 'monitor-missing'){$out.Remove('Contents')} # Real empty S3 response omits Contents.
                } elseif ($op -eq 'delete-object') {
                    if ($script:scenario -in @('retention-delete-failed','live-canary-delete-denied')) { $code=1;$err='AccessDenied' }
                    elseif($script:scenario -eq 'live-canary-ignore-delete'){$script:store.Remove($key)}
                    elseif (!$script:store.ContainsKey($key) -or $conditional -cne $script:store[$key].ETag) { $code=1;$err='PreconditionFailed' }
                    else { $script:store.Remove($key) }
                } else { throw "Unexpected fixture operation: $op" }
                return [pscustomobject]@{ExitCode=$code;Stdout=($out|ConvertTo-Json -Depth 10 -Compress);Stderr=$err}
            }
        }
        foreach($name in @('db.xml','r2.ini')) { $p=Join-Path $root $name; [IO.File]::WriteAllText($p,'CANARY_SECRET'); & $script:BackupModule {param($p) Protect-BackupPath $p} $p }
        $config=@{Version=1;Enabled=$true;AutomationId=$owner;Bucket='smartcattle-backups';Prefix='db-backups/';Endpoint=('https://'+('d'*32)+'.r2.cloudflarestorage.com');AwsCliPath=(Get-Command pwsh).Source;AwsProfile='db-backups';R2CredentialFile=(Join-Path $root 'r2.ini');DatabaseCredentialFile=(Join-Path $root 'db.xml');Container='fixture-pg';Database='source_fixture';BackupUser='backup_role';AgeRecipient=('age1'+('q'*58));OutputRoot=(Join-Path $root 'output');FreshnessHours=24;Attempts=3;TimeoutSeconds=30;MaxArchiveBytes=1048576;MinimumFreeBytes=0;Retention=@{Enabled=$false;KeepLast=1;KeepWeekly=0;MinimumAgeDays=14;ProtectedRunIds=@()};Schedule=@{Account='fixture-account';DailyAt='02:00';TimeZoneId='SE Asia Standard Time'}}
        # The fake S3 adapter explicitly enforces mismatched ETags. This is not
        # an attestation for Cloudflare or any actual operator configuration.
        $config.Retention.ConditionalDeleteVerified=$true
        if($liveR2ConfigPath){
            # Use only dedicated offsite references. Never activate or modify the
            # operator's incomplete source DB/schedule config for a fixture run.
            Assert-ProtectedAutomationFile $liveR2ConfigPath
            $liveConfig=Read-AutomationJson $liveR2ConfigPath
            if($liveConfig.Bucket -cne 'smartcattle-backups' -or $liveConfig.Prefix -cne 'db-backups/' -or
               $liveConfig.Endpoint -cnotmatch '^https://[a-f0-9]{32}\.r2\.cloudflarestorage\.com$'){
                throw 'Live fixture target does not match the approved backup boundary'
            }
            Assert-ProtectedAutomationFile $liveConfig.R2CredentialFile
            Assert-AutomationPath $liveConfig.AwsCliPath
            foreach($key in @('Bucket','Prefix','Endpoint','AwsCliPath','AwsProfile','R2CredentialFile')){$config[$key]=$liveConfig[$key]}
            # No retention activation/attestation is inherited from the operator.
            $config.Retention.ConditionalDeleteVerified=$false
        }
        [void][IO.Directory]::CreateDirectory($config.OutputRoot)
        & $script:BackupModule {param($p) Protect-BackupPath $p} $config.OutputRoot
        $ownerPath=Join-Path $config.OutputRoot 'automation-owner.json'
        [IO.File]::WriteAllText($ownerPath,(@{Version=1;Owner=$owner}|ConvertTo-Json))
        & $script:BackupModule {param($p) Protect-BackupPath $p} $ownerPath
        if ($scenario -eq 'bad-prefix') { $config.Prefix='attachments/' }
        if ($scenario -eq 'bad-bucket') { $config.Bucket='public-bucket' }
        if ($scenario -eq 'dedicated-bucket') { $config.Bucket='smartcattle-backups' }
        if ($scenario -eq 'shared-app-bucket') { $config.Bucket='smartcattle-attachments' }
        if ($scenario -eq 'bad-endpoint') { $config.Endpoint='http://localhost:8000' }
        if ($scenario -eq 'traversal') { $config.OutputRoot=Join-Path $root '../escape' }
        if ($scenario -eq 'app-env') { $config.R2CredentialFile=Join-Path $root '.env' }
        if ($scenario -eq 'unsafe-secret') { $config.R2CredentialFile=Join-Path $root 'unsafe.ini';[IO.File]::WriteAllText($config.R2CredentialFile,'CANARY_SECRET') }
        $configPath=Join-Path $root 'automation.json'; $json=$config|ConvertTo-Json -Depth 6
        if ($scenario -eq 'duplicate-config') {$json=$json.Replace('"Version": 1','"Version": 1, "Version": 1')}
        [IO.File]::WriteAllText($configPath,$json); & $script:BackupModule {param($p) Protect-BackupPath $p} $configPath
        if ($scenario -eq 'collision') { SeedRemote $script:runId 0; $script:store["db-backups/$owner/$script:runId/database.dump.age"].Metadata.owner='e'*32 }
        $mode='Backup';$dry=$false;$firstFailed=$false;$result=$null;$ok=$false;$errorMessage='';$lock=$null;$child=$null;$environmentRestored=$false
        $nativeContext=$null;$nativeSource=$null;$nativeTarget=$null;$nativeLedger=$null;$nativeReport=$null;$preserveNative=$false
        $liveState=@{ConditionalDeleteVerified=$false;Objects=[Collections.Generic.List[object]]::new()}
        $localRetention=$null;$localArchiveLock=$null;$liveCanary=$null
        try {
            if($scenario.StartsWith('local-retention')){
                $mode='LocalRetention';$config['LocalRetentionEnabled']=$scenario -notin @('local-retention-disabled','local-retention-entrypoint')
                if($scenario -ne 'local-retention-backup'){SeedOwnedLocal $script:runId $(if($scenario -eq 'local-retention-keep-last'){24*20}else{0})}
                SeedOwnedLocal $script:oldId (24*60)
                $oldRoot=Join-Path $config.OutputRoot $script:oldId
                $oldArchive=Join-Path $oldRoot 'bundle/database.dump.age';$oldManifest=Join-Path $oldRoot 'bundle/manifest.json';$oldLedger=Join-Path $oldRoot 'automation-ledger.json'
                $newArchive=Join-Path $config.OutputRoot "$script:runId/bundle/database.dump.age"
                $manifestBefore=(Get-FileHash $oldManifest).Hash;$ledgerBefore=(Get-FileHash $oldLedger).Hash
                if($scenario -eq 'local-retention-policy'){
                    $config.Retention.KeepWeekly=2
                    SeedOwnedLocal ('d'*32) (24*8);SeedOwnedLocal ('e'*32) (24*4);SeedOwnedLocal ('f'*32) (24*45)
                    $config.Retention.ProtectedRunIds=@('f'*32)
                }
                if($scenario -eq 'local-retention-weekly'){$config.Retention.KeepWeekly=2}
                if($scenario -eq 'local-retention-min-age'){$config.Retention.MinimumAgeDays=90}
                if($scenario -eq 'local-retention-missing'){$script:store.Remove("db-backups/$owner/$script:oldId/manifest.json")}
                if($scenario -eq 'local-retention-foreign'){$saved=Get-Content $oldLedger -Raw|ConvertFrom-Json;$saved.Owner='e'*32;[IO.File]::WriteAllText($oldLedger,($saved|ConvertTo-Json))}
                if($scenario -eq 'local-retention-pending'){$saved=Get-Content $oldLedger -Raw|ConvertFrom-Json;$saved.CleanupStatus='PENDING';[IO.File]::WriteAllText($oldLedger,($saved|ConvertTo-Json))}
                if($scenario -eq 'local-retention-corrupt'){[IO.File]::AppendAllText($oldArchive,'corrupt')}
                if($scenario -eq 'local-retention-extra'){[IO.File]::WriteAllText((Join-Path $oldRoot 'bundle/unknown.txt'),'KEEP_UNKNOWN')}
                if($scenario -eq 'local-retention-outside'){
                    $outside=Join-Path $root 'outside';[void][IO.Directory]::CreateDirectory($outside);[IO.File]::WriteAllText((Join-Path $outside 'database.dump.age'),'KEEP_OUTSIDE')
                    $link=Join-Path $oldRoot 'bundle/escape'
                    if($IsWindows){New-Item -ItemType Junction -Path $link -Target $outside|Out-Null}else{New-Item -ItemType SymbolicLink -Path $link -Target $outside|Out-Null}
                }
                if($scenario -eq 'local-retention-bundle-link'){
                    $outside=Join-Path $root 'outside';[void][IO.Directory]::CreateDirectory($outside)
                    Copy-Item -LiteralPath $oldArchive -Destination (Join-Path $outside 'database.dump.age')
                    Copy-Item -LiteralPath $oldManifest -Destination (Join-Path $outside 'manifest.json')
                    # Fixed synthetic leaves only; replace our fixture directory with a link.
                    [IO.File]::Delete($oldArchive);[IO.File]::Delete($oldManifest);[IO.Directory]::Delete((Join-Path $oldRoot 'bundle'),$false)
                    $link=Join-Path $oldRoot 'bundle'
                    if($IsWindows){New-Item -ItemType Junction -Path $link -Target $outside|Out-Null}else{New-Item -ItemType SymbolicLink -Path $link -Target $outside|Out-Null}
                }
                if($scenario -eq 'local-retention-delete-failed'){$localArchiveLock=[IO.File]::Open($oldArchive,[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)}
                if($scenario -eq 'local-retention-dry-run'){$dry=$true}
                if($scenario -eq 'local-retention-combined'){$mode='Retention';$config.Retention.Enabled=$true}
                if($scenario -eq 'local-retention-backup'){$mode='Backup'}
                $ledgerBefore=(Get-FileHash $oldLedger).Hash
                [IO.File]::WriteAllText($configPath,($config|ConvertTo-Json -Depth 6))
                $script:calls.Clear()
            }
            if ($scenario.StartsWith('monitor-')) { $mode='Monitor'; if($scenario -ne 'monitor-missing'){SeedRemote $script:runId $(if($scenario -eq 'monitor-stale'){30}else{0})} }
            if ($scenario.StartsWith('retention')) {
                $mode='Retention'; $config.Retention.Enabled=$true; [IO.File]::WriteAllText($configPath,($config|ConvertTo-Json -Depth 6)); SeedRemote $script:runId 0; SeedRemote $script:oldId (24*30)
                if($scenario -eq 'retention-capability-unverified'){
                    $config.Retention.ConditionalDeleteVerified=$false
                    [IO.File]::WriteAllText($configPath,($config|ConvertTo-Json -Depth 6))
                }
                if ($scenario -eq 'retention-incomplete') { $script:store.Remove("db-backups/$owner/$script:oldId/manifest.json") }
                if ($scenario -eq 'retention-foreign') { $script:store["db-backups/$owner/$script:oldId/database.dump.age"].Metadata.owner='e'*32 }
            }
            if ($scenario -eq 'dry-run') { $dry=$true }
            if ($scenario -eq 'locked') { [void][IO.Directory]::CreateDirectory($config.OutputRoot); $lock=[IO.File]::Open((Join-Path $config.OutputRoot 'automation.lock'),[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None) }
            if ($scenario -eq 'schedule-plan') { $result=Install-BackupAutomationSchedule -ConfigPath $configPath; $ok=$true }
            elseif($scenario -eq 'local-retention-entrypoint'){
                $start=[Diagnostics.ProcessStartInfo]::new((Get-Command pwsh).Source)
                $start.UseShellExecute=$false;$start.CreateNoWindow=$true;$start.RedirectStandardOutput=$true;$start.RedirectStandardError=$true
                foreach($arg in @('-NoProfile','-NonInteractive','-File',(Join-Path $PSScriptRoot '../run-backup-automation.ps1'),'-ConfigPath',$configPath,'-Mode','LocalRetention')){$start.ArgumentList.Add($arg)}
                $process=[Diagnostics.Process]::Start($start)
                try{
                    $out=$process.StandardOutput.ReadToEndAsync();$err=$process.StandardError.ReadToEndAsync()
                    if(!$process.WaitForExit(30000)){$process.Kill($true);$process.WaitForExit();throw 'Owned fixture entrypoint timed out'}
                    $result=@{ExitCode=$process.ExitCode;Stdout=$out.GetAwaiter().GetResult();Stderr=$err.GetAwaiter().GetResult()};$ok=$true
                }finally{$process.Dispose()}
            }
            elseif($scenario.StartsWith('live-canary')){
                . (Join-Path $PSScriptRoot 'live-r2-fixture-helpers.ps1')
                # Fake only the external age executable. Exercise the actual
                # canary/hash/conditional request/cleanup behavior unchanged.
                & $script:BackupModule {
                    function script:Resolve-BackupTool {param($Name);return (Get-Command pwsh).Source}
                    function script:Invoke-BackupProcess {
                        param($FilePath,$Arguments,$Environment,$TimeoutSeconds)
                        if($Arguments[0] -cne '--encrypt'){throw 'Unexpected age double call'}
                        [IO.File]::WriteAllText($Arguments[4],"age-encryption.org/v1`nSYNTHETIC CIPHERTEXT")
                        return [pscustomobject]@{ExitCode=0;Stdout='';Stderr=''}
                    }
                }
                $canaryRoot=Join-Path $root 'canary';[void][IO.Directory]::CreateDirectory($canaryRoot)
                & $script:BackupModule {param($p) Protect-BackupPath $p} $canaryRoot
                $result=Test-LiveR2FixtureCanary $config $canaryRoot $liveState
                Remove-LiveR2FixtureObjects $config $liveState
                $ok=$true
            }
            elseif ($scenario -eq 'native-fixture') {
                $nativeReport=[ordered]@{Status='FAILED';Mode='POSTGRES_NATIVE_NO_MAVEN';Backup='NOT_RUN';Offsite='FAKE_CLI_NOT_R2';Restore='NOT_RUN';DataAndConstraints='NOT_RUN';Cleanup='PENDING';RemainingTargets=@()}
                if($liveR2ConfigPath){
                    . (Join-Path $PSScriptRoot 'live-r2-fixture-helpers.ps1')
                    $nativeReport.Mode='POSTGRES_NATIVE_LIVE_R2_FIXTURE'
                    $nativeReport.Offsite='LIVE_R2_NOT_VERIFIED'
                    $nativeReport['Bucket']=$config.Bucket
                    $nativeReport['RemoteOwner']=$owner
                }
                # Fail closed even if context assignment or the finalizer itself
                # throws. Release this guard only after a durable cleanup report.
                $global:PreservedNativeFixture=$root
                # All credential reads remain inside the protected harness, never console/logs.
                $script:nativeSeed=& $script:BackupModule {
                    param($root)
                    $docker=Resolve-BackupTool docker
                    $container='smartcattle-phase2c-pg'
                    $ports=(Invoke-BackupProcess $docker @('inspect','--format','{{json .NetworkSettings.Ports}}',$container) @{} 30).Stdout|ConvertFrom-Json
                    if($ports.'5432/tcp'[0].HostPort -cne '55432'){throw 'Native fixture endpoint mismatch'}
                    $settings=@{}
                    $lines=(Invoke-BackupProcess $docker @('inspect','--format','{{json .Config.Env}}',$container) @{} 30).Stdout|ConvertFrom-Json
                    foreach($line in $lines){$parts=$line.Split('=',2);if($parts[0] -in @('POSTGRES_USER','POSTGRES_PASSWORD')){$settings[$parts[0]]=$parts[1]}}
                    $password=ConvertTo-SecureString $settings.POSTGRES_PASSWORD -AsPlainText -Force
                    $settings.POSTGRES_PASSWORD=$null;$lines=$null
                    $credentialFile=Join-Path $root 'db.xml'
                    $password|Export-Clixml -LiteralPath $credentialFile
                    # Already owner-only before Export-Clixml; the automation validates it again.
                    # Reapplying a new FileSecurity after DPAPI export requires SeSecurityPrivilege.
                    $ctx=New-BackupContext $container 'postgres' $settings.POSTGRES_USER (Join-Path $root 'native-control') $password 120 $false
                    $source="sc_restore_src_$($ctx.RunId)";$target="sc_restore_dst_$($ctx.RunId)"
                    $ledger=Join-Path $ctx.RunDirectory 'fixture-ownership.json'
                    [IO.File]::WriteAllText($ledger,(@{runId=$ctx.RunId;containerId=$ctx.ContainerId;source=$source;target=$target}|ConvertTo-Json))
                    return [pscustomobject]@{Context=$ctx;Source=$source;Target=$target;Ledger=$ledger}
                } $root
                $nativeContext=$script:nativeSeed.Context;$nativeSource=$script:nativeSeed.Source;$nativeTarget=$script:nativeSeed.Target;$nativeLedger=$script:nativeSeed.Ledger
                $identity=Join-Path $nativeContext.RunDirectory 'fixture-identity.txt'
                $recipient=& $script:BackupModule {
                    param($ctx,$source,$identity,$migrationRoot)
                    Invoke-OwnedSql $ctx 'postgres' "CREATE DATABASE `"$source`""|Out-Null
                    Invoke-OwnedSql $ctx 'postgres' "COMMENT ON DATABASE `"$source`" IS 'smartcattle-backup:$($ctx.RunId)'"|Out-Null
                    # The archive must restore application DDL too, not merely
                    # three synthetic tables. All inputs are repository SQL;
                    # this does not read or dump a development database.
                    $migrations=@(Get-ChildItem -LiteralPath $migrationRoot -Filter 'V*__*.sql' -File |
                        Sort-Object {
                            $version=($_.BaseName.Split('__')[0].Substring(1)).Replace('_','.')
                            if(!$version.Contains('.')){$version += '.0'}
                            [Version]$version
                        })
                    if($migrations.Count -lt 96){throw 'Application migration fixture incomplete'}
                    $script:nativeMigrationCount=$migrations.Count
                    $migrationSql=($migrations | ForEach-Object { "BEGIN;`n"+[IO.File]::ReadAllText($_.FullName)+"`nCOMMIT;`n" }) -join "`n"
                    $localSql=Assert-OwnedBackupPath $ctx.RunDirectory (Join-Path $ctx.RunDirectory 'application-schema.sql')
                    $remoteSql="$($ctx.RemoteDirectory)/application-schema.sql"
                    [IO.File]::WriteAllText($localSql,$migrationSql,[Text.UTF8Encoding]::new($false));Protect-BackupPath $localSql
                    try {
                        Invoke-BackupDocker $ctx @('cp',$localSql,"$($ctx.ContainerId):$remoteSql")|Out-Null
                        Invoke-BackupDocker $ctx @('exec','--env',"PGPASSFILE=$($ctx.RemoteDirectory)/pgpass",$ctx.ContainerId,
                            'psql','--host=127.0.0.1',"--username=$($ctx.User)","--dbname=$source",'-X','--set=ON_ERROR_STOP=1',"--file=$remoteSql")|Out-Null
                    } finally {
                        # Exact fixture file only; remote staging cleanup checks
                        # that its owned directory is empty before removing it.
                        Invoke-BackupDocker $ctx @('exec',$ctx.ContainerId,'rm','-f',$remoteSql)|Out-Null
                    }
                    $sql=@'
CREATE TABLE fixture_farms(id uuid PRIMARY KEY, name text NOT NULL UNIQUE);
CREATE TABLE fixture_cattle(id uuid PRIMARY KEY, farm_id uuid NOT NULL REFERENCES fixture_farms(id), tag text NOT NULL UNIQUE, photo bytea NOT NULL);
CREATE TABLE fixture_events(id integer PRIMARY KEY, cattle_id uuid NOT NULL REFERENCES fixture_cattle(id), payload jsonb NOT NULL);
INSERT INTO fixture_farms VALUES ('11111111-1111-4111-8111-111111111111','Synthetic Farm A'),('22222222-2222-4222-8222-222222222222','Synthetic Farm B');
INSERT INTO fixture_cattle VALUES ('33333333-3333-4333-8333-333333333333','11111111-1111-4111-8111-111111111111','synthetic-1',decode('00ff10','hex')),('44444444-4444-4444-8444-444444444444','22222222-2222-4222-8222-222222222222','synthetic-2',decode('cafebabe','hex'));
INSERT INTO fixture_events VALUES(1,'33333333-3333-4333-8333-333333333333','{"fixture":true,"unicode":"Bò thử nghiệm"}'),(2,'44444444-4444-4444-8444-444444444444','{"fixture":true,"number":42}');
INSERT INTO users(id,username,email,password) VALUES('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa','restore_fixture','restore@example.test','fixture-not-login');
INSERT INTO farms(id,name) VALUES('bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','Application restore fixture');
INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES('cccccccc-cccc-4ccc-8ccc-cccccccccccc','bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','RESTORE-COW','Brahman','MALE','2024-01-01');
INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) VALUES(
  'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee','bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  'Synthetic restore fixture','2024-01-01',0,200,'HEALTHY','aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa');
INSERT INTO email_outbox(id,idempotency_key,recipient,template_id,locale,plain_variables) VALUES('dddddddd-dddd-4ddd-8ddd-dddddddddddd','restore:fixture','restore@example.test','SUPPORT_TICKET_RECEIPT','vi','{"ticketNumber":"fixture"}');
UPDATE email_outbox SET status='SENT',sent_at=now() WHERE idempotency_key='restore:fixture';
'@
                    # Cattle and its mandatory intake have a reciprocal deferred
                    # FK, so the fixture must respect the real creation transaction.
                    Invoke-OwnedSql $ctx $source ("BEGIN;`n"+$sql+"`nCOMMIT;")|Out-Null
                    $keygen=Resolve-BackupTool age-keygen
                    Invoke-BackupProcess $keygen @('--output',$identity) @{} 30|Out-Null
                    Protect-BackupPath $identity
                    return (Invoke-BackupProcess $keygen @('-y',$identity) @{} 30).Stdout.Trim()
                } $nativeContext $nativeSource $identity $migrationRoot
                $migrationCount=& $script:BackupModule {$script:nativeMigrationCount}
                $config.Container='smartcattle-phase2c-pg';$config.Database=$nativeSource;$config.BackupUser=$nativeContext.User;$config.AgeRecipient=$recipient;$config.TimeoutSeconds=120;$config.MaxArchiveBytes=16777216
                [IO.File]::WriteAllText($configPath,($config|ConvertTo-Json -Depth 6))
                if($liveR2ConfigPath){
                    $nativeReport['Canary']=Test-LiveR2FixtureCanary $config $nativeContext.RunDirectory $liveState
                }
                # Do NOT override local backup for this scenario. DPAPI + hardened dump/age are real.
                $nativeReport.Backup='FAILED'
                $result=Invoke-BackupAutomation -ConfigPath $configPath -Mode Backup
                $script:runId=$result.RunId;$nativeReport.Backup=$result.Status
                $nativeReport.Offsite=if($liveR2ConfigPath){$result.Offsite+' (LIVE R2)'}else{$result.Offsite+' (FAKE CLI ONLY)'}
                $manifest=Join-Path $config.OutputRoot "$script:runId/bundle/manifest.json"
                $downloadDirectory=$null
                try{
                    if($liveR2ConfigPath){
                        $downloadDirectory=New-VerificationDirectory $config
                        foreach($kind in @('database.dump.age','manifest.json')){
                            $key="$($config.Prefix)$owner/$script:runId/$kind"
                            $head=Get-OffsiteHead $config $key
                            $liveState.Objects.Add(@{Key=$key;ETag=$head.ETag;RunId=$script:runId;Kind=$kind;Deleted=$false})
                            Receive-VerifiedObject $config $script:runId $kind $downloadDirectory $head|Out-Null
                        }
                        $manifest=Join-Path $downloadDirectory 'manifest.json'
                    }
                    & $script:BackupModule {param($ctx,$target,$manifest,$identity) Invoke-PostgresRestore $ctx $target $manifest $identity|Out-Null} $nativeContext $nativeTarget $manifest $identity
                }finally{if($downloadDirectory){Remove-VerificationDirectory $config $downloadDirectory}}
                $nativeReport.Restore='PASS'
                & $script:BackupModule {
                    param($ctx,$target)
                    $counts=Invoke-OwnedSql $ctx $target 'SELECT (SELECT count(*) FROM fixture_farms)||'',''||(SELECT count(*) FROM fixture_cattle)||'',''||(SELECT count(*) FROM fixture_events)'
                    if($counts -cne '2,2,2'){throw 'Native restored row counts mismatch'}
                    $binary=Invoke-OwnedSql $ctx $target "SELECT encode(photo,'hex') FROM fixture_cattle WHERE tag='synthetic-1'"
                    if($binary -cne '00ff10'){throw 'Native restored bytea mismatch'}
                    $unicode=Invoke-OwnedSql $ctx $target 'SELECT payload->>''unicode'' FROM fixture_events WHERE id=1'
                    if($unicode -cne 'Bò thử nghiệm'){throw 'Native restored JSON/unicode mismatch'}
                    $sql=@'
DO $fixture$
BEGIN
  BEGIN INSERT INTO fixture_farms VALUES ('99999999-9999-4999-8999-999999999999','Synthetic Farm A'); RAISE EXCEPTION 'unique check missing'; EXCEPTION WHEN unique_violation THEN NULL; END;
  BEGIN INSERT INTO fixture_cattle VALUES ('99999999-9999-4999-8999-999999999999','99999999-9999-4999-8999-999999999999','synthetic-3',decode('00','hex')); RAISE EXCEPTION 'foreign key check missing'; EXCEPTION WHEN foreign_key_violation THEN NULL; END;
END
$fixture$;
DO $application$
BEGIN
  IF NOT EXISTS(SELECT 1 FROM cattle WHERE code='RESTORE-COW') THEN RAISE EXCEPTION 'Application cattle missing'; END IF;
  IF NOT EXISTS(SELECT 1 FROM email_outbox WHERE idempotency_key='restore:fixture' AND
      payload_fingerprint=email_payload_fingerprint(recipient,template_id,locale,plain_variables,expires_at)) THEN
      RAISE EXCEPTION 'Application fingerprint trigger/function missing'; END IF;
  IF NOT EXISTS(SELECT 1 FROM operational_job_progress WHERE job='EMAIL' AND last_success_at IS NOT NULL) THEN
      RAISE EXCEPTION 'Application progress missing'; END IF;
  BEGIN
    INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date) VALUES('eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee',
      '99999999-9999-4999-8999-999999999999','BAD-FK','Brahman','MALE','2024-01-01');
    RAISE EXCEPTION 'Application foreign key missing';
  EXCEPTION WHEN foreign_key_violation THEN NULL; END;
END
$application$;
'@
                    Invoke-OwnedSql $ctx $target $sql|Out-Null
                } $nativeContext $nativeTarget
                $nativeReport.DataAndConstraints='PASS: counts 2/2/2, bytea, Unicode JSON, unique and FK'
                $nativeReport.ApplicationSchema="PASS: $migrationCount repository SQL migrations, cattle, email fingerprint/function, progress trigger, tenant FK"
                $nativeReport.Status='PASS';$ok=$true
            }
            elseif ($scenario -eq 'task-exists') {
                function script:Get-TimeZone {return [pscustomobject]@{Id='SE Asia Standard Time'}}
                function script:Get-ScheduledTask {param($TaskName);return [pscustomobject]@{TaskName=$TaskName}}
                function script:Register-ScheduledTask {$script:taskWrites++;throw 'Unexpected registration'}
                $credential=[Management.Automation.PSCredential]::new('fixture-account',('CANARY_SECRET'|ConvertTo-SecureString -AsPlainText -Force))
                $result=Install-BackupAutomationSchedule -ConfigPath $configPath -Register -Credential $credential;$ok=$true
            }
            elseif ($scenario -eq 'child-env') {
                $before=$env:AWS_ACCESS_KEY_ID; $beforePg=$env:PGPASSWORD
                try {
                    $env:AWS_ACCESS_KEY_ID='CANARY_SECRET'; $env:PGPASSWORD='CANARY_SECRET'
                    $command='@{AWS_ACCESS_KEY_ID=$env:AWS_ACCESS_KEY_ID;PGPASSWORD=$env:PGPASSWORD;AWS_EC2_METADATA_DISABLED=$env:AWS_EC2_METADATA_DISABLED;AWS_CONFIG_FILE=$env:AWS_CONFIG_FILE}|ConvertTo-Json -Compress'
                    $child=(Invoke-OffsiteCli $config @('-NoProfile','-Command',$command)).Stdout | ConvertFrom-Json
                    $environmentRestored=$env:AWS_ACCESS_KEY_ID -eq 'CANARY_SECRET';$ok=$true
                } finally { $env:AWS_ACCESS_KEY_ID=$before;$env:PGPASSWORD=$beforePg }
            } else {
                if ($scenario -eq 'unowned-resume') { FixtureBundle $script:runId | Out-Null; $mode='Resume' }
                if ($scenario -eq 'verified-removed') {
                    Invoke-BackupAutomation -ConfigPath $configPath -Mode Backup|Out-Null
                    $script:store.Clear();$script:calls.Clear();$mode='Resume'
                }
                $result=Invoke-BackupAutomation -ConfigPath $configPath -Mode $mode -RunId $script:runId -DryRun:$dry
                if($scenario -eq 'local-retention'){ $result=Invoke-BackupAutomation -ConfigPath $configPath -Mode LocalRetention } # Idempotent metadata-only rerun.
                $ok=$true
            }
        } catch {
            $errorMessage=$_.Exception.Message
            if($scenario -eq 'native-fixture'){$nativeReport['FailureMessage']=$errorMessage;$nativeReport['FailureLine']=$_.InvocationInfo.ScriptLineNumber;$nativeReport['FailureStack']=$_.ScriptStackTrace}
            if($scenario -eq 'resume') {
                $firstFailed=$true; $script:scenario='backup'
                try {$result=Invoke-BackupAutomation -ConfigPath $configPath -Mode Resume -RunId $script:runId;$ok=$true} catch {$errorMessage=$_.Exception.Message}
            }
        } finally {
            if($lock){$lock.Dispose()}
            if($localArchiveLock){$localArchiveLock.Dispose()}
            if($nativeReport){
                $remaining=[Collections.Generic.List[string]]::new()
                if($liveR2ConfigPath){
                    try{
                        # Register possible lost-ACK uploads before cleanup. The
                        # completed local ledger pins the exact run; no listing,
                        # wildcard/prefix sweeping or unrelated object deletion.
                        foreach($run in @(Get-ChildItem -LiteralPath $config.OutputRoot -Directory)){
                            if($run.Name -cnotmatch '^[a-f0-9]{32}$'){continue}
                            $ledgerPath=Join-Path $run.FullName 'automation-ledger.json'
                            if(!(Test-Path -LiteralPath $ledgerPath)){continue}
                            $saved=Read-AutomationJson $ledgerPath
                            if($saved.Owner -cne $owner -or $saved.RunId -cne $run.Name){throw 'Live fixture ledger ownership mismatch'}
                            foreach($kind in @('manifest.json','database.dump.age')){
                                $key="$($config.Prefix)$owner/$($run.Name)/$kind"
                                if(!@($liveState.Objects|Where-Object{$_.Key -ceq $key}).Count){
                                    $head=Get-OffsiteHead $config $key
                                    if($head){Assert-OffsiteIdentity $config $head $run.Name $kind; $liveState.Objects.Add(@{Key=$key;ETag=$head.ETag;RunId=$run.Name;Kind=$kind;Deleted=$false})}
                                }
                            }
                        }
                        Remove-LiveR2FixtureObjects $config $liveState
                        $nativeReport['RemoteCleanup']='PASS'
                    }catch{$remaining.Add('owned-live-r2-fixture-objects');$nativeReport['RemoteCleanup']='PENDING'}
                    $nativeReport['RemoteObjects']=@($liveState.Objects.ToArray())
                }
                if($nativeContext){
                    foreach($db in @($nativeTarget,$nativeSource)){
                        try{& $script:BackupModule {param($ctx,$db,$ledger) Remove-OwnedDrillDatabase $ctx $db $ledger|Out-Null} $nativeContext $db $nativeLedger}catch{$remaining.Add('owned-native-database')}
                    }
                    try{
                        $cleanup=Remove-OwnedBackupArtifacts $nativeContext
                        foreach($target in $cleanup.RemainingTargets){$remaining.Add($target)}
                    }catch{$remaining.Add('uncertain-native-control-staging')}
                }else{$remaining.Add('uncertain-native-control-context')}
                # Mode Backup creates a separate context under output. Assignment
                # loses its result when completion throws; control-context cleanup
                # alone cannot establish that nested staging is safe to remove.
                $nestedRuns=[Collections.Generic.List[object]]::new()
                try{
                    $runs=@(Get-ChildItem -LiteralPath $config.OutputRoot -Force -Directory)
                    foreach($run in $runs){
                        $entry=[ordered]@{RunId=$run.Name;RunDirectory=$run.FullName;CleanupStatus='PENDING';RemainingTargets=@()}
                        try{
                            if($run.Name -cnotmatch '^[a-f0-9]{32}$'){throw 'Unrecognized nested run'}
                            $runPath=Assert-OwnedBackupPath $config.OutputRoot $run.FullName
                            $operation=Assert-OwnedBackupPath $runPath (Join-Path $runPath 'operation-result.json')
                            if(Test-Path -LiteralPath $operation){
                                $saved=Read-AutomationJson $operation
                                if($saved.RunId -cne $run.Name -or $saved.CleanupStatus -cnotin @('PASS','PENDING') -or
                                    !($saved.RemainingTargets -is [array]) -or @($saved.RemainingTargets).Count -gt 32){throw 'Uncertain completion evidence'}
                                foreach($target in $saved.RemainingTargets){
                                    if($target -isnot [string] -or $target -cne "/tmp/smartcattle-backup-$($run.Name)"){throw 'Unrecognized remaining target'}
                                }
                                $entry.CleanupStatus=$saved.CleanupStatus
                                $entry.RemainingTargets=@($saved.RemainingTargets)
                                $entry['OperationResultPath']=$operation
                                if($saved.BackupStatus -ceq 'PASS'){$entry['BackupStatus']='PASS';$nativeReport.Backup='PASS'}
                            }else{
                                # A publish failure can still have a known completed
                                # local backup. Only its owned PASS ledger proves that.
                                $ledger=Assert-OwnedBackupPath $runPath (Join-Path $runPath 'automation-ledger.json')
                                $saved=Read-AutomationJson $ledger
                                if($saved.Version -ne 1 -or $saved.Owner -cne $owner -or $saved.RunId -cne $run.Name -or
                                    $saved.CleanupStatus -cne 'PASS' -or $saved.Status -cnotin @('PENDING','VERIFIED')){throw 'Uncertain local ledger'}
                                $entry.CleanupStatus='PASS'
                                $nativeReport.Backup='PASS'
                            }
                            # Never recursively discard files outside the known
                            # completed bundle, even if local cleanup claimed PASS.
                            foreach($item in @(Get-ChildItem -LiteralPath $runPath -Force)){
                                [void](Assert-OwnedBackupPath $runPath $item.FullName)
                                if($item.Name -cnotin @('bundle','operation-result.json','automation-ledger.json')){throw 'Unknown nested staging'}
                                if($item.Name -ceq 'bundle'){
                                    foreach($file in @(Get-ChildItem -LiteralPath $item.FullName -Force)){
                                        [void](Assert-OwnedBackupPath $item.FullName $file.FullName)
                                        if($file.PSIsContainer -or $file.Name -cnotin @('database.dump.age','manifest.json')){throw 'Unknown nested bundle staging'}
                                    }
                                }
                            }
                        }catch{
                            $entry.CleanupStatus='PENDING'
                            $remaining.Add("uncertain-nested-backup-run:$($run.Name)")
                        }
                        foreach($target in $entry.RemainingTargets){$remaining.Add($target)}
                        if($entry.CleanupStatus -cne 'PASS' -and !@($entry.RemainingTargets).Count -and
                            !$remaining.Contains("uncertain-nested-backup-run:$($run.Name)")){$remaining.Add("uncertain-nested-backup-run:$($run.Name)")}
                        $nestedRuns.Add($entry)
                    }
                }catch{$remaining.Add('uncertain-nested-backup-evidence')}
                $nativeReport['NestedRuns']=@($nestedRuns.ToArray())
                $nativeReport.Cleanup=if($remaining.Count){'PENDING'}else{'PASS'}
                $nativeReport.RemainingTargets=@($remaining.ToArray())
                $nativeReport.RunId=if($nativeContext){$nativeContext.RunId}else{(Split-Path $root -Leaf).Substring('sc-offsite-test-'.Length)}
                if($remaining.Count){$nativeReport.Status='FAILED';$preserveNative=$true;$global:PreservedNativeFixture=$root;$ok=$false;$nativeReport['RecoveryRoot']=$root}
                $reportRoot=Join-Path ([IO.Path]::GetFullPath((Join-Path $script:BackupModule.ModuleBase '../..'))) 'tmp/backup-automation-drills'
                if($nativeReportDirectory){$reportRoot=[IO.Path]::GetFullPath($nativeReportDirectory)}
                [void][IO.Directory]::CreateDirectory($reportRoot)
                $reportPath=Join-Path $reportRoot "$($nativeReport.RunId).json"
                $nativeReport['ReportPath']=$reportPath
                $stream=[IO.File]::Open($reportPath,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
                try{$bytes=[Text.Encoding]::UTF8.GetBytes(($nativeReport|ConvertTo-Json -Depth 5));$stream.Write($bytes)}finally{$stream.Dispose()}
                if(!$remaining.Count){$global:PreservedNativeFixture=$null}
            }
        }
        if($scenario.StartsWith('local-retention')){
            $localRetention=@{oldExists=(Test-Path $oldArchive);newExists=(Test-Path $newArchive);manifestUnchanged=((Get-FileHash $oldManifest).Hash -ceq $manifestBefore);ledgerUnchanged=((Get-FileHash $oldLedger).Hash -ceq $ledgerBefore);unknownPreserved=(Test-Path (Join-Path $oldRoot 'bundle/unknown.txt'));outsidePreserved=(Test-Path (Join-Path $root 'outside/database.dump.age'));weeklyPreserved=(Test-Path (Join-Path $config.OutputRoot "$('d'*32)/bundle/database.dump.age"));youngPreserved=(Test-Path (Join-Path $config.OutputRoot "$('e'*32)/bundle/database.dump.age"));protectedPreserved=(Test-Path (Join-Path $config.OutputRoot "$('f'*32)/bundle/database.dump.age"))}
        }
        $ledgerPath=Join-Path $root "output/$script:runId/automation-ledger.json"
        $ledgerStatus=if(Test-Path $ledgerPath){(Get-Content $ledgerPath -Raw|ConvertFrom-Json).Status}else{'ABSENT'}
        $latestKey="db-backups/$owner/$script:runId/database.dump.age"; $oldKey="db-backups/$owner/$script:oldId/database.dump.age"
        if($preserveNative){$global:PreservedNativeFixture=$root}
        if($scenario.StartsWith('live-canary')){$liveCanary=@{ConditionalDeleteVerified=$liveState.ConditionalDeleteVerified;ObjectsRemaining=$script:store.Count}}
        @{ok=$ok;error=$errorMessage;result=$result;calls=@($script:calls.ToArray());backupCalls=$script:backupCalls;firstFailed=$firstFailed;runId=$script:runId;ledgerStatus=$ledgerStatus;foreignPreserved=($scenario -eq 'collision' -and $script:store[$latestKey].Metadata.owner -eq ('e'*32));newestPreserved=$script:store.ContainsKey($latestKey);uncertainPreserved=$script:store.ContainsKey($oldKey);localPreserved=(Test-Path (Join-Path $root "output/$script:oldId/bundle/database.dump.age"));taskWrites=$script:taskWrites;child=$child;environmentRestored=$environmentRestored;emptyConfig=$script:EmptyAwsConfig;nativeFixture=$nativeReport;localRetention=$localRetention;liveCanary=$liveCanary;fixtureRootProtected=$fixtureRootProtected} | ConvertTo-Json -Depth 12 -Compress
    } $Scenario $root $migrationRoot $NativeReportDirectory $LiveR2ConfigPath
} finally {
    $resolved=[IO.Path]::GetFullPath($root)
    if (!$resolved.StartsWith([IO.Path]::GetFullPath([IO.Path]::GetTempPath()),[StringComparison]::OrdinalIgnoreCase) -or (Split-Path $root -Leaf) -cnotmatch '^sc-offsite-test-[a-f0-9]{32}$') { throw 'Refusing out-of-scope test cleanup' }
    if(!$global:PreservedNativeFixture){
        # Remove only the fixture link itself before owned temp cleanup; never recurse its target.
        $fixtureLink=Join-Path $resolved "output/$('c'*32)/bundle/escape"
        if(Test-Path -LiteralPath $fixtureLink){[IO.Directory]::Delete($fixtureLink,$false)}
        $fixtureBundle=Join-Path $resolved "output/$('c'*32)/bundle"
        if((Test-Path -LiteralPath $fixtureBundle) -and ((Get-Item -LiteralPath $fixtureBundle -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)){[IO.Directory]::Delete($fixtureBundle,$false)}
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
    else{[Console]::Error.WriteLine('Native fixture cleanup PENDING; protected temp retained for operator inspection')}
}
