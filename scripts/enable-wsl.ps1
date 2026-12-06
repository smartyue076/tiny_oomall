# Run once from an elevated PowerShell. This script never restarts Windows.
$ErrorActionPreference = 'Stop'
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent()
$principal = New-Object System.Security.Principal.WindowsPrincipal($identity)
if (-not $principal.IsInRole([System.Security.Principal.WindowsBuiltInRole]::Administrator)) {
    throw 'Open PowerShell as Administrator before running this script.'
}

$runDirectory = Join-Path (Split-Path $PSScriptRoot -Parent) '.tiny-oomall-run'
New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
$resultPath = Join-Path $runDirectory 'wsl-features.json'
Start-Transcript -Path (Join-Path $runDirectory 'wsl-features.log') -Append | Out-Null
try {
    $results = foreach ($feature in @('Microsoft-Windows-Subsystem-Linux', 'VirtualMachinePlatform')) {
        $result = Enable-WindowsOptionalFeature -Online -FeatureName $feature -All -NoRestart
        [pscustomobject]@{ Feature = $feature; RestartNeeded = [bool]$result.RestartNeeded }
    }
    [pscustomobject]@{ Success = $true; Features = @($results) } |
        ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $resultPath -Encoding UTF8
} catch {
    [pscustomobject]@{ Success = $false; Error = $_.Exception.Message } |
        ConvertTo-Json | Set-Content -LiteralPath $resultPath -Encoding UTF8
    throw
} finally {
    Stop-Transcript | Out-Null
}
