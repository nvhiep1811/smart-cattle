#requires -Version 7.0
param([Parameter(Mandatory)][string]$ConfigPath,[switch]$Register,[Management.Automation.PSCredential]$Credential)
$ErrorActionPreference='Stop'
Import-Module (Join-Path $PSScriptRoot 'SmartCattleBackupAutomation.psm1') -Force
# Defaults to an inspectable plan. Registration and task-account credentials are explicit.
Install-BackupAutomationSchedule -ConfigPath $ConfigPath -Register:$Register -Credential $Credential
