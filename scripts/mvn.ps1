[CmdletBinding()]
param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]] $MavenArguments
)

$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$mavenWrapper = Join-Path $projectRoot 'mvnw.cmd'
$javaHomeCandidates = @()

if ($env:JAVA_HOME) {
    $javaHomeCandidates += $env:JAVA_HOME
}
$javaHomeCandidates += 'C:\Dev\Java\jdk-21.0.10'

$pathJava = Get-Command java -ErrorAction SilentlyContinue
if ($pathJava) {
    $javaHomeCandidates += Split-Path -Parent (Split-Path -Parent $pathJava.Source)
}

$projectJavaHome = $null
foreach ($candidate in ($javaHomeCandidates | Select-Object -Unique)) {
    $candidateJava = Join-Path $candidate 'bin\java.exe'
    if (-not (Test-Path -LiteralPath $candidateJava)) {
        continue
    }
    $versionProbe = [System.Diagnostics.ProcessStartInfo]::new()
    $versionProbe.FileName = $candidateJava
    $versionProbe.Arguments = '-version'
    $versionProbe.UseShellExecute = $false
    $versionProbe.CreateNoWindow = $true
    $versionProbe.RedirectStandardOutput = $true
    $versionProbe.RedirectStandardError = $true
    $versionProcess = [System.Diagnostics.Process]::Start($versionProbe)
    $versionOutput = $versionProcess.StandardOutput.ReadToEnd() + $versionProcess.StandardError.ReadToEnd()
    $versionProcess.WaitForExit()
    if ($versionOutput -match 'version\s+"21(?:\.|"|\s)') {
        $projectJavaHome = (Resolve-Path -LiteralPath $candidate).Path
        break
    }
}

if (-not $projectJavaHome) {
    throw 'SentinelPay requires JDK 21. Set JAVA_HOME to a JDK 21 installation and retry.'
}

if (-not (Test-Path -LiteralPath $mavenWrapper)) {
    throw "Maven Wrapper was not found: $mavenWrapper"
}

# Process-scoped only: does not change the user's global JAVA_HOME or PATH.
$env:JAVA_HOME = $projectJavaHome
$env:Path = "$projectJavaHome\bin;$env:Path"

& $mavenWrapper @MavenArguments
exit $LASTEXITCODE
