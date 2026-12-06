package com.echo.port;

import java.util.List;

/** 向量化端口。批量接口，避免一次一条的网络开销。 */
public interface EmbeddingPort {

    int dimension();

    List<float[]> embed(List<String> texts);
}