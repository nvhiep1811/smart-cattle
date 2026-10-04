param(
    [switch]$Run,
    [ValidateSet(4, 8)][int]$ConnectionPoolSize = 4,
    [string]$PomPath = ''
)
$ErrorActionPreference = 'Stop'
if (-not $Run) { throw 'Explicit -Run is required: this probe uses dedicated PostgreSQL/Redis fixtures.' }
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
if (-not $PomPath) { $PomPath = Join-Path $PSScriptRoot '../pom.xml' }
$pom = (Resolve-Path -LiteralPath $PomPath).Path
if (-not $pom.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'The POM must be inside this workspace.'
}
foreach ($name in @('SPRING_DATA_REDIS_URL', 'SPRING_APPLICATION_JSON')) {
    if (-not [string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name, 'Process'))) {
        throw 'Inherited Redis URL or Spring application JSON is not allowed for this dedicated test runner.'
    }
}
function Read-TestContainer([string]$Name) {
    $raw = & docker inspect $Name 2>$null
    if ($LASTEXITCODE -ne 0) { throw "Existing test container unavailable: $Name" }
    $container = ($raw | ConvertFrom-Json)[0]
    if (-not $container.State.Running) { throw "Existing test container stopped: $Name" }
    return $container
}
function Container-Values($Container) {
    $values = @{}
    foreach ($entry in $Container.Config.Env) {
        $pair = $entry -split '=', 2
        $values[$pair[0]] = $pair[1]
    }
    return $values
}
$pg = Read-TestContainer 'smartcattle-phase2c-pg'
$redis = Read-TestContainer 'smartcattle-phase2c-redis'
$pgValues = Container-Values $pg
$redisValues = Container-Values $redis
if ($pg.NetworkSettings.Ports.'5432/tcp'.HostPort -notcontains '55432' -or
        $redis.NetworkSettings.Ports.'6379/tcp'.HostPort -notcontains '16379' -or
        $pgValues['POSTGRES_DB'] -ne 'smartcattle_test') {
    throw 'Only the existing dedicated PostgreSQL 55432/smartcattle_test and Redis 16379 are allowed.'
}
foreach ($value in @($pgValues['POSTGRES_USER'], $pgValues['POSTGRES_PASSWORD'])) {
    if ([string]::IsNullOrWhiteSpace($value)) { throw 'Required test-container configuration is missing.' }
}
$values = @{
    SPRING_CONFIG_IMPORT = 'optional:file:./no-local-env-for-workload-tests.properties'
    SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:55432/smartcattle_test'
    SPRING_DATASOURCE_USERNAME = $pgValues['POSTGRES_USER']
    SPRING_DATASOURCE_PASSWORD = $pgValues['POSTGRES_PASSWORD']
    POSTGRES_PASSWORD = $pgValues['POSTGRES_PASSWORD']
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
    JWT_SECRET = 'phase1b-test-only-signing-key-not-for-deployment-2026'
    MAVEN_ARGS = ''
}
$saved = @{}
$evidence = Join-Path $repoRoot ('.superpowers/farm-workload/' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $evidence -Force | Out-Null
$started = [datetime]::UtcNow
$exitCode = 1
Push-Location (Join-Path $PSScriptRoot '..')
try {
    foreach ($name in $values.Keys) {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $values[$name], 'Process')
    }
    # Resolve inherited Maven paths before dispatch. Do not trust a raw POM or a stale report.
    $output = & mvn -q -f $pom '-Dstyle.color=never' 'org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate' `
        '-Dexpression=project.build.directory' '-DforceStdout' 2> (Join-Path $evidence 'directory.err.log')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot resolve the Maven build directory; workload was not started.' }
    $directory = (($output -join "`n") -replace '\x1B\[[0-9;]*[A-Za-z]', '').Trim()
    if ($directory -match '[\r\n]' -or -not [IO.Path]::IsPathRooted($directory)) { throw 'Expected one absolute Maven build directory.' }
    $directory = [IO.Path]::GetFullPath($directory)
    if (-not $directory.StartsWith($repoRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Maven build directory must remain inside this workspace.'
    }
    & mvn -q -f $pom '-Dtest=AiFarmWorkloadIntegrationTest' '-Dfarm.workload.enabled=true' "-Dfarm.workload.pool-size=$ConnectionPoolSize" test `
        1> (Join-Path $evidence 'maven.log') 2> (Join-Path $evidence 'maven.err.log')
    $exitCode = $LASTEXITCODE
    $report = Join-Path $directory 'surefire-reports/TEST-com.smartcattle.core_service.AiFarmWorkloadIntegrationTest.xml'
    $fresh = (Test-Path -LiteralPath $report) -and (Get-Item -LiteralPath $report).LastWriteTimeUtc -ge $started
    $tests = 0; $failures = 0; $errors = 0; $skipped = 0
    if ($fresh) {
        [xml]$suite = Get-Content -LiteralPath $report -Raw
        $tests = [int]$suite.testsuite.tests; $failures = [int]$suite.testsuite.failures
        $errors = [int]$suite.testsuite.errors; $skipped = [int]$suite.testsuite.skipped
        Copy-Item -LiteralPath $report -Destination (Join-Path $evidence 'TEST-AiFarmWorkloadIntegrationTest.xml')
    }
    if ($exitCode -eq 0 -and (-not $fresh -or $tests -ne 2 -or $failures -ne 0 -or $errors -ne 0 -or $skipped -ne 0)) { $exitCode = 1 }
    $metrics = @(Get-Content -LiteralPath (Join-Path $evidence 'maven.log') |
        Where-Object { $_.StartsWith('FARM_WORKLOAD ') } | ForEach-Object { $_.Substring(14) | ConvertFrom-Json })
    if ($exitCode -eq 0 -and ($metrics.Count -ne 2 -or
            (@($metrics | ForEach-Object cattle | Sort-Object) -join ',') -ne '100,500')) { $exitCode = 1 }
    [pscustomobject]@{ ExitCode=$exitCode; FinishedUtc=[datetime]::UtcNow.ToString('o'); FreshReport=$fresh;
        Tests=$tests; Failures=$failures; Errors=$errors; Skipped=$skipped; Scenarios=$metrics } |
        ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $evidence 'exit.json') -Encoding utf8
    Write-Output "Farm workload exit=$exitCode; local evidence: $evidence"
} finally {
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    Pop-Location
}
exit $exitCode
