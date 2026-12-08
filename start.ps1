param([switch]$Demo)
. (Join-Path $PSScriptRoot 'scripts/common.ps1')
$jar = Join-Path $PSScriptRoot 'release/RagSystem12.jar'
if (-not (Test-Path -LiteralPath $jar)) { throw 'Run .\build.ps1 first.' }
Push-Location $PSScriptRoot
try {
    if ($Demo) { & java -jar $jar "--rag.data-dir=$applicationDataDirectory" --spring.profiles.active=demo }
    else { & java -jar $jar "--rag.data-dir=$applicationDataDirectory" }
    if ($LASTEXITCODE -ne 0) { throw 'Application stopped with an error.' }
} finally { Pop-Location }
