param([switch]$Run,[switch]$HealthScript)
$ErrorActionPreference='Stop'
if(-not $Run){throw 'Explicit -Run is required. This script never starts containers.'}
$repo=(Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$example=Join-Path $repo '.env.example'
$values=@{}
foreach($line in Get-Content -LiteralPath $example){
    if($line -match '^([A-Z][A-Z0-9_]*)=(.*)$'){$values[$Matches[1]]=$Matches[2]}
}
$expectedScannerImage=$values['CLAMAV_IMAGE']
if($expectedScannerImage -cnotmatch '^clamav/clamav:(\d+\.\d+\.\d+)_base-debian@sha256:[0-9a-f]{64}$'){
    throw 'Expected a digest-pinned official ClamAV image in .env.example'
}
$scannerVersion=$Matches[1]
$overrides=@{
    POSTGRES_DB='attachment_config_fixture';POSTGRES_USER='fixture';POSTGRES_PASSWORD='fixture-not-a-real-password';
    POSTGRES_RUNTIME_PASSWORD='fixture-runtime';POSTGRES_MIGRATION_PASSWORD='fixture-migration';
    POSTGRES_BACKUP_PASSWORD='fixture-backup';GATEWAY_IMAGE_TAG='fixture';GATEWAY_TLS_CERT_DIR='./fixture-tls';
    REDIS_PASSWORD='fixture-not-a-real-password';JWT_SECRET='fixture-not-a-real-signing-key';
    AI_SERVICE_TOKEN='fixture-not-a-real-service-token';R2_ACCESS_KEY_ID='fixture';R2_SECRET_ACCESS_KEY='fixture';
    R2_ENDPOINT_URL='https://fixture.invalid';R2_BUCKET_NAME='diagnosis-fixture';
    RATE_LIMIT_TRUSTED_PROXY_CIDRS='172.16.0.0/12';CORS_ALLOWED_ORIGINS='https://fixture.invalid';
    WEBAUTHN_RP_ID='fixture.invalid';WEBAUTHN_RP_ORIGIN='https://fixture.invalid';APP_PUBLIC_WEB_ORIGIN='https://fixture.invalid';
    PASSWORD_RESET_URL='https://fixture.invalid/reset';MAIL_HOST='smtp.fixture.invalid';MAIL_USERNAME='fixture';
    MAIL_PASSWORD='fixture-not-a-real-password';MAIL_FROM='fixture@fixture.invalid';SUPPORT_EMAIL_TO='support@fixture.invalid';
    EMAIL_OUTBOX_ENCRYPTION_KEY='Zml4dHVyZS1vbmx5LWRvLW5vdC11c2UtaW4tcHJvZCE=';
    APP_AI_ENABLED='false';GEMINI_ENABLED='false';PAYOS_ENABLED='false';EMAIL_OUTBOX_DELIVERY_ENABLED='false';
    ATTACHMENTS_ENABLED='false';ATTACHMENTS_WORKER_ENABLED='false';ATTACHMENTS_STORAGE_MAX_BYTES='0';
    ATTACHMENTS_FARM_STORAGE_MAX_BYTES='0';ATTACHMENTS_PRIVATE_BUCKET='';ATTACHMENTS_SCANNER_HOST='clamav';
    ATTACHMENTS_SCANNER_PORT='3310';ATTACHMENTS_VALIDATOR_CLASSPATH='/app/attachment-validator.jar';
    ATTACHMENTS_SPOOL_DIR='/tmp';ATTACHMENTS_DOWNLOAD_DEADLINE='PT120S';
    # Exercise each Compose file's default instead of overriding it with the expected image.
    CLAMAV_IMAGE='';
    COMPOSE_PROFILES=''
}
foreach($name in $overrides.Keys){$values[$name]=$overrides[$name]}
$saved=@{};$checks=0
function Verify([bool]$Condition,[string]$Label){if(-not $Condition){throw "Attachment config check failed: $Label"};$script:checks++}
try {
    foreach($name in $values.Keys){$saved[$name]=[Environment]::GetEnvironmentVariable($name,'Process');[Environment]::SetEnvironmentVariable($name,$values[$name],'Process')}
    foreach($stage in @('dev','prod')){
        $file=Join-Path $repo "infrastructure/docker/docker-compose.$stage.yml"
        $raw=& docker compose --env-file $example -f $file --profile attachments config --format json 2>&1
        if($LASTEXITCODE -ne 0){
            # Show only missing variable names, never expanded values or provider configuration.
            $missing=[regex]::Matches(($raw -join "`n"),'required variable ([A-Z][A-Z0-9_]*) is missing')
            $names=($missing|ForEach-Object {$_.Groups[1].Value}|Sort-Object -Unique)-join ','
            $kinds=[regex]::Matches(($raw -join "`n"),'(?i)(undefined volume|undefined network|invalid interpolation|invalid compose project|inconsistent|conflict|validating|memory|pids_limit|environment|no such file)')
            $categories=($kinds|ForEach-Object {$_.Value}|Sort-Object -Unique)-join ','
            throw "Compose parser rejected $stage fixture; missing keys: $names; categories: $categories (expanded config was not printed)."
        }
        $config=($raw -join "`n")|ConvertFrom-Json
        $core=$config.services.'core-service';$scanner=$config.services.clamav
        Verify ($core.environment.ATTACHMENTS_ENABLED -eq 'false') "$stage defaults disabled"
        Verify ($core.environment.ATTACHMENTS_WORKER_ENABLED -eq 'false') "$stage worker defaults disabled"
        Verify ($core.environment.ATTACHMENTS_PRIVATE_BUCKET -eq '') "$stage no diagnosis-bucket fallback"
        Verify ($core.environment.ATTACHMENTS_VALIDATOR_CLASSPATH -eq '/app/attachment-validator.jar') "$stage bundled parser"
        Verify ($core.environment.ATTACHMENTS_SCANNER_HOST -eq 'clamav') "$stage internal scanner host"
        Verify ($core.environment.ATTACHMENTS_DOWNLOAD_DEADLINE -eq 'PT120S') "$stage download deadline"
        Verify ($core.mem_limit -ge 3221225472) "$stage native and tmpfs headroom beyond heap/direct/parser ceilings"
        Verify ($core.pids_limit -ge 256) "$stage parser process budget"
        Verify ($scanner.image -ceq $expectedScannerImage) "$stage immutable official scanner image"
        Verify ($null -eq $scanner.ports -or @($scanner.ports).Count -eq 0) "$stage no scanner published port"
        Verify ($scanner.profiles -contains 'attachments') "$stage scanner opt-in profile"
        Verify ($config.networks.attachment_private.internal -eq $true) "$stage private scan network"
        Verify ($core.networks.PSObject.Properties.Name -contains 'attachment_private') "$stage core reaches scanner"
        Verify ($scanner.networks.PSObject.Properties.Name -notcontains 'default') "$stage scanner isolated from other services"
        Verify ($scanner.networks.PSObject.Properties.Name -contains 'attachment_updates') "$stage freshclam update egress"
        Verify ($scanner.mem_limit -ge 4294967296) "$stage engine/reload memory headroom"
        Verify ($scanner.environment.TZ -eq 'UTC') "$stage loaded signature clock"
        $active=& docker compose --env-file $example -f $file config --services 2>$null
        if($LASTEXITCODE -ne 0){throw "Cannot inspect default $stage profiles."}
        Verify ($active -notcontains 'clamav') "$stage default service set excludes scanner"
        [Environment]::SetEnvironmentVariable('ATTACHMENTS_ENABLED','true','Process')
        [Environment]::SetEnvironmentVariable('ATTACHMENTS_STORAGE_MAX_BYTES','4294967296','Process')
        [Environment]::SetEnvironmentVariable('ATTACHMENTS_FARM_STORAGE_MAX_BYTES','1073741824','Process')
        [Environment]::SetEnvironmentVariable('ATTACHMENTS_PRIVATE_BUCKET','fixture-private','Process')
        [Environment]::SetEnvironmentVariable('ATTACHMENTS_VALIDATOR_CLASSPATH','/fixture/parser.jar','Process')
        $raw=& docker compose --env-file $example -f $file --profile attachments config --format json 2>$null
        if($LASTEXITCODE -ne 0){throw "Compose parser rejected $stage enabled fixture."}
        $enabled=(($raw -join "`n")|ConvertFrom-Json).services.'core-service'.environment
        Verify ($enabled.ATTACHMENTS_ENABLED -eq 'true' -and $enabled.ATTACHMENTS_PRIVATE_BUCKET -eq 'fixture-private') "$stage explicit activation is mapped"
        Verify ($enabled.ATTACHMENTS_STORAGE_MAX_BYTES -eq '4294967296' -and $enabled.ATTACHMENTS_FARM_STORAGE_MAX_BYTES -eq '1073741824') "$stage explicit budgets are mapped"
        Verify ($enabled.ATTACHMENTS_VALIDATOR_CLASSPATH -eq '/fixture/parser.jar' -and $enabled.APP_ATTACHMENTS_VALIDATOR_CLASSPATH -eq '/fixture/parser.jar') "$stage custom parser path overrides image default"
        foreach($name in @('ATTACHMENTS_ENABLED','ATTACHMENTS_STORAGE_MAX_BYTES','ATTACHMENTS_FARM_STORAGE_MAX_BYTES','ATTACHMENTS_PRIVATE_BUCKET','ATTACHMENTS_VALIDATOR_CLASSPATH')){
            [Environment]::SetEnvironmentVariable($name,$values[$name],'Process')
        }
    }
    if($HealthScript){
        $path=Join-Path $repo 'infrastructure/clamav/healthcheck.sh'
        Verify (Test-Path -LiteralPath $path) 'scanner health script exists'
        $health=(Get-Content -LiteralPath $path -Raw)-replace "`r`n","`n"
        $now=[DateTime]::UtcNow
        $culture=[Globalization.CultureInfo]::InvariantCulture
        $cases=@(
            @{Age=0;Ping=0;Good=$true},@{Age=86300;Ping=0;Good=$true},
            @{Age=90000;Ping=0;Good=$true},@{Age=172800;Ping=0;Good=$true},
            @{Age=172801;Ping=0;Good=$false},@{Age=-3600;Ping=0;Good=$false},
            @{Age=0;Ping=1;Good=$false},@{Age=0;Ping=0;Good=$false;Malformed=$true}
        )
        foreach($case in $cases){
            $version=if($case.Malformed){'ClamAV invalid'}else{"ClamAV $scannerVersion/99999/"+$now.AddSeconds(-$case.Age).ToString('ddd MMM d HH:mm:ss yyyy',$culture)}
            # Run the actual script with only clamdscan/timeout substituted; no files or new container.
            $stub="clamdscan() { case `"`$*`" in *--version*) printf '%s\n' '$version';; *) return $($case.Ping);; esac; }`n"
            $stub+='timeout() { shift; "$@"; }'+"`n"
            # Freeze only the fixture clock so the exact48h boundary cannot race wall time.
            $nowSeconds=([DateTimeOffset]$now).ToUnixTimeSeconds()
            $stub+="date() { if [ `"`$*`" = '-u +%s' ]; then printf '%s\n' '$nowSeconds'; else command date `"`$@`"; fi; }`n"
            # PowerShell adds CRLF at the pipe boundary; normalize only fixture transport.
            ($stub+$health)|& docker exec -i smartcattle-gateway sh -c 'tr -d "\r" | sh -s' 1>$null
            Verify (($LASTEXITCODE -eq 0) -eq $case.Good) "health age=$($case.Age) ping=$($case.Ping) malformed=$($case.Malformed) exit=$LASTEXITCODE"
        }
    }
    Write-Output "Attachment deployment verification PASS: $checks checks; no .env read, providers, container creation or reload."
} finally {
    foreach($name in $saved.Keys){[Environment]::SetEnvironmentVariable($name,$saved[$name],'Process')}
}
