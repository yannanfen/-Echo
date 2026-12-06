package com.echo.app.model;

import java.net.URI;

/**
 * 一个可用于调用的模型提供方。
 *
 * 隐私等级不单独建表：base_url 指向本机（127.0.0.1 / localhost / ::1）就是 LOCAL，
 * 其余一律按 CLOUD 处理。理由是"数据会不会出机器"完全由地址决定，
 * 单独存一个字段反而会出现"标了本地但地址是公网"的自相矛盾配置。
 */
public record Provider(
        String name,
        Kind kind,
        String baseUrl,
        String apiKeyRef,
        String model,
        int priority,
        double costIn,
        double costOut,
        boolean enabled) {

    public enum Kind { LLM, ASR, EMBEDDING }

    public enum Privacy { LOCAL, CLOUD }

    public Privacy privacy() {
        String host = hostOf(baseUrl);
        return host.isEmpty() || "localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host)
                ? Privacy.LOCAL
                : Privacy.CLOUD;
    }

    public boolean cloud() {
        return privacy() == Privacy.CLOUD;
    }

    private static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host.toLowerCase();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
