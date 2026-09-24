[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$mavenScript = Join-Path $PSScriptRoot 'mvn.ps1'

if (-not (Get-Command forge -ErrorAction SilentlyContinue)) {
    throw 'forge is required to build the contract bytecode used by Anvil integration tests.'
}

$tests = @(
    'PaymentApplicationServiceTest',
    'PaymentSubmissionServiceTest',
    'TransactionExecutionServiceTest',
    'WithdrawalServiceTest',
    'AnvilErc20DepositIntegrationTest',
    'AnvilPaymentLifecycleIntegrationTest',
    'TransactionRuntimePostgresIntegrationTest',
    'WithdrawalPostgresIntegrationTest',
    'AgentEvaluationTest',
    'AgentSafetyGuardTest',
    'AgentToolRegistryTest',
    'SpringAiChatModelAdapterTest',
    'CopilotServiceTest',
    'AgentPostgresPersistenceTest',
    'RealProviderSmokeTest'
) -join ','

Push-Location $projectRoot
try {
    Push-Location (Join-Path $projectRoot 'contracts')
    try {
        & forge build
        if ($LASTEXITCODE -ne 0) { throw 'forge build failed.' }
    } finally {
        Pop-Location
    }

    & $mavenScript '-B' '-pl' 'backend/integration-tests,backend/agent' '-am' `
        "-Dtest=$tests" '-Dsurefire.failIfNoSpecifiedTests=false' 'test'
    if ($LASTEXITCODE -ne 0) {
        throw "Capstone verification failed with exit code $LASTEXITCODE."
    }
} finally {
    Pop-Location
}

Write-Host 'Capstone verification passed.'
