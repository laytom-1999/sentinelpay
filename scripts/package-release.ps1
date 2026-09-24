[CmdletBinding()]
param(
    [string]$Ref = 'HEAD',
    [string]$OutputPath
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot

Push-Location $projectRoot
try {
    $commit = (& git rev-parse --verify "$Ref^{commit}").Trim()
    if ($LASTEXITCODE -ne 0 -or -not $commit) {
        throw "Git ref '$Ref' does not resolve to a commit."
    }

    if (-not $OutputPath) {
        $OutputPath = Join-Path $projectRoot "artifacts/sentinelpay-$($commit.Substring(0, 12)).zip"
    } elseif (-not [System.IO.Path]::IsPathRooted($OutputPath)) {
        $OutputPath = Join-Path $projectRoot $OutputPath
    }
    $archivePath = [System.IO.Path]::GetFullPath($OutputPath)
    if ([System.IO.Path]::GetExtension($archivePath) -ne '.zip') {
        throw 'OutputPath must end in .zip.'
    }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $archivePath) | Out-Null

    & git archive --format=zip "--output=$archivePath" $commit
    if ($LASTEXITCODE -ne 0) {
        throw "git archive failed with exit code $LASTEXITCODE."
    }

    $systemTemp = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
    $inspectionDir = Join-Path $systemTemp "sentinelpay-release-$([guid]::NewGuid().ToString('N'))"
    New-Item -ItemType Directory -Path $inspectionDir | Out-Null
    try {
        Expand-Archive -LiteralPath $archivePath -DestinationPath $inspectionDir
        $files = Get-ChildItem -LiteralPath $inspectionDir -Recurse -File
        $violations = [System.Collections.Generic.List[string]]::new()
        $textExtensions = @(
            '.cmd', '.example', '.java', '.js', '.json', '.md', '.mjs', '.properties',
            '.ps1', '.sol', '.sql', '.toml', '.ts', '.tsx', '.xml', '.yaml', '.yml'
        )
        $secretPatterns = @(
            '(?<![A-Za-z0-9])sk-(?:proj-)?[A-Za-z0-9_-]{20,}',
            '(?<![A-Za-z0-9])gh[pousr]_[A-Za-z0-9]{20,}',
            '(?<![A-Za-z0-9])AKIA[0-9A-Z]{16}',
            '(?<![A-Za-z0-9])AIza[0-9A-Za-z_-]{20,}',
            '(?<![A-Za-z0-9])xox[baprs]-[A-Za-z0-9-]{20,}',
            '-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----'
        )

        foreach ($file in $files) {
            $inspectionPrefix = $inspectionDir + [System.IO.Path]::DirectorySeparatorChar
            if (-not $file.FullName.StartsWith($inspectionPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
                throw "Archive entry escaped the inspection directory: $($file.FullName)"
            }
            $relative = $file.FullName.Substring($inspectionPrefix.Length).Replace('\', '/')
            $isEnvironmentExample = $relative.EndsWith('.env.example', [System.StringComparison]::OrdinalIgnoreCase)
            $isProfileExample = $relative.EndsWith('.yml.example', [System.StringComparison]::OrdinalIgnoreCase)
            if ($relative -match '(^|/)(target|node_modules|\.next|dist|out|cache|broadcast|coverage|\.data|secrets)(/|$)' -or
                (($relative -match '(^|/)\.env($|\.)') -and -not $isEnvironmentExample) -or
                (($relative -match '(^|/)application-(local|testnet)\.yml$') -and -not $isProfileExample) -or
                $relative -match '\.(pem|key|log)$') {
                $violations.Add("forbidden path: $relative")
                continue
            }

            if ($textExtensions -contains $file.Extension.ToLowerInvariant()) {
                $content = [System.IO.File]::ReadAllText($file.FullName)
                foreach ($pattern in $secretPatterns) {
                    if ($content -match $pattern) {
                        $violations.Add("high-confidence secret pattern: $relative")
                        break
                    }
                }
            }
        }

        if ($violations.Count -gt 0) {
            throw "Release inspection failed:`n$($violations -join "`n")"
        }

        $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $archivePath).Hash.ToLowerInvariant()
        Set-Content -Encoding ascii -LiteralPath "$archivePath.sha256" -Value "$hash  $([System.IO.Path]::GetFileName($archivePath))"
        Write-Host "Release archive : $archivePath"
        Write-Host "Source commit   : $commit"
        Write-Host "Tracked files   : $($files.Count)"
        Write-Host "SHA-256         : $hash"
    } finally {
        $resolvedInspectionDir = [System.IO.Path]::GetFullPath($inspectionDir)
        if ($resolvedInspectionDir.StartsWith($systemTemp, [System.StringComparison]::OrdinalIgnoreCase)) {
            Remove-Item -LiteralPath $resolvedInspectionDir -Recurse -Force
        } else {
            throw "Refusing to remove unexpected inspection path '$resolvedInspectionDir'."
        }
    }
} finally {
    Pop-Location
}
