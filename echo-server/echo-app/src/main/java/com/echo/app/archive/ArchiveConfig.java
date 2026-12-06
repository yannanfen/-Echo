package com.echo.app.archive;

import com.echo.app.config.EchoProperties;
import com.echo.app.meeting.MeetingDao;
import com.echo.app.note.NoteDao;
import com.echo.port.Clock;
import com.echo.port.IdGen;
import com.echo.port.MeetingQueryPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Path;

/** M5 装配：规则 DAO、记录 DAO、归档服务与 job.archive 处理器。 */
@Configuration
public class ArchiveConfig {

    @Bean
    public ArchiveRuleDao archiveRuleDao(JdbcTemplate jdbc, EchoProperties properties) {
        ArchiveRuleDao dao = new JdbcArchiveRuleDao(jdbc);
        seedDefaultRules(dao, jdbc, properties);
        return dao;
    }

    /** 首次启动写入默认规则：只写一次，用户可以改成自己的目录结构。 */
    void seedDefaultRules(ArchiveRuleDao dao, JdbcTemplate jdbc, EchoProperties properties) {
        if (!dao.listAll().isEmpty()) {
            return;
        }
        dao.insert(new ArchiveRule("rule-default", "默认：按年月", ArchiveRule.DEFAULT_PRIORITY,
                "ALL", "", "回声笔记/{yyyy-MM}", true));
        dao.insert(new ArchiveRule("rule-long", "长会议单独放", 50,
                "DURATION", ">=3600000", "回声笔记/长会议/{yyyy-MM}", true));
    }

    @Bean
    public ArchiveDao archiveDao(JdbcTemplate jdbc) {
        return new JdbcArchiveDao(jdbc);
    }

    @Bean
    public ArchiveService archiveService(ArchiveDao archiveDao, ArchiveRuleDao ruleDao, MeetingDao meetingDao,
                                         MeetingQueryPort meetingQuery, NoteDao noteDao, IdGen idGen, Clock clock,
                                         EchoProperties properties,
                                         @Value("${echo.archive.root:}") String configuredRoot) {
        Path root = configuredRoot == null || configuredRoot.isBlank()
                ? Path.of(properties.storage().root()).resolve("archives").toAbsolutePath()
                : Path.of(configuredRoot).toAbsolutePath();
        return new ArchiveService(root, ruleDao, archiveDao, meetingDao, meetingQuery, noteDao, idGen, clock);
    }

    @Bean
    public ArchiveJobHandler archiveJobHandler(ArchiveService service) {
        return new ArchiveJobHandler(service);
    }

    /** 目录监听导入（P2，默认关闭；`echo.archive.watch.enabled=true` 打开）。 */
    @Bean(destroyMethod = "close")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "echo.archive.watch.enabled", havingValue = "true")
    public WatchFolder watchFolder(com.echo.port.BlobStore blobStore,
                                   com.echo.app.upload.MediaAssetDao mediaAssetDao,
                                   com.echo.app.meeting.MeetingDao meetingDao,
                                   com.echo.port.JobQueue jobQueue, IdGen idGen, Clock clock,
                                   EchoProperties properties,
                                   @Value("${echo.archive.inbox:}") String configuredInbox) {
        Path inbox = configuredInbox == null || configuredInbox.isBlank()
                ? Path.of(properties.storage().root()).resolve("inbox").toAbsolutePath()
                : Path.of(configuredInbox).toAbsolutePath();
        FolderImporter importer = new FolderImporter(inbox, blobStore, mediaAssetDao, meetingDao, jobQueue,
                idGen, clock);
        WatchFolder folder = new WatchFolder(inbox, importer);
        folder.start();
        return folder;
    }
}
