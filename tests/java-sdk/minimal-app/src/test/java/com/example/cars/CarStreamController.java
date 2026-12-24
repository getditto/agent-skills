package com.example.cars;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoSignalNext;
import com.ditto.java.DittoStoreObserver;

import jakarta.annotation.PreDestroy;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

// snippet:start java-spring-sse
@RestController
class CarStreamController {
    private final Ditto ditto;
    private final ExecutorService sender = Executors.newFixedThreadPool(4);

    CarStreamController(Ditto ditto) {
        this.ditto = ditto;
    }

    @GetMapping(path = "/cars/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream() throws DittoException {
        SseEmitter emitter = new SseEmitter(0L); // no timeout; the client disconnect ends it
        DittoStoreObserver observer = ditto.getStore().registerObserver(
            "SELECT * FROM cars ORDER BY _id",
            (DittoQueryResult result, DittoSignalNext signalNext) -> {
                List<String> cars = new ArrayList<>(); // copy out: the result is closed after return
                for (DittoQueryResultItem item : result.getItems()) cars.add(item.getJsonString());
                String payload = "[" + String.join(",", cars) + "]";
                try {
                    sender.execute(() -> {             // never block the Ditto thread on network I/O
                        try {
                            emitter.send(SseEmitter.event().name("cars").data(payload));
                            signalNext.signal();       // serialize sends per emitter; coalesce rapid writes
                        } catch (IOException | RuntimeException e) {
                            emitter.completeWithError(e); // client gone: triggers the cleanup below
                        }
                    });
                } catch (RejectedExecutionException shutdown) {
                    emitter.completeWithError(shutdown);
                }
            });
        Runnable cleanup = () -> {
            try {
                observer.close();                      // one observer per client: always close it
            } catch (DittoException ignored) {
                // already closed
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(error -> cleanup.run());
        return emitter;
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }
}
// snippet:end java-spring-sse
