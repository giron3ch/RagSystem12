param([switch]$Demo)
. (Join-Path $PSScriptRoot 'scripts/common.ps1')
Push-Location (Join-Path $PSScriptRoot 'backend')
$originalDataDirectory = $env:RAG_DATA_DIR
try {
    $env:RAG_DATA_DIR = $applicationDataDirectory
    $mavenArguments = @('-B','-ntp','-s','../scripts/maven-settings.xml','-gs','../scripts/maven-settings.xml','spring-boot:run')
    if ($Demo) { $mavenArguments += '-Dspring-boot.run.profiles=demo' }
    & mvn.cmd @mavenArguments
    if ($LASTEXITCODE -ne 0) { throw 'Backend startup failed.' }
} finally {
    $env:RAG_DATA_DIR = $originalDataDirectory
    Pop-Location
}
