package com.echo.app.transcribe;

import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.DiarizePort;
import com.echo.port.model.SpeakerTurn;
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

/** 调 Python worker 的 POST /diarize，返回 {"turns":[{"startMs","endMs","speaker":"S1"}]}。 */
public class HttpDiarizePort implements DiarizePort {

    private final HttpClient http;
    private final String baseUrl;
    private final Duration timeout;
    private final ObjectMapper json = new ObjectMapper();

    public HttpDiarizePort(String baseUrl, Duration timeout) {
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)   // uvicorn 不解析 h2c 升级头，强制 HTTP/1.1 才收得到 body
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.timeout = timeout;
    }

    private static HttpRequest.BodyPublisher bodyOf(Path file) {
        try {
            return HttpRequest.BodyPublishers.ofFile(file);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.MEDIA_UNREADABLE, "读不到音频文件：" + file);
        }
    }

    @Override
    public List<SpeakerTurn> diarize(Path audioFile) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/diarize"))
                .timeout(timeout)
                .header("Content-Type", "audio/wav")
                .POST(bodyOf(audioFile))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.DIARIZE_FAILED, "连不上说话人分离服务：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.DIARIZE_FAILED, "说话人分离被中断");
        }
        if (response.statusCode() != 200) {
            throw new BusinessException(ErrorCode.DIARIZE_FAILED, "分离服务返回 " + response.statusCode());
        }
        try {
            JsonNode root = json.readTree(response.body());
            List<SpeakerTurn> out = new ArrayList<>();
            for (JsonNode t : root.path("turns")) {
                out.add(new SpeakerTurn(t.path("startMs").asLong(), t.path("endMs").asLong(),
                        t.path("speaker").asText("")));
            }
            return out;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.DIARIZE_FAILED, "分离结果无法解析");
        }
    }
}