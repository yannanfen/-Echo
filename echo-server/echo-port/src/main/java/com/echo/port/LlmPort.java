package com.echo.port;

import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;

/** 大模型端口。只管一次补全，路由、熔断、预算由 M7 在实现层包裹。 */
public interface LlmPort {
    LlmResponse complete(LlmRequest request);
}