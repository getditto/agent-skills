package com.example.cars;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.File;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Closing the Spring context closes the repository's subscription and observer and the
 * Ditto bean (destroyMethod = "close"), and a second context can then reuse the same
 * directory: nothing is left locked.
 */
class CarsShutdownTest {

    // Command-line args, not builder .properties(): those are defaults, which
    // application.properties overrides.
    private static ConfigurableApplicationContext start(String dir) {
        return new SpringApplicationBuilder(CarsApplication.class)
            .run("--server.port=0", "--ditto.persistence-directory=" + dir);
    }

    @Test
    void closingTheContextClosesDittoAndItsHandles() throws Exception {
        String dir = "build/ditto-test-data/shutdown-" + UUID.randomUUID();
        ConfigurableApplicationContext context = start(dir);
        Ditto ditto = context.getBean(Ditto.class);
        assertEquals(new File(dir).getCanonicalPath(),
            new File(ditto.getAbsolutePersistenceDirectory()).getCanonicalPath(),
            "the test's own directory is in use, not application.properties' default");
        List<DittoSyncSubscription> subscriptions = List.copyOf(ditto.getSync().getSubscriptions());
        List<DittoStoreObserver> observers = List.copyOf(ditto.getStore().getObservers());
        assertEquals(1, subscriptions.size());
        assertEquals(1, observers.size());
        assertFalse(observers.get(0).isClosed());

        context.close();

        assertTrue(subscriptions.get(0).isClosed());
        assertTrue(observers.get(0).isClosed());
        ExecutionException closed = assertThrows(ExecutionException.class,
            () -> ditto.getStore().execute("SELECT * FROM cars").toCompletableFuture().get(10, TimeUnit.SECONDS));
        assertInstanceOf(DittoException.class, closed.getCause());

        // The directory lock was released: the same directory opens again.
        try (ConfigurableApplicationContext again = start(dir)) {
            assertTrue(again.getBean(Ditto.class).getSync().isActive());
        }
    }
}
