package com.example.cars;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/**
 * Boots the published minimal app (embedded Tomcat on a random port, real Ditto) and
 * drives it over HTTP. The printed lines are the transcript CI asserts and the skill's
 * examples/minimal-app.md quotes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CarsApplicationTest {
    // Not @TempDir: Spring caches the context (and its open Ditto) until the JVM exits,
    // after JUnit has already deleted a temp dir.
    @DynamicPropertySource
    static void dittoProperties(DynamicPropertyRegistry registry) {
        registry.add("ditto.persistence-directory",
            () -> "build/ditto-test-data/spring-" + UUID.randomUUID());
    }

    @LocalServerPort
    int port;

    @Autowired
    Ditto ditto;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    @Test
    void upsertObserveAndReadBackOverHttp() throws Exception {
        HttpResponse<String> created = send(HttpRequest.newBuilder(uri("/cars"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("{\"id\":\"car1\",\"make\":\"Toyota\",\"mileage\":120}")));
        System.out.println("POST /cars -> " + created.statusCode());
        assertEquals(201, created.statusCode());

        // The observer runs asynchronously; poll its snapshot.
        String observed = "";
        for (int attempt = 0; attempt < 100 && !observed.contains("car1"); attempt++) {
            observed = send(HttpRequest.newBuilder(uri("/cars")).GET()).body();
            if (!observed.contains("car1")) Thread.sleep(100);
        }
        System.out.println("GET /cars -> " + observed);
        assertTrue(observed.contains("\"make\":\"Toyota\""), observed);

        HttpResponse<String> found = send(HttpRequest.newBuilder(uri("/cars/car1")).GET());
        System.out.println("GET /cars/car1 -> " + found.statusCode() + " " + found.body());
        assertEquals(200, found.statusCode());
        assertEquals("{\"id\":\"car1\",\"make\":\"Toyota\",\"mileage\":120}", found.body());

        HttpResponse<String> missing = send(HttpRequest.newBuilder(uri("/cars/nope")).GET());
        System.out.println("GET /cars/nope -> " + missing.statusCode());
        assertEquals(404, missing.statusCode());

        System.out.println("SDK version: " + Ditto.VERSION);
        assertEquals(System.getProperty("ditto.expectedVersion"), Ditto.VERSION);
        assertTrue(ditto.getSync().isActive());
    }
}
