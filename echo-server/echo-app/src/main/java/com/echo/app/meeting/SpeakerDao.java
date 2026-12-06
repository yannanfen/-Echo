package com.echo.app.meeting;

/** speaker 表（M3 写入，M4 只读名字）。 */
public interface SpeakerDao {

    void ensure(String id, String meetingId, String label);

    java.util.List<String> labels(String meetingId);
}