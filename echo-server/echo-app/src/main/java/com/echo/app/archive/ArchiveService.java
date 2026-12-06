package com.echo.app.archive;

import com.echo.app.meeting.MeetingDao;
import com.echo.app.note.NoteDao;
import com.echo.common.BusinessException;
import com.echo.common.ErrorCode;
import com.echo.port.MeetingQueryPort;
import com.echo.port.model.ActionItem;
import com.echo.port.model.MeetingMeta;
import com.echo.port.model.Note;
import com.echo.port.model.NoteItem;
import com.echo.port.model.Segment;
import com.echo.port.model.TranscriptView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/** 归档：按规则选目录 → 生成文件名 → 原子写 Markdown → 记录；软删除走回收站。 */
public class ArchiveService {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            .withZone(ZoneId.systemDefault());
    /** 回收站保留 30 天。 */
    static final long PURGE_AFTER_MS = 30L * 24 * 3600 * 1000;

    private final Path root;
    private final ArchiveRuleDao ruleDao;
    private final ArchiveDao archiveDao;
    private final MeetingDao meetingDao;
    private final MeetingQueryPort query;
    private final NoteDao noteDao;
    private final com.echo.port.IdGen idGen;
    private final com.echo.port.Clock clock;

    public ArchiveService(Path root, ArchiveRuleDao ruleDao, ArchiveDao archiveDao, MeetingDao meetingDao,
                          MeetingQueryPort query, NoteDao noteDao, com.echo.port.IdGen idGen,
                          com.echo.port.Clock clock) {
        this.root = root;
        this.ruleDao = ruleDao;
        this.archiveDao = archiveDao;
        this.meetingDao = meetingDao;
        this.query = query;
        this.noteDao = noteDao;
        this.idGen = idGen;
        this.clock = clock;
    }

