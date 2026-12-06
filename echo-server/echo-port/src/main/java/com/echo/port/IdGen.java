package com.echo.port;

/** ID 生成端口。默认实现是雪花算法，测试里用序列 Fake 保证可断言。 */
public interface IdGen {
    String nextId();
}