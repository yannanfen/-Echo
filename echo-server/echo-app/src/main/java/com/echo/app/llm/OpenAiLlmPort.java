package com.echo.app.llm;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.LlmPort;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * OpenAI 兼容的 /chat/completions 客户端（DeepSeek、通义、Ollama 都用这套协议）。
 * 只负责一次补全；路由、熔断、预算在 M7 的包装里，这里保持傻瓜。
 */
public class OpenAiLlmPort implements LlmPort {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final HttpClient http;

    public OpenAiLlmPort(String baseUrl, String apiKey, String model, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1) // uvicorn/部分网关不认 h2c 升级
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new BusinessException(ErrorCode.NO_PROVIDER, "没有配置模型 API Key（echo.llm.api-key）");
        }
        String body = requestBody(request);
        HttpRequest httpRequest = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .timeout(Duration.ofSeconds(120))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> resp = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                throw new BusinessException(ErrorCode.LLM_UNAVAILABLE,
                        "模型返回 " + resp.statusCode() + "：" + abbreviate(resp.body()), true);
            }
            return parse(resp.body());
        } catch (BusinessException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.LLM_TIMEOUT, "模型调用被中断", true);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.LLM_UNAVAILABLE, "模型调用失败：" + e.getMessage(), true);
        }
    }

    private String requestBody(LlmRequest request) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("model", model);
        root.put("max_tokens", request.maxTokens());
        root.put("temperature", request.temperature());
        ObjectNode system = MAPPER.createObjectNode();
        system.put("role", "system");
        system.put("content", "你是回声 Echo 的会议助手，回答只依据给定材料。");
        ObjectNode user = MAPPER.createObjectNode();
        user.put("role", "user");
        user.put("content", request.prompt());
        root.putArray("messages").add(system).add(user);
        if (request.json()) {
            root.putObject("response_format").put("type", "json_object");
        }
        // DeepSeek 的 deepseek-flash 默认带思考链，思考 token 也计入 max_tokens：
        // 实测 1024 上限会被思考吃光，content 变成空串/半截 JSON，笔记任务直接降级。
        // 会议纪要、要点抽取这类任务不需要长思考，显式关掉（返回 reasoning_tokens=0）。
        if (baseUrl.contains("deepseek")) {
            root.putObject("thinking").put("type", "disabled");
        }
        return root.toString();
    }

    private LlmResponse parse(String body) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        JsonNode choice = root.path("choices").path(0);
        String text = choice.path("message").path("content").asText("");
        if (text.isBlank() && choice.path("message").has("reasoning_content")) {
            text = choice.path("message").path("reasoning_content").asText("");
        }
        if (text.isBlank()) {
            throw new BusinessException(ErrorCode.LLM_BAD_OUTPUT, "模型返回了空内容", true);
        }
        int prompt = root.path("usage").path("prompt_tokens").asInt(0);
        int completion = root.path("usage").path("completion_tokens").asInt(0);
        return new LlmResponse(text, prompt, completion, provider(), model);
    }

    private String provider() {
        return baseUrl.contains("deepseek") ? "deepseek" : "openai-compatible";
    }

    private static String abbreviate(String s) {
        return s == null || s.length() <= 200 ? s : s.substring(0, 200) + "…";
    }
}
