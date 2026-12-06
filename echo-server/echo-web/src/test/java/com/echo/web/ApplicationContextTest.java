package com.echo.web;

import com.echo.app.config.EchoProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 最小启动验证：配置绑定成功、数据源可用、建表脚本跑过、异常处理器在容器里。 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:sqlite::memory:",
        "spring.datasource.hikari.maximum-pool-size=1",
        "echo.storage.root=target/test-data/blobs",
        "echo.archive.root=target/test-data/archive"
})
class ApplicationContextTest {

    @Autowired
    private EchoProperties properties;

    @Autowired
    private ApiExceptionHandler handler;

    @Test
    void contextLoads() {
        assertNotNull(handler);
        assertEquals("sqlite", properties.db().flavor());
        assertEquals(5_242_880L, properties.upload().chunkSize());
        assertEquals(60_000L, properties.job().leaseMs());
    }
}