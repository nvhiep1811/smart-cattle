#requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$ConfigPath,
    [ValidateSet('Backup','Resume','Monitor','Retention','LocalRetention')][string]$Mode='Backup',
    [string]$RunId,
    [switch]$DryRun
)
$ErrorActionPreference='Stop'
try {
    Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackupAutomation.psm1') -Force
    $result=Invoke-BackupAutomation -ConfigPath $ConfigPath -Mode $Mode -RunId $RunId -DryRun:$DryRun
    $result|ConvertTo-Json -Depth 5 -Compress
    if($Mode -eq 'Monitor' -and !$DryRun -and ($result.Status -cne 'FRESH' -or $result.UncertainBundles -gt 0)){exit 2}
} catch {
    # Do not expose exception messages, native stderr, names, SQL, paths or credentials.
    [Console]::Error.WriteLine('Backup automation FAILED/PENDING; inspect protected local run state. No automatic uncertain cleanup.')
    exit 1
}
