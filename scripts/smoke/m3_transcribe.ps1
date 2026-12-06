# 端到端冒烟：上传一段 wav → 等转写 → 打印会议与逐句文本。
# 前置：Java 服务在 8080（echo.job.worker-enabled=true），Python worker 在 8100。
param(
    [Parameter(Mandatory = $true)][string]$AudioPath,
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [int]$TimeoutSec = 600
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path $AudioPath)) { throw "找不到音频：$AudioPath" }

$file = Get-Item $AudioPath
$sha = (Get-FileHash -Algorithm SHA256 -Path $file.FullName).Hash.ToLower()
$size = $file.Length
$chunkSize = 5MB
$total = [math]::Ceiling($size / $chunkSize)

$init = @{ filename = $file.Name; size = $size; sha256 = $sha; chunkSize = $chunkSize } | ConvertTo-Json
$r = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/uploads" -ContentType 'application/json' -Body $init
if ($r.code -ne 0) { throw "init 失败：$($r.message)" }
$init = $r.data
Write-Host "init: session=$($init.sessionId) status=$($init.status) chunks=$($init.totalChunks) missing=$($init.missing -join ',')"

$bytes = [System.IO.File]::ReadAllBytes($file.FullName)
$tmp = Join-Path $PSScriptRoot (".tmp-" + [guid]::NewGuid())
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
try {
    foreach ($i in @($init.missing)) {
        if ($null -eq $i) { continue }
        $start = [int]$i * $init.chunkSize
        $len = [math]::Min([int]$init.chunkSize, [int]($bytes.Length - $start))
        $part = Join-Path $tmp "p$i.bin"
        [System.IO.File]::WriteAllBytes($part, $bytes[$start..($start + $len - 1)])
        $resp = curl.exe -s -X PUT --data-binary "@$part" -H 'Content-Type: application/octet-stream' `
            "$BaseUrl/api/uploads/$($init.sessionId)/chunks/$i"
        $code = ($resp | ConvertFrom-Json).code
        if ($code -ne 0) { throw "第 $i 片上传失败：$resp" }
    }
    $done = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/uploads/$($init.sessionId)/complete" -ContentType 'application/json' -Body '{}'
    if ($done.code -ne 0) { throw "合并失败：$($done.message)" }
    Write-Host "complete: assetId=$($done.data.assetId) dedup=$($done.data.dedup)"
}
finally {
    Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}

$deadline = (Get-Date).AddSeconds($TimeoutSec)
$meeting = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $list = Invoke-RestMethod -Uri "$BaseUrl/api/meetings?limit=5"
    $candidate = $list.data | Where-Object { $_.meeting.assetId -eq $done.data.assetId } | Select-Object -First 1
    if ($candidate) {
        $meeting = $candidate
        Write-Host "meeting: $($meeting.meeting.id) status=$($meeting.meeting.status) segments=$($meeting.segmentCount)"
        # 转写完是 TRANSCRIBED；笔记任务跑完会变成 DONE，两个都算成功
        if ($meeting.meeting.status -in @('TRANSCRIBED','DONE') -and $meeting.segmentCount -gt 0) { break }
        if ($meeting.meeting.status -eq 'FAILED') { throw '转写失败，查 logs/echo.log' }
    }
}
if (-not $meeting) { throw "超时：$TimeoutSec 秒内没有会议记录" }

$tr = Invoke-RestMethod -Uri "$BaseUrl/api/meetings/$($meeting.meeting.id)/transcript"
Write-Host "--- 逐句 ---"
foreach ($s in $tr.data.segments) {
    $t0 = [TimeSpan]::FromMilliseconds($s.startMs).ToString('mm\:ss')
    Write-Host ("[{0}] {1}  {2}" -f $t0, $s.speaker, $s.text)
}
$speakers = ($tr.data.segments | Where-Object { $_.speaker } | Select-Object -ExpandProperty speaker -Unique) -join ","
Write-Host "--- 共 $($tr.data.segments.Count) 句，说话人：$speakers ---"