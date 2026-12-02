[CmdletBinding(DefaultParameterSetName = 'Packaged')]
param(
    [Parameter(Mandatory, ParameterSetName = 'Packaged')]
    [string] $PackagedExe,

    [Parameter(Mandatory, ParameterSetName = 'Development')]
    [string] $ElectronExe,

    [Parameter(Mandatory, ParameterSetName = 'Development')]
    [string] $AppDir,

    [Parameter(Mandatory, ParameterSetName = 'Development')]
    [string] $RuntimeHome
)

$ErrorActionPreference = 'Stop'
if (-not [OperatingSystem]::IsWindows()) {
    throw '이 실행 스크립트는 Windows PowerShell 7 환경에서 사용합니다.'
}

function Resolve-QaFile([string] $Path) {
    $item = Get-Item -LiteralPath $Path
    if ($item.PSIsContainer) { throw "파일 경로를 지정하세요. $Path" }
    return $item.FullName
}

function Resolve-QaDirectory([string] $Path) {
    $item = Get-Item -LiteralPath $Path
    if (-not $item.PSIsContainer) { throw "폴더 경로를 지정하세요. $Path" }
    return $item.FullName
}

$startInfo = [System.Diagnostics.ProcessStartInfo]::new()
$startInfo.UseShellExecute = $false
if ($PSCmdlet.ParameterSetName -eq 'Development') {
    $startInfo.FileName = Resolve-QaFile $ElectronExe
    $sourceDir = Resolve-QaDirectory $AppDir
    $runtimeDir = Resolve-QaDirectory $RuntimeHome
    [void](Resolve-QaFile (Join-Path $sourceDir 'dist/index.html'))
    [void](Resolve-QaFile (Join-Path $runtimeDir 'jre/bin/java.exe'))
    [void](Resolve-QaDirectory (Join-Path $runtimeDir 'lib'))
    $startInfo.ArgumentList.Add($sourceDir)
    $startInfo.WorkingDirectory = $sourceDir
    $startInfo.Environment['YOUNGMIN_DESKTOP_HOME'] = $runtimeDir
} else {
    $startInfo.FileName = Resolve-QaFile $PackagedExe
    $startInfo.WorkingDirectory = Split-Path -Parent $startInfo.FileName
    [void]$startInfo.Environment.Remove('YOUNGMIN_DESKTOP_HOME')
}
[void]$startInfo.Environment.Remove('YOUNGMIN_CODEX')

$dataHome = Join-Path ([IO.Path]::GetTempPath()) ('youngmini-ux-qa-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $dataHome | Out-Null
$startInfo.Environment['YOUNGMIN_DATA_HOME'] = $dataHome
$process = [System.Diagnostics.Process]::Start($startInfo)

[pscustomobject] @{
    pid = $process.Id
    executable = $startInfo.FileName
    dataHome = $dataHome
    kind = $PSCmdlet.ParameterSetName
} | ConvertTo-Json -Compress
