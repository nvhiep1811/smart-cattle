# Test-only helpers, dot-sourced inside the backup module by the explicitly
# approved native fixture. Never used by production backup/schedule/retention.
function Test-LiveR2FixtureCanary {
    param($Config,[string]$Directory,$State)
    $id=[Guid]::NewGuid().ToString('N')
    $key="$($Config.Prefix)$($Config.AutomationId)/$id/canary.age"
    $plain=Assert-OwnedBackupPath $Directory (Join-Path $Directory 'r2-canary.txt')
    $cipher=Assert-OwnedBackupPath $Directory (Join-Path $Directory 'r2-canary.age')
    $download=Assert-OwnedBackupPath $Directory (Join-Path $Directory 'r2-canary-download.age')
    $rejected=Assert-OwnedBackupPath $Directory (Join-Path $Directory 'r2-canary-rejected.age')
    $entry=@{Key=$key;RunId=$id;Kind='canary.age';ETag=$null;Deleted=$false}
    $State.Objects.Add($entry)
    try{
        [IO.File]::WriteAllText($plain,'SYNTHETIC BACKUP VERIFICATION ONLY')
        & $script:BackupModule {param($p) Protect-BackupPath $p} $plain
        & $script:BackupModule {
            param($source,$target,$recipient)
            Invoke-BackupProcess (Resolve-BackupTool age) @('--encrypt','--recipient',$recipient,'--output',$target,$source) @{} 30|Out-Null
            Protect-BackupPath $target
        } $plain $cipher $Config.AgeRecipient
        Assert-AgeCiphertext $cipher
        $hash=(Get-FileHash $cipher -Algorithm SHA256).Hash.ToLowerInvariant()
        $bytes=(Get-Item -LiteralPath $cipher).Length
        $metadata=@{owner=$Config.AutomationId;run=$id;kind='canary.age';sha256=$hash}|ConvertTo-Json -Compress
        if(Get-OffsiteHead $Config $key){throw 'Canary key collision; existing object preserved'}
        Invoke-OffsiteRequest $Config 'put-object' @('--key',$key,'--body',$cipher,'--if-none-match','*','--metadata',$metadata)|Out-Null
        $head=Get-OffsiteHead $Config $key
        Assert-OffsiteIdentity $Config $head $id 'canary.age' $hash $bytes
        $entry.ETag=$head.ETag
        $collision=Invoke-OffsiteRequest $Config 'put-object' @('--key',$key,'--body',$cipher,'--if-none-match','*','--metadata',$metadata) -AllowFailure
        if($collision.ExitCode -eq 0 -or $collision.Stderr -notmatch '412|PreconditionFailed'){throw 'Conditional PUT collision not rejected'}
        $badEtag='"'+('0'*32)+'"'
        $badRead=Invoke-OffsiteRequest $Config 'get-object' @('--key',$key,'--if-match',$badEtag,$rejected) -AllowFailure
        if($badRead.ExitCode -eq 0 -or $badRead.Stderr -notmatch '412|PreconditionFailed'){throw 'Conditional GET mismatch not rejected'}
        Invoke-OffsiteRequest $Config 'get-object' @('--key',$key,'--if-match',$entry.ETag,$download)|Out-Null
        if((Get-FileHash $download -Algorithm SHA256).Hash.ToLowerInvariant() -cne $hash -or
           (Get-Item -LiteralPath $download).Length -ne $bytes){throw 'Canary download mismatch'}
        $badDelete=Invoke-OffsiteRequest $Config 'delete-object' @('--key',$key,'--if-match',$badEtag) -AllowFailure
        if($badDelete.ExitCode -eq 0 -and !(Get-OffsiteHead $Config $key)){
            # Some S3-compatible providers ignore DELETE If-Match. This does
            # not block non-destructive backup/restore verification, but must
            # NEVER enable pruning or trigger an unconditional delete fallback.
            $entry.Deleted=$true
            return @{PutCollision='REJECTED_412';GetMismatch='REJECTED_412';DownloadSha256='PASS';DeleteMismatch='IGNORED_OBJECT_REMOVED';DeleteMatching='NOT_VERIFIED_RETENTION_DISABLED'}
        }
        if($badDelete.ExitCode -eq 0 -or $badDelete.Stderr -notmatch '412|PreconditionFailed'){throw 'Conditional DELETE mismatch not rejected; retention remains disabled'}
        $after=Get-OffsiteHead $Config $key
        Assert-OffsiteIdentity $Config $after $id 'canary.age' $hash $bytes
        if($after.ETag -cne $entry.ETag){throw 'Canary changed during negative DELETE'}
        # Read back after the rejected delete: HEAD alone does not prove bytes.
        [IO.File]::Delete($download)
        Invoke-OffsiteRequest $Config 'get-object' @('--key',$key,'--if-match',$entry.ETag,$download)|Out-Null
        if((Get-FileHash $download -Algorithm SHA256).Hash.ToLowerInvariant() -cne $hash){throw 'Negative DELETE changed canary bytes'}
        $State.ConditionalDeleteVerified=$true
        Invoke-OffsiteRequest $Config 'delete-object' @('--key',$key,'--if-match',$entry.ETag)|Out-Null
        if(Get-OffsiteHead $Config $key){throw 'Correct conditional DELETE did not remove canary'}
        $entry.Deleted=$true
        return @{PutCollision='REJECTED_412';GetMismatch='REJECTED_412';DownloadSha256='PASS';DeleteMismatch='REJECTED_412_BYTES_PRESERVED';DeleteMatching='PASS_ABSENT'}
    }finally{
        foreach($path in @($plain,$cipher,$download,$rejected)){
            [void](Assert-OwnedBackupPath $Directory $path)
            if(Test-Path -LiteralPath $path){[IO.File]::Delete($path)}
        }
    }
}

function Remove-LiveR2FixtureObjects {
    param($Config,$State)
    foreach($entry in $State.Objects){
        if($entry.Deleted){continue}
        if(!$State.ConditionalDeleteVerified){throw 'Unverified conditional cleanup; retain fixture recovery evidence'}
        $expected="$($Config.Prefix)$($Config.AutomationId)/$($entry.RunId)/$($entry.Kind)"
        if($entry.Key -cne $expected -or $entry.RunId -cnotmatch '^[a-f0-9]{32}$' -or
           $entry.Kind -cnotin @('canary.age','database.dump.age','manifest.json')){throw 'Remote fixture cleanup ownership mismatch'}
        $head=Get-OffsiteHead $Config $entry.Key
        if(!$head){$entry.Deleted=$true;continue}
        Assert-OffsiteIdentity $Config $head $entry.RunId $entry.Kind
        if(!$entry.ETag -or $head.ETag -cne $entry.ETag){throw 'Remote fixture changed; preserve object'}
        Invoke-OffsiteRequest $Config 'delete-object' @('--key',$entry.Key,'--if-match',$entry.ETag)|Out-Null
        if(Get-OffsiteHead $Config $entry.Key){throw 'Remote fixture cleanup not confirmed'}
        $entry.Deleted=$true
    }
}
