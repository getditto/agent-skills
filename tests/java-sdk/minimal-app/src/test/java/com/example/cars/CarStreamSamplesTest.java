package com.example.cars;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * references/spring-boot.md "Streaming changes to clients": an observer per SSE client,
 * values copied in the listener, serialized sends on an executor, observer closed with the emitter.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(CarStreamController.class)
class CarStreamSamplesTest {

    @DynamicPropertySource
    static void dittoProperties(DynamicPropertyRegistry registry) {
        registry.add("ditto.persistence-directory",
            () -> new java.io.File("build/ditto-test-data/sse-" + UUID.randomUUID()).getAbsolutePath());
    }

    @LocalServerPort
    int port;

    @Autowired
    Ditto ditto;

    @Test
    void streamsTheCurrentResultAndLaterChanges() throws Exception {
        java.net.HttpURLConnection connection = (java.net.HttpURLConnection)
            URI.create("http://localhost:" + port + "/cars/stream").toURL().openConnection();
        connection.setReadTimeout(15_000);
        assertTrue(connection.getResponseCode() == 200, "status " + connection.getResponseCode());
        int observersWhileConnected = ditto.getStore().getObservers().size();
        BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8));
        ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
            DittoCborSerializable.buildDictionary().put("car", DittoCborSerializable.buildDictionary()
                .put("_id", "sse1").put("make", "Volvo").put("mileage", 7).build()).build())
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        String eventData = null;
        String line;
        while (eventData == null && (line = reader.readLine()) != null) {
            if (line.startsWith("data:") && line.contains("Volvo")) eventData = line.substring("data:".length()).trim();
        }
        System.out.println("probe: SSE delivered the inserted car -> " + (eventData != null) + " payload=" + eventData);
        assertTrue(eventData != null && eventData.startsWith("[") && eventData.endsWith("]"),
            "SSE payload must be a JSON array, got: " + eventData);

        // Client disconnects; the next failed send completes the emitter, closing the observer.
        connection.disconnect();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        int mileage = 8;
        while (ditto.getStore().getObservers().size() >= observersWhileConnected && System.nanoTime() < deadline) {
            ditto.getStore().execute("UPDATE cars SET mileage = " + mileage++ + " WHERE _id = 'sse1'")
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
            Thread.sleep(200);
        }
        System.out.println("probe: observers after client disconnect -> " + ditto.getStore().getObservers().size()
            + " (was " + observersWhileConnected + ")");
        assertTrue(ditto.getStore().getObservers().size() < observersWhileConnected, "observer closed after disconnect");
    }
}
