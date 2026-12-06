package com.echo.testkit;

import com.echo.port.BlobStore;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 基于临时目录的内容寻址存储，行为与真实实现一致：
 * 写入前校验「内容哈希 == key」「字节数 == expectedSize」，不一致就拒绝。
 */
public class FakeBlobStore implements BlobStore {

    private final Path root;

    public FakeBlobStore(Path root) throws IOException {
        this.root = root;
        Files.createDirectories(root);
    }

    public static FakeBlobStore inTempDir() throws IOException {
        return new FakeBlobStore(Files.createTempDirectory("echo-blob-"));
    }

    @Override
    public boolean exists(String sha256) {
        return Files.isRegularFile(fileOf(sha256));
    }

    @Override
    public long size(String sha256) {
        try {
            return Files.size(fileOf(sha256));
        } catch (IOException e) {
            throw new IllegalStateException("文件不存在: " + sha256, e);
        }
    }

    @Override
    public void put(String sha256, InputStream in, long expectedSize) throws IOException {
        Path target = fileOf(sha256);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), "put-", ".part");
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("JDK 缺少 SHA-256", e);
        }
        long written = 0L;
        try (DigestInputStream dis = new DigestInputStream(in, md)) {
            written = Files.copy(dis, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        String actual = HexFormat.of().formatHex(md.digest());
        if (written != expectedSize) {
            Files.deleteIfExists(tmp);
            throw new IOException("字节数不符: 期望 " + expectedSize + " 实际 " + written);
        }
        if (!actual.equalsIgnoreCase(sha256)) {
            Files.deleteIfExists(tmp);
            throw new IOException("哈希不符: key=" + sha256 + " actual=" + actual);
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    @Override
    public InputStream open(String sha256) throws IOException {
        return Files.newInputStream(fileOf(sha256));
    }

    @Override
    public Path path(String sha256) throws IOException {
        return fileOf(sha256);
    }

    @Override
    public void delete(String sha256) {
        try {
            Files.deleteIfExists(fileOf(sha256));
        } catch (IOException e) {
            throw new IllegalStateException("删除失败: " + sha256, e);
        }
    }

    private Path fileOf(String sha256) {
        if (sha256 == null || sha256.length() != 64) {
            throw new IllegalArgumentException("sha256 必须是 64 位十六进制: " + sha256);
        }
        return root.resolve(sha256);
    }

    public Path root() {
        return root;
    }
}