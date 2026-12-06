package com.echo.app.note;

import com.echo.port.MeetingQueryPort;
import com.echo.port.model.Meeting;
import com.echo.port.model.Note;
import com.echo.testkit.FakeLlmPort;
import com.echo.testkit.FakeMeetingQueryPort;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 笔记生成用的内存夹具：笔记表 + 会议状态表都放内存，断言"写了几版、状态走到哪"。 */
public class NoteTestEnv {

    public final InMemoryNoteDao noteDao = new InMemoryNoteDao();
    public final InMemoryMeetingDao meetingDao = new InMemoryMeetingDao();
    public final FakeMeetingQueryPort query = new FakeMeetingQueryPort();
    public final FakeLlmPort llm = new FakeLlmPort();

    public NoteGenerator generator() {
        return new NoteGenerator(query, llm, noteDao, meetingDao);
    }

    public static class InMemoryNoteDao implements NoteDao {

        public final Map<String, Note> notes = new HashMap<>();
        public final Map<String, Integer> versions = new HashMap<>();
        public final Map<String, List<NoteChunk>> chunks = new HashMap<>();

        @Override
        public Optional<Note> findByMeeting(String meetingId) {
            return Optional.ofNullable(notes.get(meetingId));
        }

        @Override
        public int save(String meetingId, Note note, String model) {
            int v = versions.getOrDefault(meetingId, 0) + 1;
            versions.put(meetingId, v);
            notes.put(meetingId, new Note(meetingId, note.summary(), note.keyPoints(), note.todos(),
                    v, note.degraded(), note.promptVersion()));
            return v;
        }

        @Override
        public int versionOf(String meetingId) {
            return versions.getOrDefault(meetingId, 0);
        }

        @Override
        public void replaceChunks(String meetingId, List<NoteChunk> list) {
            chunks.put(meetingId, new ArrayList<>(list));
        }

        @Override
        public List<NoteChunk> listChunks(String meetingId) {
            return chunks.getOrDefault(meetingId, List.of());
        }

        @Override
        public int countChunks(String meetingId) {
            return chunks.getOrDefault(meetingId, List.of()).size();
        }
    }

    public static class InMemoryMeetingDao implements com.echo.app.meeting.MeetingDao {

        public final Map<String, Meeting> meetings = new HashMap<>();
        public final List<String> statusHistory = new ArrayList<>();

        @Override
        public Optional<Meeting> findById(String id) {
            return Optional.ofNullable(meetings.get(id));
        }

        @Override
        public Optional<Meeting> findByAssetId(String assetId) {
            return meetings.values().stream().filter(m -> m.assetId().equals(assetId)).findFirst();
        }

        @Override
        public void insert(Meeting meeting) {
            meetings.put(meeting.id(), meeting);
        }

        @Override
        public void updateStatus(String id, String status) {
            statusHistory.add(id + ":" + status);
            Meeting m = meetings.get(id);
            if (m != null) {
                meetings.put(id, new Meeting(m.id(), m.assetId(), m.title(), status,
                        m.startedAtMs(), m.createdAtMs()));
            }
        }

        @Override
        public void updateDuration(String id, long durationMs) {
        }

        @Override
        public long durationMs(String id) {
            return 0;
        }

        @Override
        public void updateParticipants(String id, int participants) {
        }

        @Override
        public List<Meeting> list(int limit, int offset) {
            return List.copyOf(meetings.values());
        }

        @Override
        public int count() {
            return meetings.size();
        }
    }

    /** 造一场会议的转写：每句 5 秒，文本由调用方给。 */
    public NoteTestEnv withMeeting(String meetingId, String... texts) {
        List<com.echo.port.model.Segment> segs = new ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            segs.add(new com.echo.port.model.Segment(
                    "s-" + (i + 1), meetingId, i, i * 5000L, i * 5000L + 5000, texts[i], "S1", 0.9));
        }
        query.put(meetingId, "周会", 0, segs.size() * 5000L, segs);
        meetingDao.insert(new Meeting(meetingId, "a-" + meetingId, "周会", "TRANSCRIBED", 0, 0));
        return this;
    }

    public static String json(String summary, String pointText, String segId) {
        return """
                {"summary":"%s","keyPoints":[{"text":"%s","segmentId":"%s"}],"todos":[]}
                """.formatted(summary, pointText, segId);
    }

    public MeetingQueryPort queryPort() {
        return query;
    }
}
