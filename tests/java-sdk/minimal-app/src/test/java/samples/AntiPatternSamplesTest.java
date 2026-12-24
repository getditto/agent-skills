package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** references/anti-patterns.md: each wrong form runs and fails as documented; each right form passes. */
class AntiPatternSamplesTest {
    private final TestDitto dittos = new TestDitto();
    private DittoStore store;

    @BeforeEach
    void open() throws Exception {
        Ditto ditto = dittos.open();
        store = ditto.getStore();
        TestDitto.await(store.execute("INSERT INTO cars DOCUMENTS (:car)", TestDitto.args("car",
            DittoCborSerializable.buildDictionary().put("_id", "car1").put("make", "Toyota").put("mileage", 120).build())));
    }

    @AfterEach
    void close() {
        dittos.close();
    }

    /** Not a test on its own: escapedItemsThrow asserts that it fails. */
    void keepingItemsPastTheHandler() throws Exception {
        // snippet:start java-anti-escaped-items-wrong
        // WRONG: the items are closed when the handler returns.
        List<? extends DittoQueryResultItem> items = store
            .execute("SELECT * FROM cars", result -> result.getItems())
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        items.get(0).getJsonString(); // IllegalStateException: Query result item has already been closed.
        // snippet:end java-anti-escaped-items-wrong
    }

    @Test
    void escapedItemsThrow() {
        IllegalStateException e = assertThrows(IllegalStateException.class, this::keepingItemsPastTheHandler);
        assertEquals("Query result item has already been closed.", e.getMessage());
    }

    @Test
    void copyingValuesInsideTheHandler() throws Exception {
        // snippet:start java-anti-escaped-items-right
        // RIGHT: copy plain values out inside the handler.
        List<String> json = store
            .execute("SELECT * FROM cars", result -> {
                List<String> copy = new ArrayList<>();
                for (DittoQueryResultItem item : result.getItems()) copy.add(item.getJsonString());
                return copy;
            })
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-anti-escaped-items-right
        assertEquals(1, json.size());
    }

    private final AtomicInteger calls = new AtomicInteger();
    private CountDownLatch first = new CountDownLatch(1);
    private CountDownLatch twice = new CountDownLatch(2);

    private void processSnapshot(com.ditto.java.DittoQueryResult result) {
        calls.incrementAndGet();
        first.countDown();
        throw new IllegalStateException("bad document");
    }

    private void recordMileage(long mileage) {
        System.out.println("mileage " + mileage);
    }

    private void logMalformed(DittoQueryResultItem item, Exception e) {
        System.err.println("skipping " + item.getJsonString() + ": " + e);
        twice.countDown();
    }

    @Test
    void throwingListenerClosesTheObserver() throws Exception {
        calls.set(0);
        first = new CountDownLatch(1);
        // snippet:start java-anti-throwing-listener-wrong
        // WRONG: an exception escaping the listener closes the observer for good.
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            processSnapshot(result); // throws IllegalStateException; observer closes silently
        });
        // snippet:end java-anti-throwing-listener-wrong
        assertTrue(first.await(10, TimeUnit.SECONDS));
        TestDitto.await(store.execute("UPDATE cars SET mileage = 121 WHERE _id = 'car1'"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!observer.isClosed() && System.nanoTime() < deadline) Thread.sleep(20);
        assertTrue(observer.isClosed());
        int seen = calls.get();
        TestDitto.await(store.execute("UPDATE cars SET mileage = 122 WHERE _id = 'car1'"));
        Thread.sleep(300);
        assertEquals(seen, calls.get(), "a closed observer receives no further callbacks");
    }

    @Test
    void catchingInsideTheListener() throws Exception {
        twice = new CountDownLatch(1);
        // snippet:start java-anti-throwing-listener-right
        // RIGHT: catch inside the listener; the observer keeps running.
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            for (DittoQueryResultItem item : result.getItems()) {
                try {
                    long mileage = item.getValue().get("mileage").asLong();
                    recordMileage(mileage);
                } catch (DittoException | RuntimeException e) {
                    logMalformed(item, e);
                }
            }
        });
        // snippet:end java-anti-throwing-listener-right
        TestDitto.await(store.execute("INSERT INTO cars DOCUMENTS (:car)", TestDitto.args("car",
            DittoCborSerializable.buildDictionary().put("_id", "car2").put("mileage", "unknown").build())));
        assertTrue(twice.await(10, TimeUnit.SECONDS));
        assertTrue(!observer.isClosed());
        observer.close();
    }

    @Test
    void strictNumericAccessors() throws Exception {
        DittoCborSerializable value = store.execute("SELECT * FROM cars", result ->
            // Read inside the handler; the dictionary is copied out by get().
            result.getItems().get(0).getValue()).toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertThrows(DittoException.class, () -> {
            // snippet:start java-anti-numeric-wrong
            // WRONG: 120 was stored as an integer; asDouble() does not widen.
            double mileage = value.get("mileage").asDouble(); // FatalException: Could not deserialize Double from 120
            // snippet:end java-anti-numeric-wrong
            System.out.println(mileage);
        });
        // RIGHT: StoreSamplesTest.readNumber (references/store.md) tries double, float,
        // long and BigInteger, so it reads whatever CBOR number type a peer wrote.
        assertEquals(120.0, StoreSamplesTest.readNumber(value.get("mileage")));
    }
}
