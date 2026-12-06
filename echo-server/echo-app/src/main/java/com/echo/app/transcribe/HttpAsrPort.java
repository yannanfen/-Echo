package com.echo.app.transcribe;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.AsrPort;
import com.echo.port.model.AsrText;
import com.echo.port.model.AsrWord;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 调 Python worker：POST {worker}/transcribe?model=small，body 是 16k 单声道 wav，返回
 * {"segments":[{"startMs":0,"endMs":1200,"text":"..."}]}。
 */
public class HttpAsrPort implements AsrPort {

    private final HttpClient http;
    private final String baseUrl;
    private final Duration timeout;
    private final String model;
    private final ObjectMapper json = new ObjectMapper();

    public HttpAsrPort(String baseUrl, Duration timeout, String model) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)   // uvicorn 不解析 h2c 升级头，强制 HTTP/1.1 才收得到 body
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.timeout = timeout;
        this.model = model;
    }

    private static HttpRequest.BodyPublisher bodyOf(Path file) {
        try {
            return HttpRequest.BodyPublishers.ofFile(file);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "读不到音频文件：" + file);
        }
    }

    @Override
    public List<AsrText> transcribe(Path audioFile) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/transcribe?model=" + model))
                .timeout(timeout)
                .header("Content-Type", "audio/wav")
                .POST(bodyOf(audioFile))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.ASR_FAILED, "连不上转写服务（" + baseUrl + "）：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.ASR_FAILED, "转写被中断");
        }
        if (response.statusCode() != 200) {
            throw new BusinessException(ErrorCode.ASR_FAILED,
                    "转写服务返回 " + response.statusCode() + "：" + abbreviate(response.body()));
        }
        return parse(response.body());
    }

    private List<AsrText> parse(String body) {
        try {
            JsonNode root = json.readTree(body);
            List<AsrText> out = new ArrayList<>();
            for (JsonNode s : root.path("segments")) {
                String text = s.path("text").asText("").strip();
                if (text.isEmpty()) {
                    continue;
                }
                out.add(new AsrText(s.path("startMs").asLong(0), s.path("endMs").asLong(0), text,
                        words(s)));
            }
            return out;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.ASR_FAILED, "转写结果无法解析：" + abbreviate(body));
        }
    }

    /** 词级时间戳：worker 开了 word_timestamps 才有，没有就返回空列表（老 worker 也能用）。 */
    private static List<AsrWord> words(JsonNode segment) {
        JsonNode array = segment.path("words");
        if (!array.isArray() || array.isEmpty()) {
            return List.of();
        }
        List<AsrWord> out = new ArrayList<>(array.size());
        for (JsonNode w : array) {
            String text = w.path("text").asText("").strip();
            if (text.isEmpty()) {
                continue;
            }
            out.add(new AsrWord(w.path("startMs").asLong(0), w.path("endMs").asLong(0), text));
        }
        return out;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }
}