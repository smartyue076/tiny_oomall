param(
    [string]$ClusterName = 'tiny-oomall',
    [switch]$AllServices
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$runDirectory = Join-Path $projectRoot '.tiny-oomall-run'
$kubeConfig = Join-Path $runDirectory 'kubeconfig'
foreach ($command in @('docker.exe', 'kind.exe', 'kubectl.exe')) {
    Get-Command $command -ErrorAction Stop | Out-Null
}

function Invoke-Checked {
    param([string]$Command, [string[]]$Arguments)
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command failed with exit code $LASTEXITCODE." }
}

Invoke-Checked 'docker.exe' @('info', '--format', '{{.OSType}}')
$dockerType = & docker.exe info --format '{{.OSType}}'
if ($dockerType -ne 'linux') { throw 'Docker Desktop must be running with Linux containers.' }

New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
$clusters = & kind.exe get clusters
if ($LASTEXITCODE -ne 0) { throw 'Unable to list Kind clusters.' }
if ($ClusterName -notin $clusters) {
    Invoke-Checked 'kind.exe' @('create', 'cluster', '--name', $ClusterName, '--kubeconfig', $kubeConfig, '--wait', '180s')
} else {
    Invoke-Checked 'kind.exe' @('export', 'kubeconfig', '--name', $ClusterName, '--kubeconfig', $kubeConfig)
}

$manifest = Join-Path $projectRoot 'k8s/infrastructure.yaml'
if (-not $AllServices) {
    # Reuse the repository manifests; initially run only the current services' dependencies.
    $documents = (Get-Content -LiteralPath $manifest -Raw -Encoding UTF8) -split '(?m)^---[ \t]*\r?$'
    $resources = @($documents | Where-Object {
        $_ -match '(?m)^metadata:(?:[ \t]*\{[ \t]*name:[ \t]*|\r?\n[ \t]+name:[ \t]*)(?:tiny-oomall|infrastructure-credentials|mysql-init|mysql|redis)(?=[, \t\r\n}])'
    })
    if ($resources.Count -ne 7) { throw 'Unexpected infrastructure manifest: review the selected MySQL/Redis resources.' }
    $manifest = Join-Path $runDirectory 'local-infrastructure.yaml'
    [System.IO.File]::WriteAllText($manifest, ($resources -join '---'))
}
Invoke-Checked 'kubectl.exe' @('--kubeconfig', $kubeConfig, 'apply', '-f', $manifest)
foreach ($app in @('mysql', 'redis')) {
    Invoke-Checked 'kubectl.exe' @('--kubeconfig', $kubeConfig, '-n', 'tiny-oomall', 'rollout', 'status', $(if ($app -eq 'mysql') { 'statefulset/mysql' } else { 'deployment/redis' }), '--timeout=300s')
}
Invoke-Checked 'kubectl.exe' @('--kubeconfig', $kubeConfig, '-n', 'tiny-oomall', 'get', 'pods')
Write-Host 'Run these commands in two separate terminals and keep them open:'
Write-Host "kubectl --kubeconfig `"$kubeConfig`" -n tiny-oomall port-forward --address 127.0.0.1 service/mysql 3307:3306"
Write-Host "kubectl --kubeconfig `"$kubeConfig`" -n tiny-oomall port-forward --address 127.0.0.1 service/redis 6380:6379"
