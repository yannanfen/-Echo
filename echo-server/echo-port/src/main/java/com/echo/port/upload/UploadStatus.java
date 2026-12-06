package com.echo.port.upload;

/** init 的三种结果。 */
public enum UploadStatus {
    /** 全新会话，从头传 */
    NEW,
    /** 有未完成的会话，接着传 */
    RESUMABLE,
    /** 内容已在库里，直接给 assetId，不用传 */
    DEDUP
}