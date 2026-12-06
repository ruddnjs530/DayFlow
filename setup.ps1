$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'scripts/local-development.ps1')

Invoke-DayFlowOperation {
    $javaEnvironment = Get-DayFlowJavaEnvironment
    Assert-DayFlowNode
    Assert-DayFlowCompose
    Invoke-DayFlowCommand (Join-Path $javaEnvironment.JAVA_HOME 'bin/javac.exe') @('--version')
    Invoke-DayFlowCommand node.exe @('--version')
    Invoke-DayFlowCommand npm.cmd @('--version')
    Invoke-DayFlowCommand docker.exe @('--version')
    Invoke-DayFlowCommand docker.exe @('compose', 'version')

    New-DayFlowEnvironmentFile
    [void](Get-DayFlowLocalSettings)
    Initialize-DayFlowFrontendDependencies
    Push-Location $DayFlowBackend
    try {
        Use-DayFlowEnvironment $javaEnvironment {
            Invoke-DayFlowCommand '.\gradlew.bat' @('--no-daemon', 'bootJar')
        }
    } finally {
        Pop-Location
    }
    Write-Host 'DayFlow setup is ready. Run start.ps1 to start the services.'
}
