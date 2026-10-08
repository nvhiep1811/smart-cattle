#requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$Container,
    [Parameter(Mandatory)][string]$TargetDatabase,
    [Parameter(Mandatory)][string]$User,
    [Parameter(Mandatory)][string]$ManifestPath,
    [Parameter(Mandatory)][string]$IdentityPath,
    [Parameter(Mandatory)][string]$StagingDirectory,
    [Security.SecureString]$Password,
    [ValidateRange(30,3600)][int]$TimeoutSeconds=600,
    [switch]$DryRun
)
$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackup.psm1') -Force
$context=$null; $result=$null
try {
    $context=New-BackupContext $Container 'postgres' $User $StagingDirectory $Password $TimeoutSeconds $DryRun.IsPresent
    $result=Invoke-PostgresRestore $context $TargetDatabase $ManifestPath $IdentityPath
} finally {
    if ($context) {
        Complete-BackupResult $context $result
    }
}
