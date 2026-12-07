param(
    [ValidateSet('x64', 'x86', 'arm64')]
    [string] $Architecture = 'x64',
    [ValidateRange(1, 16)]
    [int] $Parallel = 2
)
$ErrorActionPreference = 'Stop'
$repo = $PSScriptRoot
& (Join-Path $repo 'Configure-Yopgram.ps1') -Architecture $Architecture
& python (Join-Path $repo '.agents/skills/process-inbox/scripts/workspace.py') build-wait
if ($LASTEXITCODE -ne 0) { throw 'Build reservation check failed.' }
& cmake --build (Join-Path $repo 'out') --config Debug --target Telegram --parallel $Parallel
if ($LASTEXITCODE -ne 0) { throw "Yopgram build failed: $LASTEXITCODE" }
$exe = Join-Path $repo 'out/Debug/Telegram.exe'
if (!(Test-Path -LiteralPath $exe)) { throw 'Build finished without Telegram.exe.' }
Write-Host "Built Yopgram Desktop: $exe"
