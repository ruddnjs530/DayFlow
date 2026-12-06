$DayFlowRoot = Split-Path -Parent $PSScriptRoot
$DayFlowCache = Join-Path $DayFlowRoot '.phase-local-cache'
$DayFlowBackend = Join-Path $DayFlowRoot 'backend'
$DayFlowFrontend = Join-Path $DayFlowRoot 'frontend'
$DayFlowCompose = Join-Path $DayFlowRoot 'compose.yaml'
$DayFlowEnv = Join-Path $DayFlowRoot '.env'
$DayFlowFrontendPort = 5173

function Invoke-DayFlowOperation {
    param([scriptblock] $Action)

    [void][IO.Directory]::CreateDirectory($DayFlowCache)
    try {
        $lock = [IO.File]::Open((Join-Path $DayFlowCache 'operation.lock'), 'OpenOrCreate', 'Write', 'None')
    } catch [IO.IOException] {
        throw 'DayFlow could not acquire its local operation lock. Finish any other setup, start or stop first.'
    }
    try { & $Action } finally { $lock.Dispose() }
}

function Invoke-DayFlowCommand {
    param([string] $File, [string[]] $Arguments)

    & $File @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$File exited with code $LASTEXITCODE." }
}

function Use-DayFlowEnvironment {
    param([hashtable] $Variables, [scriptblock] $Action)

    $previous = @{}
    try {
        foreach ($name in $Variables.Keys) {
            $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
            [Environment]::SetEnvironmentVariable($name, $Variables[$name], 'Process')
        }
        & $Action
    } finally {
        foreach ($name in $previous.Keys) {
            [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process')
        }
    }
}

function Get-DayFlowJavaHomeFromPath {
    param([string] $Java)

    $ErrorActionPreference = 'Continue'
    foreach ($line in (& $Java -XshowSettings:properties -version 2>&1)) {
        if ([string]$line -match '^\s*java\.home\s*=\s*(.+)$') { return $Matches[1].Trim() }
    }
}

function Get-DayFlowJavaEnvironment {
    $candidates = @($env:JAVA_HOME)
    if ($java = Get-Command java.exe -ErrorAction SilentlyContinue) {
        $candidates += Get-DayFlowJavaHomeFromPath $java.Source
    }
    foreach ($candidate in $candidates) {
        if (!$candidate) { continue }
        $javaExe = Join-Path $candidate 'bin/java.exe'
        $javacExe = Join-Path $candidate 'bin/javac.exe'
        if ((Test-Path -LiteralPath $javaExe) -and (Test-Path -LiteralPath $javacExe)) {
            if ((& $javacExe --version) -match '^javac 21(?:\.|$)') {
                $gradleHome = $env:GRADLE_USER_HOME
                if (!$gradleHome) { $gradleHome = Join-Path $DayFlowCache 'gradle' }
                return @{ JAVA_HOME = (Resolve-Path -LiteralPath $candidate).Path; GRADLE_USER_HOME = $gradleHome }
            }
        }
    }
    throw 'JDK 21 is required. Install it and set JAVA_HOME or put that JDK on PATH.'
}

function Assert-DayFlowNode {
    if (!(Get-Command node.exe -ErrorAction SilentlyContinue) -or
        !(Get-Command npm.cmd -ErrorAction SilentlyContinue)) {
        throw 'Install Node.js 22.18+ on the 22.x line, or Node.js 24+, with npm.'
    }
    $version = & node.exe --version
    if ($LASTEXITCODE -ne 0 -or $version -notmatch '^v(\d+)\.(\d+)\.\d+$' -or
        !(([int]$Matches[1] -eq 22 -and [int]$Matches[2] -ge 18) -or [int]$Matches[1] -ge 24)) {
        throw "Unsupported Node.js version $version. Use Node.js 22.18+ on the 22.x line, or Node.js 24+."
    }
}

function Assert-DayFlowCompose {
    if (!(Get-Command docker.exe -ErrorAction SilentlyContinue)) {
        throw 'Install Docker Desktop with Docker Compose and open a new PowerShell.'
    }
    $helpText = Invoke-DayFlowCommand docker.exe @('compose', 'up', '--help')
    if (!($helpText -match '^\s+--wait\s')) { throw 'Docker Compose with up --wait support is required.' }
}

function Assert-DayFlowDockerEndpoint {
    $endpoint = $env:DOCKER_HOST
    if ($env:DOCKER_CONTEXT -or !$endpoint) {
        $endpoint = Invoke-DayFlowCommand docker.exe @('context', 'inspect', '--format', '{{.Endpoints.docker.Host}}')
    }
    if ($endpoint -notmatch '^npipe:/{4}\./pipe/') {
        throw 'Select the local Docker Desktop context before managing DayFlow MySQL.'
    }
}

function Get-DayFlowDatabaseEngine {
    $ErrorActionPreference = 'Continue'
    $engine = & docker.exe info --format '{{.OSType}}' 2>$null
    if ($LASTEXITCODE -eq 0) { return ([string]$engine).Trim() }
}

function Start-DayFlowDocker {
    Assert-DayFlowDockerEndpoint
    $engine = Get-DayFlowDatabaseEngine
    if (!$engine) {
        Write-Host 'Starting Docker Desktop...'
        Invoke-DayFlowCommand docker.exe @('desktop', 'start', '--timeout', '90')
        $deadline = (Get-Date).AddSeconds(30)
        do {
            $engine = Get-DayFlowDatabaseEngine
            if ($engine) { break }
            Start-Sleep -Seconds 2
        } while ((Get-Date) -lt $deadline)
    }
    if ($engine -ne 'linux') { throw 'Start Docker Desktop in Linux container mode and rerun start.ps1.' }
}

function New-DayFlowEnvironmentFile {
    if (Test-Path -LiteralPath $DayFlowEnv) { return }

    $content = [IO.File]::ReadAllText((Join-Path $DayFlowRoot '.env.example'))
    $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        foreach ($example in 'change-me-local-db-password', 'change-me-local-root-password') {
            $bytes = New-Object byte[] 24
            $generator.GetBytes($bytes)
            $content = $content.Replace($example, [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant())
        }
    } finally {
        $generator.Dispose()
    }
    $file = [IO.File]::Open($DayFlowEnv, 'CreateNew')
    try {
        $bytes = [Text.Encoding]::UTF8.GetBytes($content)
        $file.Write($bytes, 0, $bytes.Length)
    } finally {
        $file.Dispose()
    }
    Write-Host 'Created the local .env with new MySQL passwords.'
}

function Get-DayFlowLocalSettings {
    param([switch] $ForStop)

    $settings = @{}
    if (Test-Path -LiteralPath $DayFlowEnv) {
        foreach ($line in Get-Content -LiteralPath $DayFlowEnv -Encoding UTF8) {
            if ($line -match '^\s*([A-Za-z_][A-Za-z_0-9]*)\s*=(.*)$') {
                $settings[$Matches[1]] = $Matches[2].Trim()
            }
        }
    } elseif (!$ForStop) {
        throw 'Missing .env. Run setup.ps1 first.'
    }
    foreach ($key in 'MYSQL_HOST', 'MYSQL_PORT', 'MYSQL_PASSWORD', 'MYSQL_ROOT_PASSWORD', 'SERVER_PORT') {
        $value = [Environment]::GetEnvironmentVariable($key, 'Process')
        if ($value) { $settings[$key] = $value }
    }
    if (!$ForStop) {
        foreach ($key in 'MYSQL_PASSWORD', 'MYSQL_ROOT_PASSWORD') {
            if (!$settings[$key] -or $settings[$key] -in @('change-me-local-db-password', 'change-me-local-root-password')) {
                throw "Set $key to the local MySQL password in .env. Use the original value for an existing volume."
            }
        }
        if ($settings.MYSQL_HOST -and $settings.MYSQL_HOST -notin @('127.0.0.1', 'localhost')) {
            throw 'The local scripts require MYSQL_HOST to be 127.0.0.1 or localhost.'
        }
    }
    $serverPort = 8080
    if ($settings.SERVER_PORT -and
        (![int]::TryParse($settings.SERVER_PORT, [ref]$serverPort) -or $serverPort -lt 1 -or $serverPort -gt 65535)) {
        if (!$ForStop) { throw 'SERVER_PORT must be an integer between 1 and 65535.' }
        $serverPort = 8080
    }
    $mysqlPort = 3307
    if (!$ForStop -and (($settings.MYSQL_PORT -and
        (![int]::TryParse($settings.MYSQL_PORT, [ref]$mysqlPort) -or $mysqlPort -lt 1 -or $mysqlPort -gt 65535)) -or
        $mysqlPort -eq $serverPort -or $mysqlPort -eq $DayFlowFrontendPort -or $serverPort -eq $DayFlowFrontendPort)) {
        throw 'MYSQL_PORT, SERVER_PORT and the Vite port 5173 must be distinct valid TCP ports.'
    }
    return @{ ServerPort = $serverPort; MysqlPort = $mysqlPort }
}

function Initialize-DayFlowFrontendDependencies {
    $check = @'
const fs = require('node:fs');
const read = name => JSON.parse(fs.readFileSync(name, 'utf8'));
const manifest = read('package.json');
const expected = read('package-lock.json').packages;
for (const type of ['dependencies', 'devDependencies']) {
  const declared = Object.entries(manifest[type] || {}).sort();
  const locked = Object.entries(expected[''][type] || {}).sort();
  if (JSON.stringify(declared) !== JSON.stringify(locked)) process.exit(1);
}
if (!fs.existsSync('node_modules/.bin/vite.cmd')) process.exit(1);
try {
  const installed = read('node_modules/.package-lock.json').packages;
  for (const [path, pkg] of Object.entries(expected)) {
    if (!path || (pkg.os && !pkg.os.includes(process.platform)) ||
        (pkg.cpu && !pkg.cpu.includes(process.arch))) continue;
    const actual = installed[path];
    if (!actual || actual.version !== pkg.version || actual.integrity !== pkg.integrity ||
        !fs.existsSync(path + '/package.json')) process.exit(1);
  }
  if (Object.keys(installed).some(path => !expected[path])) process.exit(1);
} catch { process.exit(1); }
'@
    Push-Location $DayFlowFrontend
    try {
        $check | & node.exe -
        if ($LASTEXITCODE -eq 0) {
            Write-Host 'Frontend dependencies already match package-lock.json.'
            return
        }
        if (Get-DayFlowListener frontend $DayFlowFrontendPort | Where-Object Owned) {
            throw 'Stop the DayFlow frontend before reinstalling its dependencies.'
        }
        Invoke-DayFlowCommand npm.cmd @('ci', '--no-audit', '--no-fund', '--cache', (Join-Path $DayFlowCache 'npm'))
    } finally {
        Pop-Location
    }
}

function Get-DayFlowListener {
    param([string] $Service, [int] $Port)

    $processIds = Get-NetTCPConnection -State Listen | Where-Object {
        $_.LocalPort -eq $Port -and $_.LocalAddress -in @('127.0.0.1', '0.0.0.0', '::1', '::', '::ffff:127.0.0.1')
    } | Select-Object -ExpandProperty OwningProcess -Unique
    foreach ($processId in $processIds) {
        $process = Get-CimInstance Win32_Process -Filter "ProcessId = $processId"
        $command = ([string]$process.CommandLine).Replace('/', '\')
        if ($Service -eq 'backend') {
            $owned = $process.Name -eq 'java.exe' -and $command -like '*com.dayflow.DayFlowApplication*' -and
                $command.IndexOf("$DayFlowBackend\build\", [StringComparison]::OrdinalIgnoreCase) -ge 0
        } else {
            $owned = $process.Name -eq 'node.exe' -and $command -match '\\vite\\bin\\vite\.js(?:["\s]|$)' -and
                $command.IndexOf("$DayFlowFrontend\node_modules\", [StringComparison]::OrdinalIgnoreCase) -ge 0
        }
        [pscustomobject]@{ ProcessId = $processId; Owned = $owned; Created = $process.CreationDate }
    }
}

function Assert-DayFlowPort {
    param([string] $Service, [int] $Port)

    $listeners = @(Get-DayFlowListener $Service $Port)
    $foreign = @($listeners | Where-Object { !$_.Owned })
    if ($foreign.Count) {
        throw "Port $Port is used by another or unverified process (PID $($foreign.ProcessId -join ', '))."
    }
    return ($listeners.Count -gt 0)
}

function Test-DayFlowHealth {
    param([string] $BaseUrl, [switch] $Frontend)

    try {
        $health = Invoke-RestMethod "$BaseUrl/api/health" -TimeoutSec 3 -ErrorAction Stop
        if ($health.status -ne 'UP') { return $false }
        if (!$Frontend) { return $true }
        $page = Invoke-WebRequest "$BaseUrl/" -UseBasicParsing -TimeoutSec 3 -ErrorAction Stop
        return ($page.StatusCode -eq 200 -and $page.Content -match '<title>DayFlow</title>')
    } catch {
        return $false
    }
}

function Get-DayFlowLauncher {
    param([string] $Service)

    $path = Join-Path $DayFlowCache "$Service.launcher.json"
    if (!(Test-Path -LiteralPath $path)) { return }
    $content = Get-Content -LiteralPath $path -Raw
    try { $state = ConvertFrom-Json -InputObject $content } catch { return }
    if ($state.ProjectRoot -ne $DayFlowRoot -or !($state.ProcessId -as [int])) { return }
    $process = Get-Process -Id $state.ProcessId -ErrorAction SilentlyContinue
    if ($process -and $process.ProcessName -eq 'cmd' -and
        $process.StartTime.ToUniversalTime().Ticks.ToString() -eq $state.Started) {
        return $state
    }
}

function Stop-DayFlowLauncher {
    param([string] $Service)

    if ($state = Get-DayFlowLauncher $Service) {
        $ErrorActionPreference = 'Continue'
        $result = & taskkill.exe /PID $state.ProcessId /T /F 2>&1
        if ($LASTEXITCODE -ne 0 -and (Get-DayFlowLauncher $Service)) {
            throw "Could not stop the DayFlow $Service launcher. $result"
        }
    }
}

function Start-DayFlowApplication {
    param([string] $Service, [int] $Port, [string] $WorkingDirectory, [string] $Command, [hashtable] $Variables)

    $alreadyListening = Assert-DayFlowPort $Service $Port
    $launcher = Get-DayFlowLauncher $Service
    if ($launcher -and $launcher.Port -ne $Port) { throw "Stop the DayFlow $Service before changing its port." }
    $isFrontend = $Service -eq 'frontend'
    $baseUrl = "http://127.0.0.1:$Port"
    if ($isFrontend -and $alreadyListening -and !(Test-DayFlowHealth $baseUrl -Frontend)) {
        $baseUrl = "http://localhost:$Port"
    }
    $process = $null
    if (!$alreadyListening -and !$launcher) {
        if ($isFrontend) { Initialize-DayFlowFrontendDependencies }
        $process = Use-DayFlowEnvironment $Variables {
            $options = @{
                FilePath = $env:ComSpec; ArgumentList = '/d', '/c', $Command
                WorkingDirectory = $WorkingDirectory; WindowStyle = 'Hidden'; PassThru = $true
                RedirectStandardOutput = (Join-Path $DayFlowCache "$Service.stdout.log")
                RedirectStandardError = (Join-Path $DayFlowCache "$Service.stderr.log")
            }
            Start-Process @options
        }
        $launcher = @{ ProjectRoot = $DayFlowRoot; ProcessId = $process.Id; Port = $Port
            Started = $process.StartTime.ToUniversalTime().Ticks.ToString() }
        $launcher | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $DayFlowCache "$Service.launcher.json") -Encoding UTF8
        Write-Host "Started DayFlow $Service. Waiting for health checks..."
    } else {
        Write-Host "DayFlow $Service is already running or starting. Checking health..."
    }

    $deadline = (Get-Date).AddSeconds(180)
    try {
        do {
            if ((Test-DayFlowHealth $baseUrl -Frontend:$isFrontend) -and (Assert-DayFlowPort $Service $Port)) {
                Write-Host "DayFlow $Service is ready at $baseUrl"
                return
            }
            if ($launcher -and !(Get-DayFlowLauncher $Service)) { break }
            Start-Sleep -Seconds 2
        } while ((Get-Date) -lt $deadline)
        throw "DayFlow $Service did not become healthy at $baseUrl. See $DayFlowCache\$Service.*.log."
    } catch {
        if ($process) { Stop-DayFlowLauncher $Service }
        throw
    }
}

function Stop-DayFlowApplication {
    param([string] $Service, [int] $Port)

    $launcher = Get-DayFlowLauncher $Service
    if ($launcher) { $Port = $launcher.Port }
    $ownedListeners = @(Get-DayFlowListener $Service $Port | Where-Object Owned)
    if ($launcher) { Stop-DayFlowLauncher $Service }
    foreach ($listener in $ownedListeners) {
        $current = Get-CimInstance Win32_Process -Filter "ProcessId = $($listener.ProcessId)"
        if ($current -and $current.CreationDate -eq $listener.Created) {
            $process = Get-Process -Id $listener.ProcessId -ErrorAction SilentlyContinue
            if ($process -and !$process.HasExited) {
                Stop-Process -InputObject $process -PassThru | Wait-Process -Timeout 10
            }
        }
    }
    $deadline = (Get-Date).AddSeconds(10)
    do {
        $pending = Get-DayFlowListener $Service $Port | Where-Object {
            $_.Owned -or $_.ProcessId -in $ownedListeners.ProcessId
        }
        if (!$pending) {
            Write-Host "DayFlow $Service is stopped or was not running."
            return
        }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    throw "DayFlow $Service is still listening on port $Port."
}

function Get-DayFlowComposeContainers {
    param([string] $ProjectName, [switch] $MySqlOnly)

    $filter = @('ps', '--all', '--quiet', '--no-trunc')
    if ($MySqlOnly) { $filter += @('--filter', 'label=com.docker.compose.service=mysql') }
    if ($ProjectName) { $filter += @('--filter', "label=com.docker.compose.project=$ProjectName") }
    foreach ($id in (Invoke-DayFlowCommand docker.exe $filter)) {
        $labels = Invoke-DayFlowCommand docker.exe @('inspect', '--format', '{{json .Config.Labels}}', $id) | ConvertFrom-Json
        $owned = $labels.'com.docker.compose.project.working_dir' -eq $DayFlowRoot -and
            $labels.'com.docker.compose.project.config_files' -eq $DayFlowCompose
        [pscustomobject]@{ Id = $id; Owned = $owned }
    }
}

function Start-DayFlowMysql {
    param([int] $Port)

    $compose = @('compose', '--project-directory', $DayFlowRoot, '--file', $DayFlowCompose, '--env-file', $DayFlowEnv)
    $config = Invoke-DayFlowCommand docker.exe ($compose + @('config', '--format', 'json')) | ConvertFrom-Json
    $containers = @(Get-DayFlowComposeContainers $config.name)
    if ($containers | Where-Object { !$_.Owned }) {
        throw "Compose project '$($config.name)' already has a container belonging to another checkout."
    }
    $volume = $config.volumes.'mysql-data'.name
    $volumeUsers = Invoke-DayFlowCommand docker.exe @('ps', '--quiet', '--no-trunc', '--filter', "volume=$volume")
    if ($volumeUsers | Where-Object { $_ -notin $containers.Id }) {
        throw "Another running container is using the Compose volume '$volume'."
    }
    Invoke-DayFlowCommand docker.exe ($compose + @('up', '-d', '--no-recreate', '--wait', '--wait-timeout', '180', 'mysql'))
    $published = Invoke-DayFlowCommand docker.exe ($compose + @('port', 'mysql', '3306'))
    if ($published -ne "127.0.0.1:$Port") {
        throw "DayFlow MySQL is not published on the configured port $Port. Check the existing Compose container."
    }
    Write-Host "DayFlow MySQL is healthy on 127.0.0.1:$Port"
}

function Stop-DayFlowMysql {
    if (!(Get-Command docker.exe -ErrorAction SilentlyContinue)) {
        throw 'Docker is unavailable. Could not verify that the DayFlow MySQL container is stopped.'
    }
    Assert-DayFlowDockerEndpoint
    if (!(Get-DayFlowDatabaseEngine)) {
        throw 'Docker is unavailable. Could not verify that the DayFlow MySQL container is stopped.'
    }
    foreach ($container in (Get-DayFlowComposeContainers -MySqlOnly | Where-Object Owned)) {
        $running = Invoke-DayFlowCommand docker.exe @('inspect', '--format', '{{.State.Running}}', $container.Id)
        if ($running -eq 'true') { Invoke-DayFlowCommand docker.exe @('stop', $container.Id) | Out-Null }
    }
    Write-Host 'DayFlow MySQL is stopped or was not running. Its volume is retained.'
}
