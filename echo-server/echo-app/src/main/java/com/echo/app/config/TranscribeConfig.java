package com.echo.app.config;

import com.echo.app.meeting.FixedMeetingQuery;
import com.echo.app.meeting.JdbcMeetingDao;
import com.echo.app.meeting.JdbcSegmentDao;
import com.echo.app.meeting.JdbcSpeakerDao;
import com.echo.app.meeting.MeetingDao;
import com.echo.app.meeting.MeetingService;
import com.echo.app.meeting.ProgressWriter;
import com.echo.app.meeting.SegmentDao;
import com.echo.app.meeting.SpeakerDao;
import com.echo.app.transcribe.AudioDecoder;
import com.echo.app.transcribe.HttpAsrPort;
import com.echo.app.transcribe.HttpDiarizePort;
import com.echo.app.transcribe.SegmentSplitter;
import com.echo.app.transcribe.TranscribeJobHandler;
import com.echo.app.upload.MediaAssetDao;
import com.echo.port.AsrPort;
import com.echo.port.BlobStore;
import com.echo.port.Clock;
import com.echo.port.DiarizePort;
import com.echo.port.IdGen;
import com.echo.port.JobQueue;
import com.echo.port.MeetingQueryPort;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Duration;

/** M3 装配：会议/段落 DAO、音频处理、ASR 客户端与转写处理器。 */
@Configuration
public class TranscribeConfig {

    @Bean
    public MeetingDao meetingDao(DataSource dataSource) {
        return new JdbcMeetingDao(new org.springframework.jdbc.core.JdbcTemplate(dataSource));
    }

    @Bean
    public SegmentDao segmentDao(DataSource dataSource) {
        return new JdbcSegmentDao(new org.springframework.jdbc.core.JdbcTemplate(dataSource));
    }

    @Bean
    public SpeakerDao speakerDao(DataSource dataSource) {
        return new JdbcSpeakerDao(new org.springframework.jdbc.core.JdbcTemplate(dataSource));
    }

    @Bean
    public MeetingQueryPort meetingQueryPort(MeetingDao meetingDao, SegmentDao segmentDao) {
        return new FixedMeetingQuery(meetingDao, segmentDao);
    }

    @Bean
    public ProgressWriter progressWriter() {
        return new ProgressWriter();
    }

    @Bean
    public AudioDecoder audioDecoder(EchoProperties props) {
        return new AudioDecoder(props.asr().ffmpeg(), props.asr().ffprobe(), props.asr().requestTimeoutMs());
    }

    @Bean
    public SegmentSplitter segmentSplitter(EchoProperties props) {
        return new SegmentSplitter(props.asr().segmentTargetMs(), props.asr().segmentMinMs(),
                props.asr().segmentMaxMs(), props.asr().overlapMs());
    }

    @Bean
    public AsrPort asrPort(EchoProperties props) {
        return new HttpAsrPort(props.asr().workerUrl(),
                Duration.ofMillis(props.asr().requestTimeoutMs()), props.asr().model());
    }

    @Bean
    public DiarizePort diarizePort(EchoProperties props) {
        return new HttpDiarizePort(props.asr().workerUrl(),
                Duration.ofMillis(props.asr().requestTimeoutMs()));
    }

    @Bean
    public TranscribeJobHandler transcribeJobHandler(MediaAssetDao assetDao, MeetingDao meetingDao,
                                                     SegmentDao segmentDao, SpeakerDao speakerDao,
                                                     BlobStore blobStore, IdGen idGen, Clock clock,
                                                     JobQueue jobQueue, AudioDecoder decoder,
                                                     SegmentSplitter splitter, AsrPort asr, DiarizePort diarize,
                                                     ProgressWriter progress, EchoProperties props) {
        Path workRoot = Path.of(props.storage().root()).resolveSibling("tmp");
        return new TranscribeJobHandler(assetDao, meetingDao, segmentDao, speakerDao, blobStore, idGen, clock,
                jobQueue, decoder, splitter, asr, diarize, progress, workRoot);
    }

    // 注意：这里只注册 transcribeJobHandler 一个 JobHandler 类型的 bean。
    // 早先还多写了一个 `JobHandler transcribeHandler(TranscribeJobHandler handler) { return handler; }`，
    // 它把已经被审计切面代理过的 handler 再包一层代理：一、同一个 JobHandler 类型的 bean 出现两个，
    // WorkerLoop 的 EnumMap 被后一个覆盖；二、那次调用把审计切面套了两遍，同一次执行写出两条 JOB.TRANSCRIBE。
    // 修法就是删掉别名 bean，让代理只包一层。

    @Bean
    public MeetingService meetingService(MeetingDao meetingDao, SegmentDao segmentDao,
                                         MeetingQueryPort meetingQueryPort, ProgressWriter progress) {
        return new MeetingService(meetingDao, segmentDao, meetingQueryPort, progress);
    }
}