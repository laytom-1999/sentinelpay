[CmdletBinding()]
param(
    [int]$AppPort = 18080,
    [string]$ApiUrl,
    [string]$TempoUrl = 'http://localhost:3200',
    [string]$PrometheusUrl = 'http://localhost:9090',
    [string]$GrafanaUrl = 'http://localhost:3000',
    [switch]$SkipBuild
)

<#
.SYNOPSIS
Builds and runs a local app against an intentionally unreachable RPC endpoint, then verifies the
failure metric and the request trace in Tempo. The signer is generated in memory for this process
and the RPC URL uses the closed local port 1, so this drill cannot broadcast a transaction.
#>

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$infraRoot = $PSScriptRoot
$projectRoot = Split-Path -Parent $infraRoot
$backendRoot = Join-Path $projectRoot 'backend'
$composeFile = Join-Path $infraRoot 'docker-compose.yml'
$mavenScript = Join-Path $projectRoot 'scripts\mvn.ps1'
$jarPath = Join-Path $backendRoot 'app\target\app-0.1.0-SNAPSHOT-exec.jar'
$javaExecutable = 'C:\Dev\Java\jdk-21.0.10\bin\java.exe'
$prometheusTargetPath = Join-Path $infraRoot 'prometheus\targets\observability-drill.json'
$appProcess = $null
$httpClient = [System.Net.Http.HttpClient]::new()
if (-not $ApiUrl) { $ApiUrl = "http://localhost:$AppPort" }

function Wait-HttpOk([string]$Url, [string]$Name, [int]$Attempts = 30) {
    for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
        if ($appProcess -and $appProcess.HasExited) {
            throw "SentinelPay exited before $Name became ready. Inspect $stdoutPath and $stderrPath."
        }
        try {
            $response = Invoke-WebRequest -UseBasicParsing -Uri $Url -TimeoutSec 3
            if ($response.StatusCode -eq 200) { return }
        } catch {
            if ($attempt -eq $Attempts) { throw "$Name did not become ready at $Url. $($_.Exception.Message)" }
        }
        Start-Sleep -Seconds 1
    }
}

function Send-JsonRequest(
    [System.Net.Http.HttpMethod]$Method,
    [string]$Url,
    [string]$BearerToken,
    [string]$Json,
    [string]$IdempotencyKey = $null
) {
    $request = [System.Net.Http.HttpRequestMessage]::new($Method, $Url)
    $request.Headers.Authorization =
        [System.Net.Http.Headers.AuthenticationHeaderValue]::new('Bearer', $BearerToken)
    if ($IdempotencyKey) { $request.Headers.Add('Idempotency-Key', $IdempotencyKey) }
    if ($Json) {
        $request.Content =
            [System.Net.Http.StringContent]::new($Json, [Text.Encoding]::UTF8, 'application/json')
    }
    try {
        $response = $httpClient.SendAsync($request).GetAwaiter().GetResult()
        $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
        $traceId = $null
        try { $traceId = $response.Headers.GetValues('X-Trace-Id') | Select-Object -First 1 } catch { }
        return [pscustomobject]@{
            StatusCode = [int]$response.StatusCode
            Body = $body
            TraceId = $traceId
        }
    } finally {
        $request.Dispose()
    }
}

function Set-ChildEnvironment([hashtable]$Values) {
    $previous = @{}
    foreach ($name in $Values.Keys) {
        $current = Get-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        $previous[$name] = if ($current) { $current.Value } else { $null }
        Set-Item -LiteralPath "Env:$name" -Value $Values[$name]
    }
    return $previous
}

