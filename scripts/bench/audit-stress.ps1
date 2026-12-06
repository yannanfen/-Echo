# 审计写入压力测试（T8.9）
#
# 用法：
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\bench\audit-stress.ps1
#
# 结果写到 echo\docs\eval\audit-bench.md。

$ErrorActionPreference = 'Stop'
$mvn = 'S:\maven\apache-maven-3.9.16\bin\mvn.cmd'
$server = Join-Path $PSScriptRoot '..\..\echo-server'

Push-Location $server
try {
    & $mvn -B -o test "-Dtest=AuditStressReportTest" "-Decho.bench=true" "-Dsurefire.failIfNoSpecifiedTests=false"
    if ($LASTEXITCODE -ne 0) {
        throw "审计压测失败（exit $LASTEXITCODE）"
    }
    Write-Host '报告：echo\docs\eval\audit-bench.md'
} finally {
    Pop-Location
}
