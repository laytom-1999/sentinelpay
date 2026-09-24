[CmdletBinding()]
param(
    [int]$Port = 8080
)

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$contractsEnv = Join-Path $projectRoot 'contracts/.env'
$localConfig = Join-Path $projectRoot 'backend/app/src/main/resources/application-local.yml'
if (-not (Test-Path $contractsEnv) -or -not (Test-Path $localConfig)) {
    throw 'Local demo configuration is missing. Run scripts/bootstrap-demo.ps1 first.'
}

$keyLine = Get-Content $contractsEnv | Where-Object { $_ -match '^ANVIL_DEPLOYER_PRIVATE_KEY=' } | Select-Object -First 1
if (-not $keyLine) { throw 'ANVIL_DEPLOYER_PRIVATE_KEY is missing from contracts/.env.' }
$signerKey = ($keyLine -split '=', 2)[1].Trim()

$previousProfile = $env:SPRING_PROFILES_ACTIVE
$previousSignerKey = $env:SENTINEL_SIGNER_PRIVATE_KEY
$previousPort = $env:SERVER_PORT
$appExitCode = 1
try {
    $env:SPRING_PROFILES_ACTIVE = 'local'
    $env:SENTINEL_SIGNER_PRIVATE_KEY = $signerKey
    $env:SERVER_PORT = [string]$Port
    & (Join-Path $PSScriptRoot 'mvn.ps1') '-pl' 'backend/app' '-am' '-DskipTests' 'package'
    if ($LASTEXITCODE -ne 0) { throw 'The local application build failed.' }

    $javaExecutable = Join-Path $env:JAVA_HOME 'bin/java.exe'
    $jarPath = Join-Path $projectRoot 'backend/app/target/app-0.1.0-SNAPSHOT-exec.jar'
    if (-not (Test-Path $javaExecutable) -or -not (Test-Path $jarPath)) {
        throw 'The JDK or executable application JAR is missing after the build.'
    }
    & $javaExecutable -jar $jarPath
    $appExitCode = $LASTEXITCODE
} finally {
    $env:SPRING_PROFILES_ACTIVE = $previousProfile
    $env:SENTINEL_SIGNER_PRIVATE_KEY = $previousSignerKey
    $env:SERVER_PORT = $previousPort
}
exit $appExitCode
