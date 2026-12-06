package com.echo.web.api;

import com.echo.common.ApiResponse;
import com.echo.port.upload.CompleteResult;
import com.echo.port.upload.InitCmd;
import com.echo.port.upload.InitResult;
import com.echo.port.upload.ResumeInfo;
import com.echo.port.upload.UploadApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;

/**
 * 上传四步：POST /api/uploads（init）→ PUT .../chunks/{i}（原始字节流）
 * → POST .../complete → 可选 GET .../{sessionId}（刷新后查进度）。
 */
@RestController
@RequestMapping("/api/uploads")
public class UploadController {

    private final UploadApi uploadApi;

    public UploadController(UploadApi uploadApi) {
        this.uploadApi = uploadApi;
    }

    @PostMapping
    public ApiResponse<InitResult> init(@RequestBody InitCmd cmd) {
        return ApiResponse.ok(uploadApi.init(cmd));
    }

    @PutMapping("/{sessionId}/chunks/{index}")
    public ApiResponse<Void> putChunk(@PathVariable String sessionId, @PathVariable int index,
                                      HttpServletRequest request) throws IOException {
        try (InputStream in = request.getInputStream()) {
            uploadApi.putChunk(sessionId, index, in, request.getContentLengthLong());
        }
        return ApiResponse.ok(null);
    }

    @PostMapping("/{sessionId}/complete")
    public ApiResponse<CompleteResult> complete(@PathVariable String sessionId) {
        return ApiResponse.ok(uploadApi.complete(sessionId));
    }

    @GetMapping("/{sessionId}")
    public ApiResponse<ResumeInfo> resume(@PathVariable String sessionId) {
        return ApiResponse.ok(uploadApi.resume(sessionId));
    }
}