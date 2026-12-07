param(
    [switch]$Live,
    [string]$PomPath = ''
)
$ErrorActionPreference = 'Stop'
if (-not $Live) { throw 'Explicit -Live is required: this test calls Gemini, AI Vision and fixture-owned R2 objects.' }
foreach ($name in @('SPRING_DATA_REDIS_URL', 'SPRING_APPLICATION_JSON')) {
    if (-not [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name, 'Process'))) {
        throw "Inherited routing overrides are not allowed for this dedicated test runner: $name"
    }
}
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
if (-not $PomPath) { $PomPath = Join-Path $PSScriptRoot '../pom.xml' }
$resolvedPom = (Resolve-Path -LiteralPath $PomPath).Path
if (-not $resolvedPom.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'The verification POM must be inside this workspace.'
}
function Read-RunningContainer([string]$Name) {
    $raw = & docker inspect $Name 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Required existing container unavailable: $Name" }
    $container = ($raw | ConvertFrom-Json)[0]
    if (-not $container.State.Running) { throw "Required existing container stopped: $Name" }
    return $container
}
function Read-Environment($Container) {
    $values = @{}
    foreach ($entry in $Container.Config.Env) {
        $pair = $entry -split '=', 2
        $values[$pair[0]] = $pair[1]
    }
    return $values
}
function Resolve-MavenReports([string]$Pom, [string]$Evidence) {
    # Let Maven resolve properties and parent inheritance before any live test dispatch.
    $output = & mvn -q -f $Pom '-Dstyle.color=never' 'org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate' `
        '-Dexpression=project.build.directory' '-DforceStdout' 2> (Join-Path $Evidence 'directory.err.log')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot resolve the effective Maven build directory; live tests were not started.' }
    $directory = (($output -join "`n") -replace '\x1B\[[0-9;]*[A-Za-z]', '').Trim()
    if ($directory -match '[\r\n]' -or -not [IO.Path]::IsPathRooted($directory)) {
        throw 'Maven did not return one absolute build directory; live tests were not started.'
    }
    $directory = [IO.Path]::GetFullPath($directory)
    if (-not $directory.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'The effective Maven build directory must stay inside this workspace.'
    }
    return Join-Path $directory 'surefire-reports'
}
$pg = Read-RunningContainer 'smartcattle-phase2c-pg'
$redis = Read-RunningContainer 'smartcattle-phase2c-redis'
$coreValues = Read-Environment (Read-RunningContainer 'smartcattle-core')
$aiValues = Read-Environment (Read-RunningContainer 'smartcattle-vision')
$pgValues = Read-Environment $pg
$redisValues = Read-Environment $redis
if ($pg.NetworkSettings.Ports.'5432/tcp'.HostPort -notcontains '55432' -or
        $redis.NetworkSettings.Ports.'6379/tcp'.HostPort -notcontains '16379' -or
        $pgValues['POSTGRES_DB'] -ne 'smartcattle_test') {
    throw 'Only the dedicated PostgreSQL 55432/smartcattle_test and Redis 16379 are allowed.'
}
$values = @{
    SPRING_CONFIG_IMPORT = 'optional:file:./no-local-env-for-provider-tests.properties'
    SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:55432/smartcattle_test'
    SPRING_DATASOURCE_USERNAME = $pgValues['POSTGRES_USER']
    SPRING_DATASOURCE_PASSWORD = $pgValues['POSTGRES_PASSWORD']
    POSTGRES_PASSWORD = $pgValues['POSTGRES_PASSWORD']
    SPRING_DATA_REDIS_HOST = 'localhost'
    SPRING_DATA_REDIS_PORT = '16379'
    SPRING_DATA_REDIS_DATABASE = '15'
    SPRING_DATA_REDIS_PASSWORD = $redisValues['REDIS_PASSWORD']
    APP_AI_ENABLED = 'true'
    APP_AI_BASE_URL = 'http://127.0.0.1:8000'
    APP_AI_SERVICE_TOKEN = $coreValues['APP_AI_SERVICE_TOKEN']
    APP_AI_REQUEST_TIMEOUT = 'PT30S'
    PAYOS_ENABLED = 'false'
    EMAIL_OUTBOX_DELIVERY_ENABLED = 'false'
    EMAIL_OUTBOX_ENCRYPTION_KEY = 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='
    APP_PUBLIC_WEB_ORIGIN = 'https://smartcattle.test'
    MAIL_HOST = 'localhost'
    MAIL_USERNAME = ''
    MAIL_PASSWORD = ''
    MAIL_FROM = 'test@example.test'
    SUPPORT_EMAIL_TO = 'test@example.test'
    JWT_SECRET = 'phase1b-test-only-signing-key-not-for-deployment-2026'
    MAVEN_ARGS = ''
}
foreach ($name in @('GEMINI_API_KEY', 'GEMINI_MODEL', 'R2_ENDPOINT_URL', 'R2_ACCESS_KEY_ID', 'R2_SECRET_ACCESS_KEY', 'R2_BUCKET_NAME')) {
    if ([string]::IsNullOrWhiteSpace($coreValues[$name])) { throw "Missing running-Core configuration: $name" }
    $values[$name] = $coreValues[$name]
}
if ([string]::IsNullOrWhiteSpace($values['APP_AI_SERVICE_TOKEN']) -or
        $values['APP_AI_SERVICE_TOKEN'] -cne $aiValues['AI_SERVICE_TOKEN']) {
    throw 'Running Core and AI service tokens must match.'
}
$saved = @{}
$evidence = Join-Path $repoRoot ('.superpowers/provider-e2e/' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$exitCode = 1
$startedUtc = [datetime]::UtcNow
Push-Location (Join-Path $PSScriptRoot '..')
try {
    foreach ($name in $values.Keys) {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $values[$name], 'Process')
    }
    $reportsDirectory = Resolve-MavenReports $resolvedPom $evidence
    & mvn -q -f $resolvedPom '-Dtest=AiProviderEndToEndIntegrationTest' '-Dai.provider.e2e.enabled=true' test `
        1> (Join-Path $evidence 'maven.log') 2> (Join-Path $evidence 'maven.err.log')
    $exitCode = $LASTEXITCODE
    $report = Join-Path $reportsDirectory 'TEST-com.smartcattle.core_service.AiProviderEndToEndIntegrationTest.xml'
    $freshReport = (Test-Path -LiteralPath $report) -and (Get-Item -LiteralPath $report).LastWriteTimeUtc -ge $startedUtc
    $tests = 0; $failures = 0; $errors = 0; $skipped = 0
    if ($freshReport) {
        Copy-Item -LiteralPath $report -Destination (Join-Path $evidence 'TEST-AiProviderEndToEndIntegrationTest.xml')
        [xml]$suite = Get-Content -LiteralPath $report -Raw
        $tests = [int]$suite.testsuite.tests; $failures = [int]$suite.testsuite.failures
        $errors = [int]$suite.testsuite.errors; $skipped = [int]$suite.testsuite.skipped
    }
    if ($exitCode -eq 0 -and (-not $freshReport -or $tests -ne 2 -or $failures -ne 0 -or $errors -ne 0 -or $skipped -ne 0)) {
        $exitCode = 1
    }
    [pscustomobject]@{ ExitCode = $exitCode; FinishedUtc = [datetime]::UtcNow.ToString('o');
        FreshReport = $freshReport; Tests = $tests; Failures = $failures; Errors = $errors; Skipped = $skipped } |
        ConvertTo-Json -Compress | Set-Content -LiteralPath (Join-Path $evidence 'exit.json') -Encoding utf8
    Write-Output "Provider E2E exit=$exitCode; local evidence: $evidence"
} finally {
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    Pop-Location
}
exit $exitCode
