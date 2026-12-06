# 一键起三个进程：后端(8080)、前端(5173)、Worker(8100)。日志在 logs\，PID 在 .run\。
# 用法：powershell -ExecutionPolicy Bypass -File scripts\dev-up.ps1 [-SkipFrontend] [-SkipWorker] [-Port 8080]
#
# 前置：
#   - JDK 21 在 PATH（或设 JAVA_HOME）
#   - Maven 在 PATH
#   - echo\.venv 已建好并装了 requirements（见 echo-worker/README.md）
#   - ffmpeg：设 ECHO_FFMPEG_DIR 指向 bin 目录，或用默认路径
param(
    [switch]$SkipBackend,
    [switch]$SkipFrontend,
    [switch]$SkipWorker,
    [int]$Port = 8080
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$logDir = Join-Path $root 'logs'
$runDir = Join-Path $root '.run'
New-Item -ItemType Directory -Force -Path $logDir, $runDir | Out-Null

$ffmpegDir = if ($env:ECHO_FFMPEG_DIR) { $env:ECHO_FFMPEG_DIR } else { 'S:\MSST\MSST_WebUI_1.7.0_v2_cu128\ffmpeg\bin' }
$ffmpeg = Join-Path $ffmpegDir 'ffmpeg.exe'
$ffprobe = Join-Path $ffmpegDir 'ffprobe.exe'
$venvPython = Join-Path $root '.venv\Scripts\python.exe'

function Save-Pid($name, $proc) {
    $proc.Id | Out-File -Encoding ascii (Join-Path $runDir "$name.pid")
    "  $name -> PID $($proc.Id)"
}

function Wait-Http($url, $seconds, $what) {
    for ($i = 0; $i -lt $seconds * 2; $i++) {
        Start-Sleep -Milliseconds 500
        try {
            $resp = Invoke-RestMethod -Uri $url -TimeoutSec 2
            if ($resp.code -eq 0 -or $resp.status -eq 'ok') {
                Write-Host "  $what 就绪: $url"
                return
            }
        } catch { }
    }
    throw "$what 在 $seconds 秒内未就绪，看 logs\ 下的日志"
}

if (-not $SkipBackend) {
    Write-Host '[1/3] 打包并启动后端 ...'
    & mvn -B -q -f echo-server/pom.xml -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw '后端打包失败' }

    $jar = Join-Path $root 'echo-server\echo-web\target\echo-web-0.1.0-SNAPSHOT.jar'
    # echo.job.worker-enabled 默认关，一键启动要显式打开，否则上传完的任务永远 PENDING
    $javaArgs = @(
        '-jar', "`"$jar`"",
        "--server.port=$Port",
        '--echo.job.worker-enabled=true',
        "--echo.asr.ffmpeg=`"$ffmpeg`"",
        "--echo.asr.ffprobe=`"$ffprobe`""
    )
    $p = Start-Process java -ArgumentList $javaArgs `
        -WorkingDirectory $root -PassThru `
        -RedirectStandardOutput (Join-Path $logDir 'backend.log') `
        -RedirectStandardError (Join-Path $logDir 'backend.err.log') `
        -WindowStyle Hidden
    Save-Pid 'backend' $p
    Wait-Http "http://127.0.0.1:$Port/api/ping" 60 '后端'
}

if (-not $SkipFrontend) {
    Write-Host '[2/3] 启动前端 ...'
    $p = Start-Process corepack -ArgumentList 'pnpm', '--dir', 'echo-web-ui', 'dev', '--host', '127.0.0.1', '--port', '5173' `
        -WorkingDirectory $root -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'frontend.log') `
        -RedirectStandardError (Join-Path $logDir 'frontend.err.log')
    Save-Pid 'frontend' $p
    Write-Host '  前端: http://127.0.0.1:5173（首次启动约 1-2 秒）'
}

if (-not $SkipWorker) {
    Write-Host '[3/3] 启动 Worker ...'
    if (-not (Test-Path $venvPython)) {
        Write-Warning "没有找到 $venvPython，跳过 Worker（转写会一直 PENDING）"
    } else {
        # 模型缓存必须放在可写目录；换成官方源就把 ECHO_HF_ENDPOINT 置空
        $env:HF_HOME = Join-Path $root 'data\hf'
        $env:HF_ENDPOINT = if ($env:ECHO_HF_ENDPOINT) { $env:ECHO_HF_ENDPOINT } else { 'https://hf-mirror.com' }
        $env:PYTHONPATH = Join-Path $root 'echo-worker'
        $env:ECHO_ASR_FFMPEG = $ffmpeg
        # 启动就预热模型：有 GPU 时冷启动要 20 秒左右，预热完第一场会议不用等。
        # 设备默认 auto（能加载 CUDA 库就用 GPU，否则 CPU），要强制就设 ECHO_ASR_DEVICE。
        $env:ECHO_ASR_WARMUP = '1'
        $p = Start-Process $venvPython -ArgumentList '-m', 'echo_worker' `
            -WorkingDirectory (Join-Path $root 'echo-worker') -PassThru -WindowStyle Hidden `
            -RedirectStandardOutput (Join-Path $logDir 'worker.log') `
            -RedirectStandardError (Join-Path $logDir 'worker.err.log')
        Save-Pid 'worker' $p
        Wait-Http 'http://127.0.0.1:8100/health' 120 'Worker（首次要下载模型，可能慢）'
    }
}

Write-Host ''
Write-Host '全部启动完成。停止：powershell -ExecutionPolicy Bypass -File scripts\dev-down.ps1'
