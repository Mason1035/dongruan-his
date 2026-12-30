package cn.dongruan.his;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

// Only signal that the public queue has changed. Consumers re-read their own
// authorized view. Do not put identifiers or patient information on this stream.
@RestController
public class QueueEvents {
    record Changed() {}
    private final Set<SseEmitter> listeners = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean changed = new AtomicBoolean();
    private boolean closing;
    private long lastHeartbeat = System.nanoTime();

    @TransactionalEventListener
    public void committed(Changed ignored) {
        changed.set(true);
    }

    @GetMapping(path = "/api/screen/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public synchronized ResponseEntity<SseEmitter> subscribe() throws IOException {
        if (listeners.size() >= 96) {
            // A 204 stops EventSource retries. Polling remains available.
            return ResponseEntity.noContent().build();
        }
        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(() -> listeners.remove(emitter));
        emitter.onCompletion(() -> listeners.remove(emitter));
        emitter.onError(error -> listeners.remove(emitter));
        emitter.send(SseEmitter.event().reconnectTime(3000L).comment("connected"));
        // Preserve EventSource retries even for a request racing with shutdown.
        if (closing) {
            emitter.complete();
        } else {
            listeners.add(emitter);
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    // Finish streams before the web server starts waiting for active requests.
    @EventListener(ContextClosedEvent.class)
    public synchronized void closeStreams() {
        closing = true;
        for (SseEmitter emitter : listeners) {
            emitter.complete();
        }
        listeners.clear();
    }

    // Coalesce bursts of registrations outside request transactions.
    @Scheduled(fixedDelay = 500)
    void dispatch() {
        boolean refresh = changed.getAndSet(false);
        long now = System.nanoTime();
        if (!refresh && now - lastHeartbeat < 20_000_000_000L)
            return;
        lastHeartbeat = now;
        for (SseEmitter emitter : listeners) {
            try {
                emitter.send(refresh ? SseEmitter.event().name("queue").data("refresh")
                                     : SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException e) {
                listeners.remove(emitter);
            }
        }
    }
}
