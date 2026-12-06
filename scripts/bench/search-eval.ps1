# 检索评测（T6.13）：50 条查询 + 10 万切片压测，结果写到 echo\docs\eval\report.md
#
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File scripts\bench\search-eval.ps1

$ErrorActionPreference = 'Stop'
$mvn = 'S:\maven\apache-maven-3.9.16\bin\mvn.cmd'
$server = Join-Path $PSScriptRoot '..\..\echo-server'

Push-Location $server
try {
    & $mvn -B -o test "-Dtest=SearchEvalReportTest" "-Decho.eval=true" "-Dsurefire.failIfNoSpecifiedTests=false"
    if ($LASTEXITCODE -ne 0) {
        throw "检索评测失败（exit $LASTEXITCODE）"
    }
    Write-Host '报告：echo\docs\eval\report.md'
} finally {
    Pop-Location
}
