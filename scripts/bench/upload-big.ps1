# M1 大文件压测：生成 N MB 文件 → 300MB 堆的 JVM 上传 → 读堆峰值 → 清理
# 用法: pwsh -File scripts/bench/upload-big.ps1 [-SizeMB 2048] [-Port 18081]
param(
    [int]$SizeMB = 2048,
    [int]$Port = 18081,
    [int]$XmxMb = 300
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$work = Join-Path $root '.run\bench'
New-Item -ItemType Directory -Force -Path $work | Out-Null

$env:JAVA_HOME = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'S:\Minecraft\jdk-21.0.7' }
$java = Join-Path $env:JAVA_HOME 'bin\java.exe'
$jar = Join-Path $root 'echo-server\echo-web\target\echo-web-0.1.0-SNAPSHOT.jar'
$file = Join-Path $work "bench-$SizeMB.bin"

if (-not (Test-Path $file)) {
    Write-Host "生成 $SizeMB MB 测试文件…"
    & fsutil file createnew $file ([int64]$SizeMB * 1MB) | Out-Null
}
Write-Host ("文件大小: {0:N0} MB" -f ((Get-Item $file).Length / 1MB))

Write-Host "启动 JVM（-Xmx${XmxMb}m）…"
$javaArgs = @("-Xmx${XmxMb}m", '-XX:+ExitOnOutOfMemoryError', '-jar', $jar, "--server.port=$Port")
$proc = Start-Process -FilePath $java -ArgumentList $javaArgs -WorkingDirectory $work `
    -RedirectStandardOutput (Join-Path $work 'bench.out.log') `
    -RedirectStandardError (Join-Path $work 'bench.err.log') -PassThru
try {
    $ready = $false
    for ($i = 0; $i -lt 120; $i++) {
        Start-Sleep -Milliseconds 500
        try {
            if ((Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/ping" -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200) {
                $ready = $true; break
            }
        } catch { }
    }
    if (-not $ready) { throw '服务未就绪，查看 .run/bench/bench.out.log' }

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    & py -3.12 (Join-Path $root 'scripts\bench\upload_stream.py') "http://127.0.0.1:$Port" $file
    if ($LASTEXITCODE -ne 0) { throw "上传失败，exit=$LASTEXITCODE" }
    $sw.Stop()

    # jcmd 读一次 GC 后的堆使用量
    $heap = & (Join-Path $env:JAVA_HOME 'bin\jcmd.exe') $proc.Id GC.heap_info 2>&1 | Out-String
    Write-Host "---- GC.heap_info ----"
    Write-Host $heap

    $match = [regex]::Match($heap, 'used\s+(\d+)K')
    if ($match.Success) {
        $usedMb = [math]::Round([int64]$match.Groups[1].Value / 1024, 1)
        Write-Host ("堆使用: {0} MB / 上限 {1} MB" -f $usedMb, $XmxMb)
        if ($usedMb -gt $XmxMb) { throw '堆使用超过上限' }
    }
    Write-Host ("总耗时 {0:N1}s，文件 {1} MB" -f $sw.Elapsed.TotalSeconds, $SizeMB)
    Write-Host 'BENCH OK'
}
finally {
    if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force }
    Remove-Item $file -ErrorAction SilentlyContinue
}
