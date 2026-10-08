#requires -Version 7.0
param(
    [Parameter(Mandatory)][string]$Container,
    [Parameter(Mandatory)][string]$Database,
    [Parameter(Mandatory)][string]$User,
    [Parameter(Mandatory)][string]$OutputDirectory,
    [Parameter(Mandatory)][string]$Recipient,
    [Security.SecureString]$Password,
    [ValidateRange(30,3600)][int]$TimeoutSeconds=600,
    [switch]$DryRun
)
$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackup.psm1') -Force
$context=$null; $result=$null
try {
    $context=New-BackupContext $Container $Database $User $OutputDirectory $Password $TimeoutSeconds $DryRun.IsPresent
    $result=Invoke-PostgresBackup $context (Join-Path $context.RunDirectory 'bundle') $Recipient
} finally {
    if ($context) {
        Complete-BackupResult $context $result
    }
}
