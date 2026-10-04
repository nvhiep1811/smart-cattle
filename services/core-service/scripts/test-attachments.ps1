param(
    [switch]$Run,
    [string]$Tests = 'AttachmentIntentIntegrationTest,AttachmentMigrationIntegrationTest',
    [switch]$LiveProviders,
    [switch]$PrivateBucketConfirmed,
    [switch]$Gateway
)
$ErrorActionPreference = 'Stop'
if (-not $Run) { throw 'Explicit -Run is required for dedicated attachment fixtures.' }
if ($Gateway -and $LiveProviders) { throw 'Gateway and real provider fixtures run separately to bound resource use.' }
if ($Gateway -and -not $PSBoundParameters.ContainsKey('Tests')) { $Tests = 'AttachmentGatewayIntegrationTest' }
if ($Gateway -and $Tests -ne 'AttachmentGatewayIntegrationTest') { throw 'Gateway mode permits only its named isolated fixture.' }
if ($LiveProviders -and -not $PrivateBucketConfirmed) {
    throw 'Live providers require explicit confirmation that r2.dev and public custom domains are disabled.'
}
if ($LiveProviders -and -not $PSBoundParameters.ContainsKey('Tests')) { $Tests = 'AttachmentProviderIntegrationTest' }
if ($LiveProviders -and $Tests -notin @('AttachmentProviderIntegrationTest', 'AttachmentLiveScannerTest',
        'AttachmentProviderIntegrationTest,AttachmentLiveScannerTest')) {
    throw 'Live mode permits only named attachment provider/scanner fixtures, never a wildcard or another provider suite.'
}
if ($Tests -notmatch '^[A-Za-z0-9_.*,#!]+$') { throw 'Invalid Surefire test selector.' }
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
foreach ($name in @('SPRING_APPLICATION_JSON', 'SPRING_DATA_REDIS_URL')) {
    if ([Environment]::GetEnvironmentVariable($name, 'Process')) { throw "Inherited $name is not allowed." }
}
function Read-Fixture([string]$Name) {
    $raw = & docker inspect $Name 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Existing fixture unavailable: $Name" }
    $container = ($raw | ConvertFrom-Json)[0]
    if (-not $container.State.Running) { throw "Fixture stopped: $Name" }
    return $container
}
function Read-Values($Container) {
    $result = @{}
    foreach ($entry in $Container.Config.Env) {
        $pair = $entry -split '=', 2
        $result[$pair[0]] = $pair[1]
    }
    return $result
}
$pg = Read-Fixture 'smartcattle-phase2c-pg'
$redis = Read-Fixture 'smartcattle-phase2c-redis'
$pgValues = Read-Values $pg
$redisValues = Read-Values $redis
if ($pg.NetworkSettings.Ports.'5432/tcp'.HostPort -notcontains '55432' -or
    $redis.NetworkSettings.Ports.'6379/tcp'.HostPort -notcontains '16379' -or
    $pgValues['POSTGRES_DB'] -ne 'smartcattle_test') { throw 'Wrong dedicated fixture.' }
