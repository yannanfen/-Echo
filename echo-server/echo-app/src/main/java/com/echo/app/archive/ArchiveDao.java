package com.echo.app.archive;

import java.util.List;
import java.util.Optional;

/** archive_record / recycle_bin 的 DAO（M5 拥有）。 */
public interface ArchiveDao {

    /** 记录归档结果；同一会议只保留最新一条。 */
    void upsertRecord(String id, String meetingId, String path, String layout, long createdAtMs);

    Optional<ArchiveRow> findRecord(String meetingId);

    List<ArchiveRow> listRecords(int limit, int offset);

    int countRecords();

    void deleteRecord(String meetingId);

    void insertRecycle(String id, String meetingId, String originPath, long deletedAtMs, long purgeAtMs);

    Optional<RecycleRow> findRecycle(String meetingId);

    List<RecycleRow> listRecycle(int limit);

    void deleteRecycle(String meetingId);

    record ArchiveRow(String id, String meetingId, String path, String layout, long createdAtMs) {
    }

    record RecycleRow(String id, String meetingId, String originPath, long deletedAtMs, long purgeAtMs) {
    }
}
