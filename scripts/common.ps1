$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$configurationFile = Join-Path $projectRoot '.env'
if (Test-Path -LiteralPath $configurationFile) {
    foreach ($line in Get-Content -LiteralPath $configurationFile -Encoding UTF8) {
        if ($line -match '^\s*#' -or [string]::IsNullOrWhiteSpace($line)) { continue }
        $parts = $line -split '=', 2
        if ($parts.Length -ne 2 -or $parts[0].Trim() -notmatch '^[A-Z][A-Z0-9_]*$') { throw 'Invalid .env entry.' }
        $key = $parts[0].Trim()
        $value = $parts[1].Trim().Trim('"').Trim("'")
        [Environment]::SetEnvironmentVariable($key, $value, 'Process')
    }
}
$dataProfile = if ($Demo) { 'demo' } else { 'mysql' }
$applicationDataDirectory = if ($env:RAG_DATA_DIR) { $env:RAG_DATA_DIR } else { Join-Path $projectRoot ".data/$dataProfile" }
