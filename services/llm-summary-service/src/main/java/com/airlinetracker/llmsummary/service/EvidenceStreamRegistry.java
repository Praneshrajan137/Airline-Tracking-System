package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.EvidenceReceipt;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Manages live SSE subscribers waiting on asynchronous evidence verification for an fa_flight_id. */
@Component
public class EvidenceStreamRegistry {
    private final Map<String, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter register(String faFlightId, long timeoutMs) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        subscribers.computeIfAbsent(faFlightId, ignored -> new CopyOnWriteArrayList<>()).add(emitter);
        Runnable cleanup = () -> remove(faFlightId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            try {
                emitter.send(SseEmitter.event().name("timeout").data("Verification still pending; retry when ready."));
            } catch (IOException ignored) {
                // Client closed
            } finally {
                cleanup.run();
                emitter.complete();
            }
        });
        emitter.onError(ignored -> cleanup.run());
        return emitter;
    }

    public void publish(EvidenceReceipt receipt) {
        List<SseEmitter> list = subscribers.remove(receipt.getFaFlightId());
        if (list == null) return;
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("evidence").data(receipt));
                emitter.complete();
            } catch (IOException ignored) {
                emitter.complete();
            }
        }
    }

    private void remove(String faFlightId, SseEmitter emitter) {
        List<SseEmitter> list = subscribers.get(faFlightId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) subscribers.remove(faFlightId);
        }
    }
}
