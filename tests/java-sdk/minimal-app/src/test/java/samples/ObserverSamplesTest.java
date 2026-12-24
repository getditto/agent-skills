package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoDiff;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoSignalNext;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Executed samples for skills/java-sdk/references/observers.md. */
class ObserverSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static void insert(DittoStore store, String id, String make, int mileage) throws Exception {
        store.execute("INSERT INTO cars DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
            DittoCborSerializable.buildDictionary().put("doc", DittoCborSerializable.buildDictionary()
                .put("_id", id).put("make", make).put("mileage", mileage).build()).build())
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private static void eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("condition not met in 10 s");
            Thread.sleep(20);
        }
    }

    record Car(String id, String make, long mileage) { }

    // snippet:start java-observers-basic
    /** Keeps the latest snapshot of matching cars; close() stops observing. */
    static final class CarFeed implements AutoCloseable {
        private final DittoStoreObserver observer;
        private volatile List<Car> latest = List.of();

        CarFeed(DittoStore store, long minMileage) throws DittoException {
            observer = store.registerObserver(
                "SELECT * FROM cars WHERE mileage >= :min ORDER BY mileage DESC",
                DittoCborSerializable.buildDictionary().put("min", minMileage).build(),
                result -> {
                    // Runs on a Ditto worker thread, one call at a time per observer.
                    // Copy what you need: result and items are invalid after return.
                    List<Car> cars = new ArrayList<>();
                    for (DittoQueryResultItem item : result.getItems()) {
                        DittoCborSerializable.Dictionary doc = item.getValue();
                        try {
                            cars.add(new Car(doc.get("_id").asString(),
                                doc.get("make").asString(), doc.get("mileage").asLong()));
                        } catch (DittoException malformed) {
                            // Skip documents another peer wrote with a different shape.
                        }
                    }
                    latest = List.copyOf(cars);
                });
        }

        List<Car> latest() {
            return latest;
        }

        @Override
        public void close() throws DittoException {
            observer.close();     // idempotent; also closed by ditto.close()
        }
    }
    // snippet:end java-observers-basic

    @Test
    void basic() throws Exception {
        DittoStore store = dittos.open().getStore();
        insert(store, "car1", "Toyota", 120);
        try (CarFeed feed = new CarFeed(store, 100)) {
            eventually(() -> feed.latest().size() == 1);
            insert(store, "car2", "Ford", 250);
            insert(store, "car3", "Kia", 5);
            eventually(() -> feed.latest().size() == 2);
            assertEquals("car2", feed.latest().get(0).id());
            assertEquals(1, store.getObservers().size());
        }
        assertEquals(0, store.getObservers().size());
    }

    @Test
    void signalNext() throws Exception {
        DittoStore store = dittos.open().getStore();
        insert(store, "car1", "Toyota", 120);
        batches.set(0);
        lastSize.set(0);
        AtomicReference<String> probe = new AtomicReference<>();
        // snippet:start java-observers-signal-next
        ExecutorService worker = Executors.newSingleThreadExecutor();
        DittoStoreObserver observer = store.registerObserver(
            "SELECT * FROM cars",
            (DittoQueryResult result, DittoSignalNext signalNext) -> {
                // Copy on the callback thread, then hand slow work to your own executor.
                List<String> ids = new ArrayList<>();
                for (DittoQueryResultItem item : result.getItems()) {
                    ids.add(item.getValue().get("_id").asStringOrNull());
                }
                CompletableFuture
                    .runAsync(() -> slowIndex(ids), worker)
                    // Always signal, even on failure, or this observer never fires again.
                    .whenComplete((ok, failure) -> signalNext.signal());
            });
        // snippet:end java-observers-signal-next
        try {
            eventually(() -> batches.get() >= 1);
            for (int i = 0; i < 20; i++) insert(store, "bulk" + i, "Ford", i);
            eventually(() -> lastSize.get() == 21);
            probe.set("probe: signalNext coalescing -> 20 writes delivered in " + (batches.get() - 1) + " callbacks");
            System.out.println(probe.get());
        } finally {
            observer.close();
            worker.shutdown();
        }
    }

    private static final AtomicInteger lastSize = new AtomicInteger();
    private static final AtomicInteger batches = new AtomicInteger();

    private static void slowIndex(List<String> ids) {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        lastSize.set(ids.size());
        batches.incrementAndGet();
    }

    @Test
    void resultValidUntilSignal() throws Exception {
        DittoStore store = dittos.open().getStore();
        insert(store, "car1", "Toyota", 120);
        AtomicReference<String> outcome = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars",
            (DittoQueryResult result, DittoSignalNext signalNext) -> worker.execute(() -> {
                try {
                    Thread.sleep(50);
                    outcome.set("readable: " + result.getItems().get(0).getValue().get("_id").asString());
                } catch (Throwable t) {
                    outcome.set("closed: " + t);
                } finally {
                    signalNext.signal();
                    done.countDown();
                }
            }));
        assertTrue(done.await(10, TimeUnit.SECONDS));
        System.out.println("probe: signalNext result read on another thread after the callback returned -> " + outcome.get());
        assertTrue(outcome.get() != null && outcome.get().startsWith("readable:"), outcome.get());
        observer.close();
        worker.shutdown();
    }

    @Test
    void diff() throws Exception {
        DittoStore store = dittos.open().getStore();
        insert(store, "car1", "Toyota", 120);
        List<String> events = new CopyOnWriteArrayList<>();
        // snippet:start java-observers-diff
        // Type the lambda parameters: an untyped (a, b) -> lambda is ambiguous between the
        // signalNext and diff overloads and does not compile.
        DittoStoreObserver observer = store.registerObserver(
            "SELECT * FROM cars ORDER BY _id",
            (DittoQueryResult result, DittoDiff diff) -> {
                // Indexes in getInsertions()/getUpdates() point into THIS result;
                // getDeletions() index the PREVIOUS result. The first callback reports
                // every existing row as an insertion.
                for (int index : diff.getInsertions()) {
                    events.add("insert " + result.getItems().get(index).getValue().get("_id").asStringOrNull());
                }
                for (int index : diff.getUpdates()) {
                    events.add("update " + result.getItems().get(index).getValue().get("_id").asStringOrNull());
                }
                for (int index : diff.getDeletions()) {
                    events.add("delete #" + index);
                }
                for (DittoDiff.Move move : diff.getMoves()) {
                    events.add("move " + move.getFrom() + "->" + move.getTo());
                }
            });
        // snippet:end java-observers-diff
        try {
            eventually(() -> events.contains("insert car1"));
            insert(store, "car0", "Kia", 1);
            eventually(() -> events.contains("insert car0"));
            store.execute("UPDATE cars SET mileage = 121 WHERE _id = 'car1'").toCompletableFuture().get(10, TimeUnit.SECONDS);
            eventually(() -> events.contains("update car1"));
            store.execute("DELETE FROM cars WHERE _id = 'car0'").toCompletableFuture().get(10, TimeUnit.SECONDS);
            eventually(() -> events.contains("delete #0"));
            System.out.println("probe: diff events -> " + events);
        } finally {
            observer.close();
        }
    }

    @Test
    void listenerExceptionClosesObserver() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger calls = new AtomicInteger();
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            calls.incrementAndGet();
            if (!result.getItems().isEmpty()) throw new IllegalStateException("listener bug");
        });
        eventually(() -> calls.get() == 1);
        insert(store, "car1", "Toyota", 1);
        eventually(observer::isClosed);
        insert(store, "car2", "Ford", 2);
        Thread.sleep(200);
        assertEquals(2, calls.get());

        // snippet:start java-observers-guard
        // An exception that escapes a listener CLOSES the observer: no more callbacks, no
        // error anywhere but the log. Catch inside every listener body.
        DittoStoreObserver guarded = store.registerObserver("SELECT * FROM cars", result -> {
            try {
                render(result);
            } catch (Exception e) {
                System.err.println("observer callback failed: " + e);
            }
        });
        // snippet:end java-observers-guard
        insert(store, "car3", "Kia", 3);
        Thread.sleep(200);
        assertFalse(guarded.isClosed());
        guarded.close();
    }

    private static void render(DittoQueryResult result) throws DittoException {
        for (DittoQueryResultItem item : result.getItems()) {
            if (item.getValue().get("make").asString().equals("Ford")) throw new IllegalStateException("bad row");
        }
    }

    @Test
    void publisher() throws Exception {
        Ditto ditto = dittos.open();
        DittoStore store = ditto.getStore();
        insert(store, "car1", "Toyota", 120);
        List<Integer> sizes = new CopyOnWriteArrayList<>();
        // snippet:start java-observers-publisher
        // observe() is a cold java.util.concurrent.Flow.Publisher: nothing is registered
        // until subscribe(); cancel() closes the underlying observer. The transform runs
        // per result and returns a CompletionStage, so you map inside it (the result is
        // closed when the stage completes) and emit plain Java values.
        Flow.Publisher<List<String>> makes = store.observe(
            "SELECT * FROM cars ORDER BY make",
            result -> {
                List<String> out = new ArrayList<>();
                for (DittoQueryResultItem item : result.getItems()) {
                    out.add(item.getValue().get("make").asStringOrNull());
                }
                return CompletableFuture.completedFuture(out);
            });

        AtomicReference<Flow.Subscription> handle = new AtomicReference<>();
        makes.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription subscription) {
                handle.set(subscription);
                subscription.request(Long.MAX_VALUE);   // or request(1) per item for backpressure
            }
            @Override public void onNext(List<String> value) {
                sizes.add(value.size());
            }
            @Override public void onError(Throwable failure) {
                System.err.println("observe failed: " + failure);
            }
            @Override public void onComplete() { }
        });
        // ...later, to stop observing:
        // handle.get().cancel();
        // snippet:end java-observers-publisher
        eventually(() -> sizes.contains(1));
        assertEquals(1, store.getObservers().size());
        insert(store, "car2", "Ford", 5);
        eventually(() -> sizes.contains(2));
        handle.get().cancel();
        eventually(() -> store.getObservers().isEmpty());

        AtomicReference<Throwable> error = new AtomicReference<>();
        CountDownLatch errored = new CountDownLatch(1);
        store.observe("DELETE FROM cars", r -> CompletableFuture.completedFuture(0)).subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription s) { s.request(1); }
            @Override public void onNext(Integer v) { }
            @Override public void onError(Throwable t) { error.set(t); errored.countDown(); }
            @Override public void onComplete() { }
        });
        boolean got = errored.await(5, TimeUnit.SECONDS);
        System.out.println("probe: observe(non-SELECT) -> onError=" + got + " " + error.get());
        assertTrue(got, "non-SELECT observe() must signal onError");
        assertInstanceOf(DittoException.StoreException.class, error.get());

        AtomicInteger delivered = new AtomicInteger();
        AtomicReference<Flow.Subscription> one = new AtomicReference<>();
        store.observe("SELECT * FROM cars", r -> CompletableFuture.completedFuture(r.getItems().size()))
            .subscribe(new Flow.Subscriber<>() {
                @Override public void onSubscribe(Flow.Subscription s) { one.set(s); s.request(1); }
                @Override public void onNext(Integer v) { delivered.incrementAndGet(); }
                @Override public void onError(Throwable t) { }
                @Override public void onComplete() { }
            });
        eventually(() -> delivered.get() == 1);
        for (int i = 0; i < 5; i++) insert(store, "x" + i, "Kia", i);
        Thread.sleep(300);
        System.out.println("probe: publisher request(1) then 5 writes -> onNext calls " + delivered.get());
        assertEquals(1, delivered.get(), "request(1) must hold back further emissions");
        one.get().request(1);
        eventually(() -> delivered.get() == 2);
        System.out.println("probe: after request(1) more -> onNext calls " + delivered.get());
        one.get().cancel();
    }

    // snippet:start java-observers-callback-bridge
    // Bridge an observer to any push-style consumer (an SSE emitter, a WebSocket
    // session, a metrics gauge). The observer owns the lifetime: close it when the
    // consumer goes away.
    static DittoStoreObserver watchCount(DittoStore store, Consumer<Integer> onCount) throws DittoException {
        return store.registerObserver(
            "SELECT * FROM cars",
            result -> onCount.accept(result.getItems().size()));
    }
    // snippet:end java-observers-callback-bridge

    @Test
    void subscriberCallback() throws Exception {
        DittoStore store = dittos.open().getStore();
        List<Integer> seen = new CopyOnWriteArrayList<>();
        DittoStoreObserver observer = watchCount(store, seen::add);
        eventually(() -> seen.contains(0));
        insert(store, "c", "Kia", 1);
        eventually(() -> seen.contains(1));
        observer.close();
    }

    @Test
    void registerErrors() throws Exception {
        DittoStore store = dittos.open().getStore();
        boolean rejectedDelete = false;
        // snippet:start java-observers-register-errors
        // Unlike execute(), registerObserver validates synchronously and throws.
        try {
            store.registerObserver("DELETE FROM cars", result -> { });
        } catch (DittoException.StoreException e) {
            // "<dql> Unsupported feature: non-SELECT statement in store observer"
            System.out.println("rejected: " + e.getMessage());
            // snippet:end java-observers-register-errors
            rejectedDelete = true;
            // snippet:start java-observers-register-errors
        }
        // snippet:end java-observers-register-errors
        assertTrue(rejectedDelete, "registerObserver(DELETE) must throw StoreException");
        DittoException invalid = assertThrows(DittoException.class,
            () -> store.registerObserver("SELEKT * FROM cars", result -> { }));
        System.out.println("probe: registerObserver(invalid DQL) -> " + invalid.getClass().getName() + ": " + invalid.getMessage());
    }
}
