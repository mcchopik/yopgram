param(
    [ValidateSet('Release', 'Debug')]
    [string] $Configuration = 'Release',
    [switch] $Program,
    [switch] $Installer,
    [ValidateSet('x64', 'x86', 'arm64')]
    [string] $Architecture = 'x64',
    [ValidateRange(1, 16)]
    [int] $Parallel = 2
)
$ErrorActionPreference = 'Stop'
$repo = $PSScriptRoot
if (!$Program -and !$Installer) { $Program = $true }
if ($Program) {
    & (Join-Path $repo 'Configure-Yopgram.ps1') -Architecture $Architecture
    & python (Join-Path $repo '.agents/skills/process-inbox/scripts/workspace.py') build-wait
    if ($LASTEXITCODE -ne 0) { throw 'Build reservation check failed.' }
    & cmake --build (Join-Path $repo 'out') --config $Configuration --target Telegram --parallel $Parallel
    if ($LASTEXITCODE -ne 0) { throw "Yopgram build failed: $LASTEXITCODE" }
    $exe = Join-Path $repo "out/$Configuration/Telegram.exe"
    if (!(Test-Path -LiteralPath $exe)) { throw 'Build finished without Telegram.exe.' }
    Write-Host "Built Yopgram Desktop: $exe"
}
if ($Installer) {
    $buildDir = Join-Path $repo "out/$Configuration"
    if (!(Test-Path (Join-Path $buildDir 'Telegram.exe'))) {
        throw 'Build the program first with -Program.'
    }
    $iscc = Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6/ISCC.exe'
    if (!(Test-Path $iscc)) { throw 'Install Inno Setup 6 first.' }
    $outputDir = Join-Path $repo 'packaging/output'
    New-Item -ItemType Directory -Path $outputDir -Force | Out-Null
    & $iscc "/DBuildDir=$buildDir" "/DOutputDir=$outputDir" (Join-Path $repo 'packaging/windows/yopgram.iss')
    if ($LASTEXITCODE -ne 0) { throw "Installer build failed: $LASTEXITCODE" }
    Write-Host "Installer saved to: $outputDir"
}
