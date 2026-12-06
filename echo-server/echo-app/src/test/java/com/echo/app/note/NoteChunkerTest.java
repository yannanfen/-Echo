package com.echo.app.note;

import com.echo.port.model.Segment;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NoteChunkerTest {

    private static List<Segment> segments(int n) {
        List<Segment> list = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            list.add(new Segment("s-" + (i + 1), "m1", i, i * 5000L, i * 5000L + 5000,
                    "第" + (i + 1) + "句。", "S1", 0.9));
        }
        return list;
    }

    @Test
    void windowsOverlapByOneSegment() {
        List<NoteDao.NoteChunk> chunks = NoteChunker.chunk(segments(5));

        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).segIds()).containsExactly("s-1", "s-2", "s-3");
        assertThat(chunks.get(1).segIds()).containsExactly("s-3", "s-4", "s-5");
        assertThat(chunks.get(1).startMs()).isEqualTo(10_000L);
        assertThat(chunks.get(1).endMs()).isEqualTo(25_000L);
    }

    @Test
    void shortMeetingIsSingleChunk() {
        List<NoteDao.NoteChunk> chunks = NoteChunker.chunk(segments(2));

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).text()).isEqualTo("第1句。 第2句。");
    }

    @Test
    void emptyTranscriptProducesNoChunks() {
        assertThat(NoteChunker.chunk(List.of())).isEmpty();
    }

    @Test
    void skipsBlankSegmentsButKeepsIdsConsistent() {
        List<Segment> segs = new ArrayList<>(segments(3));
        segs.set(1, new Segment("s-2", "m1", 1, 5000, 10000, "  ", "S1", 0.5));

        List<NoteDao.NoteChunk> chunks = NoteChunker.chunk(segs, 3, 2);

        assertThat(chunks.get(0).segIds()).containsExactly("s-1", "s-3");
        assertThat(chunks.get(0).text()).doesNotContain("s-2");
    }

    @Test
    void customWindowAndStride() {
        List<NoteDao.NoteChunk> chunks = NoteChunker.chunk(segments(6), 2, 2);

        assertThat(chunks).hasSize(3);
        assertThat(chunks.get(0).segIds()).containsExactly("s-1", "s-2");
        assertThat(chunks.get(2).segIds()).containsExactly("s-5", "s-6");
    }
}
