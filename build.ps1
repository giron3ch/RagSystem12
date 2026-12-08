$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'scripts/common.ps1')
Push-Location (Join-Path $PSScriptRoot 'frontend')
try {
    & npm.cmd ci --no-audit --no-fund
    if ($LASTEXITCODE -ne 0) { throw 'npm ci failed.' }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
} finally { Pop-Location }
Push-Location (Join-Path $PSScriptRoot 'backend')
try {
    & mvn.cmd -B -ntp -s ../scripts/maven-settings.xml -gs ../scripts/maven-settings.xml clean verify
    if ($LASTEXITCODE -ne 0) { throw 'Backend verification failed.' }
} finally { Pop-Location }
$releaseDirectory = Join-Path $PSScriptRoot 'release'
New-Item -ItemType Directory -Path $releaseDirectory -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'backend/target/ragsystem12-1.0.0.jar') -Destination (Join-Path $releaseDirectory 'RagSystem12.jar') -Force
Write-Host 'Build completed: release/RagSystem12.jar'