function Restore-Environment([hashtable]$Previous) {
    foreach ($name in $Previous.Keys) {
        if ($null -eq $Previous[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            Set-Item -LiteralPath "Env:$name" -Value $Previous[$name]
        }
    }
}

try {
    & docker compose -f $composeFile up -d tempo prometheus grafana
    if ($LASTEXITCODE -ne 0) { throw 'Could not start the observability containers.' }
    Wait-HttpOk "$TempoUrl/ready" 'Tempo'
    Wait-HttpOk "$PrometheusUrl/-/ready" 'Prometheus'
    Wait-HttpOk "$GrafanaUrl/api/health" 'Grafana'

    if (-not $SkipBuild) {
        Push-Location $backendRoot
        try {
            & $mavenScript -B -pl app -am -DskipTests package
            if ($LASTEXITCODE -ne 0) { throw 'The application package build failed.' }
        } finally {
            Pop-Location
        }
    }

    if (-not (Test-Path -LiteralPath $jarPath)) {
        throw "Executable application jar was not found: $jarPath"
    }
    if (-not (Test-Path -LiteralPath $javaExecutable)) {
        throw "JDK 21 Java executable was not found: $javaExecutable"
    }
    if (@(Get-NetTCPConnection -LocalPort $AppPort -State Listen -ErrorAction SilentlyContinue).Count -gt 0) {
        throw "Port $AppPort is already in use. Choose another -AppPort for this drill."
    }

    $signerBytes = New-Object byte[] 32
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($signerBytes) } finally { $random.Dispose() }
    $ephemeralSigner = '0x' + (($signerBytes | ForEach-Object { $_.ToString('x2') }) -join '')
    $childEnvironment = @{
        SENTINEL_SIGNER_PRIVATE_KEY = $ephemeralSigner
        SENTINELPAY_OTLP_TRACES_ENDPOINT = 'http://localhost:4318/v1/traces'
        SENTINELPAY_TRACING_ENABLED = 'true'
        OTEL_SERVICE_NAME = 'sentinelpay'
    }
    $previousEnvironment = Set-ChildEnvironment $childEnvironment
    $timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $stdoutPath = Join-Path $env:TEMP "sentinelpay-observability-$timestamp.stdout.log"
    $stderrPath = Join-Path $env:TEMP "sentinelpay-observability-$timestamp.stderr.log"
    $appArguments = @(
        '-jar',
        $jarPath,
        '--spring.profiles.active=local',
        "--server.port=$AppPort",
        '--sentinel.chain.rpc-url=http://127.0.0.1:1',
        '--sentinel.chain.chain-id=31337',
        '--sentinel.chain.finality-confirmations=2',
        '--sentinel.chain.payment-router-address=0x1111111111111111111111111111111111111111',
        '--sentinel.chain.mock-usdc-address=0x2222222222222222222222222222222222222222',
        '--sentinel.chain.outgoing-transactions-enabled=true'
    )
    try {
        $appProcess = Start-Process -FilePath $javaExecutable -ArgumentList $appArguments `
            -WorkingDirectory (Split-Path -Parent $jarPath) -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput $stdoutPath -RedirectStandardError $stderrPath
    } finally {
        Restore-Environment $previousEnvironment
    }

    Wait-HttpOk "$ApiUrl/actuator/health" 'SentinelPay' 60
    Wait-HttpOk "$ApiUrl/actuator/health/liveness" 'SentinelPay liveness'
    Wait-HttpOk "$ApiUrl/actuator/health/readiness" 'SentinelPay readiness'
    $actuatorLinks = Invoke-RestMethod -Uri "$ApiUrl/actuator" -Headers @{
        Authorization = 'Bearer sentinelpay-local-admin-token-v1'
    }
    if ($actuatorLinks._links.PSObject.Properties.Name -contains 'env') {
        throw 'The sensitive actuator env endpoint must not be exposed.'
    }
    [IO.File]::WriteAllText(
        $prometheusTargetPath,
        ('[{"targets":["host.docker.internal:' + $AppPort + '"],"labels":{"drill":"rpc-fault"}}]'),
        [Text.UTF8Encoding]::new($false))

    $merchantToken = 'sentinelpay-local-merchant-token-v1'
    $paymentJson = @{
        chainId = 31337
        tokenAddress = '0x2222222222222222222222222222222222222222'
        tokenDecimals = 6
        amountAtomic = '12500000'
        recipient = '0x3333333333333333333333333333333333333333'
    } | ConvertTo-Json -Compress
    $create = Send-JsonRequest ([System.Net.Http.HttpMethod]::Post) "$ApiUrl/api/v1/payments" `
        $merchantToken $paymentJson ("observability-drill-" + [guid]::NewGuid().ToString('N'))
    if ($create.StatusCode -ne 201) { throw "Payment creation returned HTTP $($create.StatusCode): $($create.Body)" }
    $payment = $create.Body | ConvertFrom-Json

    $submit = Send-JsonRequest ([System.Net.Http.HttpMethod]::Post) `
        "$ApiUrl/api/v1/payments/$($payment.id)/submit" $merchantToken $null
    if ($submit.StatusCode -ne 200) { throw "Payment submission returned HTTP $($submit.StatusCode): $($submit.Body)" }
    $submittedPayment = $submit.Body | ConvertFrom-Json
    if ($submittedPayment.status -ne 'SUBMISSION_FAILED') {
        throw "Expected SUBMISSION_FAILED after the RPC fault, got $($submittedPayment.status)."
    }
    if ($submit.TraceId -notmatch '^[0-9a-f]{32}$') {
        throw "The response did not expose an OpenTelemetry trace ID: $($submit.TraceId)"
    }

    $metrics = (Invoke-WebRequest -UseBasicParsing -Uri "$ApiUrl/actuator/prometheus").Content
    if ($metrics -notmatch 'sentinelpay_rpc_failures_total\{[^}]*method="pendingNonce"[^}]*\}\s+1(?:\.0)?') {
        throw 'The pendingNonce RPC failure counter was not incremented.'
    }

    $traceFound = $false
    for ($attempt = 1; $attempt -le 30; $attempt++) {
        $traceResponse = $httpClient.GetAsync("$TempoUrl/api/traces/$($submit.TraceId)").GetAwaiter().GetResult()
        try {
            if ([int]$traceResponse.StatusCode -eq 200) { $traceFound = $true; break }
        } finally {
            $traceResponse.Dispose()
        }
        Start-Sleep -Seconds 1
    }
    if (-not $traceFound) { throw "Tempo did not return trace $($submit.TraceId)." }

    $prometheusUp = $false
    $prometheusQuery =
        "$PrometheusUrl/api/v1/query?query=up%7Bjob%3D%22sentinelpay-observability-drill%22%7D"
    for ($attempt = 1; $attempt -le 30; $attempt++) {
        $query = Invoke-RestMethod -Uri $prometheusQuery
        if ($query.data.result.Count -gt 0 -and $query.data.result[0].value[1] -eq '1') {
            $prometheusUp = $true
            break
        }
        Start-Sleep -Seconds 1
    }
    if (-not $prometheusUp) { throw 'Prometheus did not report the SentinelPay scrape target as up.' }

    Write-Host "Observability drill passed. paymentId=$($payment.id) traceId=$($submit.TraceId)"
    Write-Host "Health probes, sensitive endpoint exclusion, RPC failures, Prometheus scraping, OTLP export, Tempo lookup, and Grafana health are verified."
} finally {
    if ($appProcess -and -not $appProcess.HasExited) {
        Stop-Process -Id $appProcess.Id -Force
        $appProcess.WaitForExit()
    }
    if (Test-Path -LiteralPath $prometheusTargetPath) {
        Remove-Item -LiteralPath $prometheusTargetPath -Force
    }
    $httpClient.Dispose()
}