    /** 归档一场会议；重复归档会覆盖同一路径（内容更新），不会产生第二份文件。 */
    public ArchiveDao.ArchiveRow archive(String meetingId) {
        MeetingMeta meta = query.getMeetingMeta(meetingId);
        Note note = noteDao.findByMeeting(meetingId).orElse(null);
        TranscriptView transcript = query.getTranscript(meetingId);

        Set<String> tags = Set.of();
        ArchiveRule rule = ArchiveRuleMatcher.pick(ruleDao.listAll(), meta, tags)
                .orElse(new ArchiveRule("default", "兜底", ArchiveRule.DEFAULT_PRIORITY, "ALL", "", "未归档/{yyyy-MM}", true));

        String dir = FileNamer.renderDir(rule.dirTemplate(), meta, null, null);
        String base = FileNamer.baseName(meta, Math.max(1, FileNamer.speakerCount(transcript.segments())), 1);
        Path target = uniquePath(root.resolve(dir).resolve(base + ".md"));

        String content = renderMarkdown(meta, note, transcript);
        try {
            AtomicWriter.write(target, content);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.STORAGE_ERROR, "写归档文件失败：" + target, e);
        }
        String id = idGen.nextId();
        archiveDao.upsertRecord(id, meetingId, target.toString(), rule.dirTemplate(), clock.nowMs());
        return archiveDao.findRecord(meetingId).orElse(new ArchiveDao.ArchiveRow(id, meetingId, target.toString(),
                rule.dirTemplate(), clock.nowMs()));
    }

    /** 同名文件已存在时追加 (2)(3)…，保证 100 场同标题会议不互相覆盖。 */
    Path uniquePath(Path desired) {
        if (!Files.exists(desired)) {
            return desired;
        }
        Path dir = desired.getParent();
        String name = desired.getFileName().toString();
        String stem = name.endsWith(".md") ? name.substring(0, name.length() - 3) : name;
        String tail = name.endsWith(".md") ? ".md" : "";
        // 已经是 "x (2)" 的，继续往上加，而不是叠成 "x (2) (2)"
        if (stem.matches(".* \\(\\d+\\)$")) {
            stem = stem.replaceAll(" \\(\\d+\\)$", "");
        }
        for (int n = 2; n < 10_000; n++) {
            Path candidate = dir.resolve(stem + " (" + n + ")" + tail);
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new BusinessException(ErrorCode.STORAGE_ERROR, "同名文件过多：" + desired);
    }

    String renderMarkdown(MeetingMeta meta, Note note, TranscriptView transcript) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(meta.title()).append("\n\n");
        sb.append("- 时间：").append(DATE.format(Instant.ofEpochMilli(meta.startedAtMs())))
                .append(' ').append(CLOCK.format(Instant.ofEpochMilli(meta.startedAtMs())))
                .append("（").append(Math.round(meta.durationMs() / 60000.0)).append(" 分钟）\n");
        sb.append("- 参会人：").append(meta.participantCount()).append('\n');
        sb.append("- 会议 ID：`").append(meta.id()).append("`\n\n");

        if (note != null && !note.summary().isBlank()) {
            sb.append("## 摘要\n\n").append(note.summary()).append("\n\n");
            if (!note.keyPoints().isEmpty()) {
                sb.append("## 要点\n\n");
                for (NoteItem p : note.keyPoints()) {
                    sb.append("- ").append(p.text()).append("\n");
                }
                sb.append('\n');
            }
            if (!note.todos().isEmpty()) {
                sb.append("## 待办\n\n");
                sb.append("| 事项 | 负责人 | 截止 |\n|---|---|---|\n");
                for (ActionItem t : note.todos()) {
                    sb.append("| ").append(t.text()).append(" | ").append(t.owner() == null ? "-" : t.owner())
                            .append(" | ").append(t.dueDate() == null ? "-" : t.dueDate()).append(" |\n");
                }
                sb.append('\n');
            }
        } else {
            sb.append("## 摘要\n\n（尚未生成笔记）\n\n");
        }

        if (!transcript.segments().isEmpty()) {
            sb.append("## 原文\n\n");
            for (Segment s : transcript.segments()) {
                sb.append("**[")
                        .append(CLOCK.format(Instant.ofEpochMilli(meta.startedAtMs()).plusMillis(s.startMs())))
                        .append("] ").append(s.speaker() == null ? "S?" : s.speaker()).append("** ")
                        .append(s.text()).append("\n\n");
            }
        }
        return sb.toString();
    }

    public List<ArchiveDao.ArchiveRow> list(int limit, int offset) {
        return archiveDao.listRecords(limit, offset);
    }

    public int count() {
        return archiveDao.countRecords();
    }

    /** 软删除：文件搬进回收站目录，记录保留；30 天后由清理任务真正删除。 */
    public void softDelete(String meetingId) {
        ArchiveDao.ArchiveRow row = archiveDao.findRecord(meetingId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "这场会议还没有归档：" + meetingId));
        Path origin = Path.of(row.path());
        Path trash = root.resolve(".recycle").resolve(String.valueOf(clock.nowMs()) + "-" + origin.getFileName());
        try {
            Files.createDirectories(trash.getParent());
            if (Files.exists(origin)) {
                Files.move(origin, trash, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.STORAGE_ERROR, "删除失败：" + origin, e);
        }
        archiveDao.insertRecycle(idGen.nextId(), meetingId, origin.toString(), clock.nowMs(),
                clock.nowMs() + PURGE_AFTER_MS);
        archiveDao.deleteRecord(meetingId);
    }

    /** 恢复：从回收站搬回原路径（原路径被占则沿用 uniquePath）。 */
    public ArchiveDao.ArchiveRow restore(String meetingId) {
        ArchiveDao.RecycleRow row = archiveDao.findRecycle(meetingId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "回收站里没有这场会议：" + meetingId));
        Path origin = Path.of(row.originPath());
        Path trash = root.resolve(".recycle").resolve(String.valueOf(row.deletedAtMs()) + "-" + origin.getFileName());
        try {
            if (Files.exists(trash)) {
                Files.createDirectories(origin.getParent());
                Path target = uniquePath(origin);
                Files.move(trash, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                origin = target;
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.STORAGE_ERROR, "恢复失败：" + origin, e);
        }
        archiveDao.deleteRecycle(meetingId);
        archiveDao.upsertRecord(idGen.nextId(), meetingId, origin.toString(), "restored", clock.nowMs());
        return archiveDao.findRecord(meetingId).orElseThrow();
    }

    public List<ArchiveDao.RecycleRow> recycleItems(int limit) {
        return archiveDao.listRecycle(limit);
    }

    public MeetingDao meetingDao() {
        return meetingDao;
    }
}
