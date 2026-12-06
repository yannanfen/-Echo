package com.echo.app.upload;

import java.util.List;
import java.util.Optional;

/** upload_session 的读写。 */
public interface UploadSessionDao {

    Optional<UploadSession> findById(String id);

    /** 找同名同大小的未完成会话（用于续传）。 */
    Optional<UploadSession> findOpenByFingerprint(String filename, long size);

    void insert(UploadSession session);

    void saveMask(String id, byte[] mask, long updatedAtMs);

    List<UploadSession> listCreatedBefore(long cutoffMs);

    void delete(String id);
}