$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'scripts/local-development.ps1')

Invoke-DayFlowOperation {
    $settings = Get-DayFlowLocalSettings -ForStop
    Stop-DayFlowApplication frontend $DayFlowFrontendPort
    Stop-DayFlowApplication backend $settings.ServerPort
    Stop-DayFlowMysql
}
