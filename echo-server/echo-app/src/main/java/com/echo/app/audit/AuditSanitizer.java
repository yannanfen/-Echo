package com.echo.app.audit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 审计脱敏：入库存"指纹 + 长度"，不存内容。
 *
 * 指纹用 SHA-256 前 16 个十六进制字符：同一次请求重复出现能对上，
 * 但拿着指纹反推不出原文（至少不比对 10 万条候选更快）。
 */
public class AuditSanitizer {

    private static final int FINGERPRINT_CHARS = 16;

    public String fingerprint(String text) {
        if (text == null || text.isEmpty()) {
            return "empty";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, FINGERPRINT_CHARS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 参数摘要：`fp:长度` 列表，长度用来看"是不是把整本书塞进 prompt 了"。 */
    public List<String> digest(List<String> params) {
        if (params == null) {
            return List.of();
        }
        return params.stream()
                .map(p -> fingerprint(p) + ":" + (p == null ? 0 : p.length()))
                .toList();
    }

    /** Key 只露前 4 位，避免日志/审计里出现完整密钥。 */
    public String maskKey(String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        if (key.length() <= 4) {
            return "****";
        }
        return key.substring(0, 4) + "****";
    }

    /** 错误信息也可能带 Key（有些 SDK 会把请求头贴进异常），统一过一遍。 */
    public String maskError(String message, String key) {
        if (message == null) {
            return null;
        }
        String masked = message;
        if (key != null && !key.isBlank()) {
            masked = masked.replace(key, maskKey(key));
        }
        // 顺序有讲究：先处理 Bearer（否则 sk- 先被替换成 sk-**** 后 Bearer 规则又匹配不上）
        return masked.replaceAll("(?i)bearer\\s+[A-Za-z0-9._\\-]{8,}", "Bearer ****")
                .replaceAll("sk-[A-Za-z0-9]{8,}", "sk-****");
    }
}
