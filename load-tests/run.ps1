[CmdletBinding()]
param(
    [ValidateSet('smoke', 'baseline', 'soak')]
    [string]$Profile = 'smoke',
    [string]$BaseUrl = 'http://host.docker.internal:8080',
    [string]$SummaryFile,
    [string]$K6Image = 'grafana/k6:2.1.0'
)

$ErrorActionPreference = 'Stop'

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Docker is required to run the pinned k6 image.'
}
docker info --format '{{.ServerVersion}}' *> $null
if ($LASTEXITCODE -ne 0) { throw 'The Docker daemon is not reachable.' }

$profiles = @{
    smoke = @{ Duration = '10s'; CreateRate = 1; StatusRate = 2; TimelineRate = 2 }
    baseline = @{ Duration = '60s'; CreateRate = 10; StatusRate = 30; TimelineRate = 30 }
    soak = @{ Duration = '10m'; CreateRate = 2; StatusRate = 6; TimelineRate = 6 }
}
$selected = $profiles[$Profile]

if (-not $SummaryFile) {
    $SummaryFile = "$Profile-$(Get-Date -Format 'yyyyMMdd-HHmmss').json"
}
if ([IO.Path]::GetFileName($SummaryFile) -ne $SummaryFile -or -not $SummaryFile.EndsWith('.json')) {
    throw 'SummaryFile must be a JSON filename without directory components.'
}

$resultsDir = Join-Path $PSScriptRoot 'results'
if (-not (Test-Path $resultsDir)) {
    New-Item -ItemType Directory -Path $resultsDir | Out-Null
}

$mount = "$($PSScriptRoot):/work"
$arguments = @(
    'run', '--rm',
    '-e', "BASE_URL=$BaseUrl",
    '-e', "DURATION=$($selected.Duration)",
    '-e', "CREATE_RATE=$($selected.CreateRate)",
    '-e', "STATUS_RATE=$($selected.StatusRate)",
    '-e', "TIMELINE_RATE=$($selected.TimelineRate)",
    '-v', $mount,
    $K6Image,
    'run',
    '--summary-mode=full',
    '--summary-export', "/work/results/$SummaryFile",
    '/work/sentinelpay-api.js'
)

Write-Host "Running $Profile profile against $BaseUrl with $K6Image"
& docker @arguments
if ($LASTEXITCODE -ne 0) { throw "k6 $Profile profile failed its checks or thresholds." }
Write-Host "Summary written to load-tests/results/$SummaryFile"
