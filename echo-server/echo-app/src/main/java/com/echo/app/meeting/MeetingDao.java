package com.echo.app.meeting;

import com.echo.port.model.Meeting;

import java.util.List;
import java.util.Optional;

/** meeting 表的唯一写入口（M3 拥有）。 */
public interface MeetingDao {

    Optional<Meeting> findById(String id);

    Optional<Meeting> findByAssetId(String assetId);

    void insert(Meeting meeting);

    void updateStatus(String id, String status);

    void updateDuration(String id, long durationMs);

    long durationMs(String id);

    void updateParticipants(String id, int participants);

    List<Meeting> list(int limit, int offset);

    int count();
}