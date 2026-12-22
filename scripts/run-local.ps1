param(
    [ValidateSet('customer', 'shop', 'product', 'prodorder', 'elasticsearch')]
    [string]$Module = 'customer',
    [int]$MysqlPort = 3307,
    [int]$RedisPort = 6380,
    [switch]$SkipBuild,
    [switch]$DebugJvm
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$java = (Get-Command java.exe -ErrorAction Stop).Source
if (-not $SkipBuild) {
    $maven = (Get-Command mvn.cmd -ErrorAction Stop).Source
    Push-Location $projectRoot
    try {
        & $maven -B -pl "core,$Module" -am package '-DskipTests'
        if ($LASTEXITCODE -ne 0) { throw 'Maven build failed.' }
    } finally { Pop-Location }
}

[xml]$pom = Get-Content (Join-Path $projectRoot 'pom.xml') -Raw
$jar = Join-Path $projectRoot "$Module/target/$Module-$($pom.project.version).jar"
if (-not (Test-Path -LiteralPath $jar)) { throw "Missing JAR: $jar" }

$requiredPorts = @()
if ($Module -ne 'elasticsearch') { $requiredPorts += $MysqlPort }
if ($Module -in 'shop', 'product') { $requiredPorts += $RedisPort }
foreach ($port in $requiredPorts) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $connection = $client.ConnectAsync('127.0.0.1', $port)
        if (-not $connection.Wait(3000) -or -not $client.Connected) {
            throw "Cannot connect to 127.0.0.1:$port. Start the infrastructure and port forwarding first."
        }
    } finally { $client.Dispose() }
}

$previousDatabase = $env:SPRING_DATASOURCE_URL
$previousRedisHost = $env:REDIS_HOST
$previousRedisPort = $env:REDIS_PORT
$runDirectory = Join-Path $projectRoot '.tiny-oomall-run'
New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
$runtimeJar = Join-Path $runDirectory "$Module-$PID.jar"
Copy-Item -LiteralPath $jar -Destination $runtimeJar
try {
    if ($Module -ne 'elasticsearch') {
        $env:SPRING_DATASOURCE_URL = "jdbc:mysql://127.0.0.1:$MysqlPort/${Module}?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&allowPublicKeyRetrieval=true&useSSL=false"
    }
    $env:REDIS_HOST = '127.0.0.1'
    $env:REDIS_PORT = [string]$RedisPort
    Write-Host "Starting $Module. Press Ctrl+C to stop."
    $jvmArgs = @()
    if ($DebugJvm) {
        $jvmArgs += '-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:5005'
    }
    & $java @jvmArgs -jar $runtimeJar
    if ($LASTEXITCODE -ne 0) { throw "$Module exited with code $LASTEXITCODE." }
} finally {
    $env:SPRING_DATASOURCE_URL = $previousDatabase
    $env:REDIS_HOST = $previousRedisHost
    $env:REDIS_PORT = $previousRedisPort
    Remove-Item -LiteralPath $runtimeJar -ErrorAction SilentlyContinue
}
