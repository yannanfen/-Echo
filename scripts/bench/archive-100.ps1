<#
.SYNOPSIS
  M5 归档压测：100 场会议归档，检查无重名冲突、无丢文件、总耗时 < 30 秒。

.DESCRIPTION
  真正的归档逻辑在 ArchiveBatchTest 里跑（真实 SQLite 之外的 DAO 用内存实现，文件系统是真的临时目录）。
  这个脚本只负责：跑测试 → 把耗时、文件数打出来 → 失败时退出码非 0。
#>
param(
    [string]$Maven = 'S:\maven\apache-maven-3.9.16\bin\mvn.cmd'
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Push-Location (Join-Path $repo 'echo-server')
try {
    & $Maven -B -o test '-Dtest=ArchiveBatchTest' '-Dsurefire.failIfNoSpecifiedTests=false' 2>&1 |
        Tee-Object -Variable output | Out-Host
    if ($LASTEXITCODE -ne 0) {
        Write-Error "归档压测失败，退出码 $LASTEXITCODE"
    }
    $line = $output | Select-String -Pattern '\[bench\]' | Select-Object -First 1
    if (-not $line) {
        Write-Warning '没有捕获到 [bench] 行，确认 surefire 是否过滤了 System.out'
    } else {
        Write-Host $line.Line -ForegroundColor Green
    }
    Write-Host 'ARCHIVE BENCH OK' -ForegroundColor Green
}
finally {
    Pop-Location
}
