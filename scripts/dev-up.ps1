# 一键起三个进程：后端(8080)、前端(5173)、Worker。日志在 logs\，PID 在 .run\。
# 用法：powershell -ExecutionPolicy Bypass -File scripts\dev-up.ps1 [-SkipFrontend] [-SkipWorker]
param(
    [switch]$SkipBackend,
    [switch]$SkipFrontend,
    [switch]$SkipWorker
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$logDir = Join-Path $root 'logs'
$runDir = Join-Path $root '.run'
New-Item -ItemType Directory -Force -Path $logDir, $runDir | Out-Null

function Save-Pid($name, $proc) {
    $proc.Id | Out-File -Encoding ascii (Join-Path $runDir "$name.pid")
    "  $name -> PID $($proc.Id)"
}

if (-not $SkipBackend) {
    Write-Host '[1/3] 打包并启动后端 ...'
    & mvn -B -q -f echo-server/pom.xml -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "后端打包失败" }
    $jar = Join-Path $root 'echo-server\echo-web\target\echo-web-0.1.0-SNAPSHOT.jar'
    $p = Start-Process java -ArgumentList '-jar', "`"$jar`"" `
        -WorkingDirectory $root -PassThru `
        -RedirectStandardOutput (Join-Path $logDir 'backend.log') `
        -RedirectStandardError (Join-Path $logDir 'backend.err.log') `
        -WindowStyle Hidden
    Save-Pid 'backend' $p
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Milliseconds 500
        try {
            $resp = Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/ping' -TimeoutSec 2
            if ($resp.code -eq 0) { Write-Host '  后端就绪: http://127.0.0.1:8080/api/ping'; break }
        } catch { }
        if ($i -eq 59) { throw "后端 30 秒内未就绪，看 logs\backend.log" }
    }
}

if (-not $SkipFrontend) {
    Write-Host '[2/3] 启动前端 ...'
    $p = Start-Process corepack -ArgumentList 'pnpm', '--dir', 'echo-web-ui', 'dev', '--host', '127.0.0.1', '--port', '5173' `
        -WorkingDirectory $root -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'frontend.log') `
        -RedirectStandardError (Join-Path $logDir 'frontend.err.log')
    Save-Pid 'frontend' $p
    Write-Host '  前端: http://127.0.0.1:5173'
}

if (-not $SkipWorker) {
    Write-Host '[3/3] 启动 Worker ...'
    $p = Start-Process py -ArgumentList '-3.12', '-m', 'echo_worker' `
        -WorkingDirectory (Join-Path $root 'echo-worker') -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir 'worker.log') `
        -RedirectStandardError (Join-Path $logDir 'worker.err.log')
    Save-Pid 'worker' $p
}

Write-Host ''
Write-Host '全部启动完成。停止：powershell -ExecutionPolicy Bypass -File scripts\dev-down.ps1'