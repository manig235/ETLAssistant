<#
.SYNOPSIS
ym-maintain Windows QA: worktree에서 빌드한 앱을 임시 프로필로 띄워 대기시키며 메모리를 재고, 데이터 폴더를 남긴다.

.DESCRIPTION
- 사용자 설치본과 %LOCALAPPDATA%\YoungMini를 쓰지 않는다. 데이터 폴더는 매번 새 임시 폴더다.
- -SeedDir를 주면 그 안의 파일(예: agenda.json)을 앱 시작 전에 데이터 폴더로 복사한다. 실제 토큰·개인 정보를 넣지 않는다.
- 1분마다 Electron 메인과 백엔드 JVM의 전용 메모리(MB)를 <Out>\memory.csv에 쓴다.
- 1분 뒤 데이터 폴더 맨 위의 JSON 기록(agenda.json 등)만 <Out>\data-after-1min\로 복사한다(시작 직후 정리 결과 확인용). shell\·secrets\는 복사하지 않는다.
- 끝나면 앱 프로세스를 모두 끄고 런타임 연결(junction)을 지운다. 화면 캡처는 하지 않는다.

먼저 worktree에서 verification.md "Windows QA 준비"를 마쳐야 한다(desktop/ui/dist, electron.exe, desktop/build/windows-stage/lib).

.EXAMPLE
pwsh -File windows-qa-run.ps1 -Worktree C:\...\ETL-wt-idle-memory-17 -Jdk C:\...\jdk-17.0.21.1+2 -Out C:\...\scratchpad\qa17 -Minutes 30 -SeedDir C:\...\seed
#>
param(
    [Parameter(Mandatory)] [string] $Worktree,
    [Parameter(Mandatory)] [string] $Jdk,
    [Parameter(Mandatory)] [string] $Out,
    [ValidateRange(1, 240)] [int] $Minutes = 20,
    [string] $SeedDir
)
$ErrorActionPreference = 'Stop'

$ui = Join-Path $Worktree 'desktop\ui'
$electron = Join-Path $ui 'node_modules\electron\dist\electron.exe'
$lib = Join-Path $Worktree 'desktop\build\windows-stage\lib'
foreach ($need in @((Join-Path $ui 'dist\index.html'), $electron, (Join-Path $Jdk 'bin\java.exe'))) {
    if (-not (Test-Path -LiteralPath $need -PathType Leaf)) { throw "준비가 안 됐어요(verification.md 'Windows QA 준비'): $need" }
}
if (-not (Get-ChildItem -LiteralPath $lib -Filter *.jar -ErrorAction SilentlyContinue)) { throw "백엔드 jar가 없어요. stageWindows를 먼저 돌리세요: $lib" }

New-Item -ItemType Directory -Force $Out | Out-Null
$runtime = Join-Path $Out 'runtime'
if (Test-Path -LiteralPath $runtime) { throw "이미 런타임 폴더가 있어요. 다른 QA가 쓰는 중인지 확인하세요: $runtime" }
New-Item -ItemType Directory $runtime | Out-Null
New-Item -ItemType Junction -Path (Join-Path $runtime 'jre') -Target $Jdk | Out-Null
New-Item -ItemType Junction -Path (Join-Path $runtime 'lib') -Target $lib | Out-Null

$data = Join-Path ([IO.Path]::GetTempPath()) ('youngmini-ux-qa-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory $data | Out-Null
if ($SeedDir) { Copy-Item -Path (Join-Path $SeedDir '*') -Destination $data -Recurse }

$si = [System.Diagnostics.ProcessStartInfo]::new()
$si.UseShellExecute = $false
$si.FileName = $electron
$si.ArgumentList.Add($ui)
$si.WorkingDirectory = $ui
$si.Environment['YOUNGMIN_DESKTOP_HOME'] = $runtime
$si.Environment['YOUNGMIN_DATA_HOME'] = $data
[void]$si.Environment.Remove('YOUNGMIN_CODEX')

$csv = Join-Path $Out 'memory.csv'
'minute,electron_main_private_mb,java_private_mb' | Set-Content $csv
$proc = $null
try {
    $proc = [System.Diagnostics.Process]::Start($si)
    for ($m = 0; $m -le $Minutes; $m++) {
        $proc.Refresh()
        if ($proc.HasExited) { "$m,exited(code $($proc.ExitCode))," | Add-Content $csv; break }
        $java = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like "*$data*" } | Select-Object -First 1
        $javaMb = if ($java) { [math]::Round((Get-Process -Id $java.ProcessId).PrivateMemorySize64 / 1MB, 1) } else { '' }
        "$m,$([math]::Round($proc.PrivateMemorySize64 / 1MB, 1)),$javaMb" | Add-Content $csv
        if ($m -eq 1) {
            # 맨 위 JSON 기록만(agenda.json 등). shell\(Chromium, 잠긴 파일)과 secrets\는 복사하지 않는다.
            $snap = New-Item -ItemType Directory -Force (Join-Path $Out 'data-after-1min')
            Get-ChildItem -LiteralPath $data -Filter *.json -File | ForEach-Object {
                try { Copy-Item -LiteralPath $_.FullName -Destination $snap } catch { Write-Warning "복사하지 못했어요: $($_.Exception.Message)" }
            }
        }
        if ($m -lt $Minutes) { Start-Sleep -Seconds 60 }
    }
} finally {
    if ($proc) {
        Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -like "*$data*" -or $_.ProcessId -eq $proc.Id -or $_.ParentProcessId -eq $proc.Id } |
            ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    }
    # junction은 폴더 자체만 지운다(대상 내용은 건드리지 않음).
    foreach ($j in 'jre', 'lib') { $p = Join-Path $runtime $j; if (Test-Path -LiteralPath $p) { [IO.Directory]::Delete($p) } }
    [IO.Directory]::Delete($runtime)
    [pscustomobject]@{ dataHome = $data; csv = $csv; minutes = $Minutes } | ConvertTo-Json -Compress
}