if (-not $pgValues['POSTGRES_PASSWORD'] -or -not $pgValues['POSTGRES_USER']) { throw 'Missing test credentials.' }
$schema = 'attachment_a1_verify'
$values = @{
    SPRING_CONFIG_IMPORT = 'optional:file:./no-local-env-for-attachment-tests.properties'
    SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:55432/smartcattle_test'
    SPRING_DATASOURCE_USERNAME = $pgValues['POSTGRES_USER']
    SPRING_DATASOURCE_PASSWORD = $pgValues['POSTGRES_PASSWORD']
    POSTGRES_PASSWORD = $pgValues['POSTGRES_PASSWORD']
    SPRING_FLYWAY_DEFAULT_SCHEMA = $schema
    SPRING_JPA_PROPERTIES_HIBERNATE_DEFAULT_SCHEMA = $schema
    SPRING_DATASOURCE_HIKARI_SCHEMA = $schema
    SPRING_DATA_REDIS_HOST = 'localhost'
    SPRING_DATA_REDIS_PORT = '16379'
    SPRING_DATA_REDIS_DATABASE = '15'
    SPRING_DATA_REDIS_PASSWORD = $redisValues['REDIS_PASSWORD']
    APP_AI_ENABLED = 'false'
    GEMINI_ENABLED = 'false'
    PAYOS_ENABLED = 'false'
    EMAIL_OUTBOX_DELIVERY_ENABLED = 'false'
    EMAIL_OUTBOX_ENCRYPTION_KEY = 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='
    APP_PUBLIC_WEB_ORIGIN = 'https://smartcattle.test'
    APP_ATTACHMENTS_ENABLED = 'false'
    JWT_SECRET = 'phase1b-test-only-signing-key-not-for-deployment-2026'
    MAVEN_ARGS = ''
}
if ($LiveProviders) {
    $scanner = Read-Fixture 'smartcattle-attachments-a7-clamav-1'
    if ($scanner.State.Health.Status -ne 'healthy' -or $scanner.HostConfig.Memory -ne 4294967296 -or
        @($scanner.HostConfig.PortBindings.PSObject.Properties).Count -gt 0) { throw 'Private isolated scanner is not ready.' }
    # Whitelist only the storage settings this fixture needs; never load/print the whole .env.
    $liveValues = @{}
    $allowedKeys = @('R2_ENDPOINT_URL', 'R2_ACCESS_KEY_ID', 'R2_SECRET_ACCESS_KEY', 'ATTACHMENTS_PRIVATE_BUCKET')
    foreach ($line in [IO.File]::ReadLines((Join-Path $repoRoot '.env'))) {
        if ($line -notmatch '^\s*([A-Z0-9_]+)\s*=(.*)$' -or $Matches[1] -notin $allowedKeys) { continue }
        $key = $Matches[1]; $value = $Matches[2].Trim()
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or
                ($value.StartsWith("'") -and $value.EndsWith("'")))) { $value = $value.Substring(1, $value.Length-2) }
        $liveValues[$key] = $value
    }
    foreach ($key in $allowedKeys) { if ([string]::IsNullOrWhiteSpace($liveValues[$key])) { throw "Missing live fixture setting: $key" } }
    if ($liveValues['ATTACHMENTS_PRIVATE_BUCKET'] -ne 'smartcattle-attachments') { throw 'Unexpected attachment fixture bucket.' }
    foreach ($key in $allowedKeys) { $values[$key] = $liveValues[$key] }
    # R2Properties requires a complete tuple. Both adapters use only this explicitly approved fixture bucket.
    $values['R2_BUCKET_NAME'] = $liveValues['ATTACHMENTS_PRIVATE_BUCKET']
}
$saved = @{}
$evidence = Join-Path $repoRoot ('.superpowers/attachments/' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$started = [datetime]::UtcNow
$exitCode = 1
Push-Location (Join-Path $PSScriptRoot '..')
try {
    foreach ($name in $values.Keys) {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $values[$name], 'Process')
    }
    $output = & mvn -q '-Dstyle.color=never' 'org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate' `
        '-Dexpression=project.build.directory' '-DforceStdout' 2> (Join-Path $evidence 'directory.err.log')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot resolve Maven build directory.' }
    $directory = (($output -join "`n") -replace '\x1B\[[0-9;]*[A-Za-z]', '').Trim()
    if ($directory -match '[\r\n]' -or -not [IO.Path]::IsPathRooted($directory)) { throw 'Expected one absolute build directory.' }
    $directory = [IO.Path]::GetFullPath($directory)
    if (-not $directory.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Build directory must be inside this workspace.'
    }
    $testArguments = @('-q', "-Dtest=$Tests")
    if ($LiveProviders) { $testArguments += '-Dattachments.live=true' }
    if ($Gateway) { $testArguments += '-Dattachments.gateway.live=true' }
    $testArguments += 'test'
    $previousErrorAction = $ErrorActionPreference
    try {
        # Windows PowerShell 5 treats redirected native stderr as an ErrorRecord.
        # Capture warnings too, but decide Maven success solely from exit code + fresh XML.
        $ErrorActionPreference = 'Continue'
        & mvn @testArguments 1> (Join-Path $evidence 'maven.log') 2> (Join-Path $evidence 'maven.err.log')
        $exitCode = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousErrorAction }
    $reports = @(Get-ChildItem -LiteralPath (Join-Path $directory 'surefire-reports') -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue |
        Where-Object LastWriteTimeUtc -ge $started)
    $count = 0; $failures = 0; $errors = 0; $skipped = 0
    foreach ($report in $reports) {
        [xml]$suite = Get-Content -LiteralPath $report.FullName -Raw
        $count += [int]$suite.testsuite.tests
        $failures += [int]$suite.testsuite.failures
        $errors += [int]$suite.testsuite.errors
        $skipped += [int]$suite.testsuite.skipped
        Copy-Item -LiteralPath $report.FullName -Destination $evidence
    }
    if ($exitCode -eq 0 -and ($count - $skipped -lt 1 -or $failures -gt 0 -or $errors -gt 0)) { $exitCode = 1 }
    # Skipped opt-in tests are reported, never represented as runtime verification.
    if ($exitCode -eq 0 -and $Tests -eq 'AttachmentIntentIntegrationTest,AttachmentMigrationIntegrationTest' -and $skipped -gt 0) { $exitCode = 1 }
    $expectedLiveTests = switch ($Tests) { 'AttachmentProviderIntegrationTest' {4}; 'AttachmentLiveScannerTest' {3};
        'AttachmentProviderIntegrationTest,AttachmentLiveScannerTest' {7}; default {0} }
    if ($exitCode -eq 0 -and $LiveProviders -and ($count -ne $expectedLiveTests -or $skipped -gt 0)) { $exitCode = 1 }
    if ($exitCode -eq 0 -and $Gateway -and ($count -ne 2 -or $skipped -gt 0)) { $exitCode = 1 }
    [pscustomobject]@{ ExitCode=$exitCode; Tests=$count; Failures=$failures; Errors=$errors; Skipped=$skipped;
        Schema=$schema; Selector=$Tests; FinishedUtc=[datetime]::UtcNow.ToString('o') } |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $evidence 'exit.json') -Encoding utf8
    Write-Output "Attachment tests exit=$exitCode tests=$count failures=$failures errors=$errors skipped=$skipped; evidence: $evidence"
} finally {
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    Pop-Location
}
exit $exitCode
