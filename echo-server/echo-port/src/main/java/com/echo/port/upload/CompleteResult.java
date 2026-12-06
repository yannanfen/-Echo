package com.echo.port.upload;

/** complete 的结果：assetId 用于后续转写；dedup 表示这次是秒传命中。 */
public record CompleteResult(String assetId, String sha256, long size, boolean dedup) {
}