param(
    [ValidateSet('x64', 'x86', 'arm64')]
    [string] $Architecture = 'x64'
)
$ErrorActionPreference = 'Stop'
$repo = $PSScriptRoot
$localFile = Join-Path $repo '.yopgram-build.env'
$values = @{}
if (Test-Path -LiteralPath $localFile) {
    foreach ($line in [IO.File]::ReadAllLines($localFile)) {
        if ($line -match '^(TDESKTOP_API_ID|TDESKTOP_API_HASH)=(.+)$') {
            $values[$Matches[1]] = $Matches[2].Trim()
        }
    }
}
foreach ($name in @('TDESKTOP_API_ID', 'TDESKTOP_API_HASH')) {
    $value = [Environment]::GetEnvironmentVariable($name)
    if ($value) { $values[$name] = $value }
}
if ($values['TDESKTOP_API_ID'] -notmatch '^[1-9][0-9]*$' -or
    $values['TDESKTOP_API_HASH'] -notmatch '^[a-fA-F0-9]{32}$') {
    throw 'Set TDESKTOP_API_ID and TDESKTOP_API_HASH in the environment or .yopgram-build.env.'
}
if (-not (Get-Command cl.exe -ErrorAction SilentlyContinue)) {
    throw 'Run in the Visual Studio Native Tools environment described in docs/building-win.md.'
}
$expected = @{ x64 = 'x64'; x86 = 'x86'; arm64 = 'arm64' }[$Architecture]
if ($env:VSCMD_ARG_TGT_ARCH -and $env:VSCMD_ARG_TGT_ARCH -ne $expected) {
    throw "Wrong Visual Studio target architecture: expected $expected."
}
$argsForConfigure = @()
if ($Architecture -eq 'x64') { $argsForConfigure += 'x64' }
if ($Architecture -eq 'arm64') { $argsForConfigure += @('arm', '-T', "version=$env:VCToolsVersion") }
$argsForConfigure += @('-D', "TDESKTOP_API_ID=$($values['TDESKTOP_API_ID'])",
    '-D', "TDESKTOP_API_HASH=$($values['TDESKTOP_API_HASH'])",
    '-D', 'DESKTOP_APP_DISABLE_AUTOUPDATE=ON',
    '-D', 'DESKTOP_APP_ENABLE_LTO=OFF')
& python (Join-Path $repo '.agents/skills/process-inbox/scripts/workspace.py') build-wait
if ($LASTEXITCODE -ne 0) { throw 'Build reservation check failed.' }
Push-Location (Join-Path $repo 'Telegram')
try {
    & .\configure.bat @argsForConfigure
    if ($LASTEXITCODE -ne 0) { throw "Configure failed: $LASTEXITCODE" }
} finally {
    Pop-Location
}
# Configuration only. No C++ build is launched by this script.
