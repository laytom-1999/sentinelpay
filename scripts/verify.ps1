[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot

if (-not (Get-Command forge -ErrorAction SilentlyContinue)) {
    throw 'forge is required to build the contract bytecode used by Anvil integration tests.'
}

Push-Location (Join-Path $projectRoot 'contracts')
try {
    & forge build
    if ($LASTEXITCODE -ne 0) { throw 'forge build failed.' }
} finally {
    Pop-Location
}

& (Join-Path $PSScriptRoot 'mvn.ps1') '-B' 'verify'
exit $LASTEXITCODE
