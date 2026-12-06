# 停掉 dev-up.ps1 拉起的进程。
$root = Split-Path -Parent $PSScriptRoot
$runDir = Join-Path $root '.run'
if (-not (Test-Path $runDir)) { Write-Host '没有运行中的进程'; exit 0 }

Get-ChildItem $runDir -Filter '*.pid' | ForEach-Object {
    $name = $_.BaseName
    $procId = Get-Content $_.FullName
    try {
        Stop-Process -Id $procId -Force -ErrorAction Stop
        Write-Host "  已停止 $name (PID $procId)"
    } catch {
        Write-Host "  $name (PID $procId) 已不在运行"
    }
    Remove-Item $_.FullName -Force
}