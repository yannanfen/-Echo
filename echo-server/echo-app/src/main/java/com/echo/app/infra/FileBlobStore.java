package com.echo.app.infra;

import com.echo.port.BlobStore;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

/** 内容寻址存储：<root>/ab/cd/<sha256>。写入前校验哈希与字节数，写完原子改名。 */
public class FileBlobStore implements BlobStore {

    private final Path root;

    public FileBlobStore(Path root) throws IOException {
        this.root = root;
        Files.createDirectories(root);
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
        long written;
        try (DigestInputStream dis = new DigestInputStream(in, md)) {
            written = Files.copy(dis, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        if (written != expectedSize) {
            Files.deleteIfExists(tmp);
            throw new IOException("字节数不符: 期望 " + expectedSize + " 实际 " + written);
        }
        String actual = HexFormat.of().formatHex(md.digest());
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
        if (sha256 == null || sha256.length() < 3) {
            throw new IllegalArgumentException("非法 sha256: " + sha256);
        }
        return root.resolve(sha256.substring(0, 2)).resolve(sha256.substring(2, 4)).resolve(sha256);
    }
}