package com.echo.web;

import com.echo.app.config.EchoProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** 唯一入口：扫描 com.echo.*，业务与端口实现在 echo-app 中。 */
@SpringBootApplication(scanBasePackages = "com.echo")
@EnableConfigurationProperties(EchoProperties.class)
public class EchoApplication {

    public static void main(String[] args) {
        SpringApplication.run(EchoApplication.class, args);
    }
}