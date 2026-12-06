package com.echo.testkit;

import com.echo.port.BlobStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 内容寻址存储契约：写入前必须校验哈希，写入后可按 key 读回，重复写同一内容幂等。 */
class BlobStoreContractTest {

    private BlobStore store;

    @BeforeEach
    void setUp() throws IOException {
        store = FakeBlobStore.inTempDir();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void putThenReadBack() throws Exception {
        byte[] data = "会议录音的字节流".getBytes(StandardCharsets.UTF_8);
        String key = sha256(data);
        store.put(key, new ByteArrayInputStream(data), data.length);
        assertTrue(store.exists(key));
        assertEquals(data.length, store.size(key));
        try (InputStream in = store.open(key)) {
            assertArrayEquals(data, in.readAllBytes());
        }
    }

    @Test
    void sameContentWrittenTwiceIsIdempotent() throws Exception {
        byte[] data = "重复上传同一段音频".getBytes(StandardCharsets.UTF_8);
        String key = sha256(data);
        store.put(key, new ByteArrayInputStream(data), data.length);
        store.put(key, new ByteArrayInputStream(data), data.length);
        assertEquals(data.length, store.size(key));
    }

    @Test
    void rejectsMismatchedHashOrSize() throws Exception {
        byte[] data = "内容".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class,
                () -> store.put(sha256("别的".getBytes(StandardCharsets.UTF_8)), new ByteArrayInputStream(data), data.length));
        assertThrows(IOException.class,
                () -> store.put(sha256(data), new ByteArrayInputStream(data), data.length + 1));
    }

    @Test
    void deleteRemovesBlob() throws Exception {
        byte[] data = "删我".getBytes(StandardCharsets.UTF_8);
        String key = sha256(data);
        store.put(key, new ByteArrayInputStream(data), data.length);
        store.delete(key);
        assertFalse(store.exists(key));
    }
}