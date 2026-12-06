package com.echo.app.meeting;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 转写进度：内存里记最后一条（SSE 断线重连时补发），并推给订阅者。
 * 单机够用；多实例部署时换 Redis Pub/Sub 即可，接口不变。
 */
public class ProgressWriter {

    public record Progress(String meetingId, String stage, int done, int total) {
        public int percent() {
            return total <= 0 ? 0 : (int) Math.round(done * 100.0 / total);
        }
    }

    private final Map<String, Progress> last = new ConcurrentHashMap<>();
    private final Map<String, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public void update(String meetingId, String stage, int done, int total) {
        Progress p = new Progress(meetingId, stage, done, total);
        last.put(meetingId, p);
        List<SseEmitter> list = subscribers.get(meetingId);
        if (list == null) {
            return;
        }
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("progress").data(p, org.springframework.http.MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                list.remove(emitter);
            }
        }
    }

    public Progress last(String meetingId) {
        return last.getOrDefault(meetingId, new Progress(meetingId, "idle", 0, 0));
    }

    public SseEmitter subscribe(String meetingId) {
        SseEmitter emitter = new SseEmitter(0L);
        List<SseEmitter> list = subscribers.computeIfAbsent(meetingId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(e -> list.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("progress").data(last(meetingId),
                    org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (IOException e) {
            list.remove(emitter);
        }
        return emitter;
    }
}