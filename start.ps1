$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'scripts/local-development.ps1')

Invoke-DayFlowOperation {
    $settings = Get-DayFlowLocalSettings
    $javaEnvironment = Get-DayFlowJavaEnvironment
    Assert-DayFlowNode
    Assert-DayFlowCompose
    [void](Assert-DayFlowPort backend $settings.ServerPort)
    [void](Assert-DayFlowPort frontend $DayFlowFrontendPort)

    Start-DayFlowDocker
    Start-DayFlowMysql $settings.MysqlPort

    $serverPort = [string]$settings.ServerPort
    $javaEnvironment.SERVER_ADDRESS = '127.0.0.1'
    $javaEnvironment.SERVER_PORT = $serverPort
    Start-DayFlowApplication backend $settings.ServerPort $DayFlowBackend 'gradlew.bat --no-daemon bootRun' $javaEnvironment
    $frontendCommand = "npm.cmd run dev -- --host 127.0.0.1 --port $DayFlowFrontendPort --strictPort"
    Start-DayFlowApplication frontend $DayFlowFrontendPort $DayFlowFrontend $frontendCommand @{ SERVER_PORT = $serverPort }
}
