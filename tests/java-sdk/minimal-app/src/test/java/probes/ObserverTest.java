package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static probes.TestDitto.args;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoDiff;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoSignalNext;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoStoreObserver;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Executed evidence for skills/java-sdk/references/observers.md and concurrency.md. */
class ObserverTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static void insert(DittoStore store, String id) throws Exception {
        await(store.execute("INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
            args("car", args("_id", id, "make", "Toyota"))));
    }

    private static void eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) throw new AssertionError("condition not met in 10 s");
            Thread.sleep(20);
        }
    }

    @Test
    void listenerThreadAndInitialDelivery() throws Exception {
        DittoStore store = dittos.open().getStore();
        BlockingQueue<Integer> counts = new LinkedBlockingQueue<>();
        Set<String> threads = ConcurrentHashMap.newKeySet();
        String caller = Thread.currentThread().getName();
        try (DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            threads.add(Thread.currentThread().getName() + (Thread.currentThread().isDaemon() ? " (daemon)" : ""));
            counts.add(result.getItems().size());
        })) {
            assertEquals(0, counts.poll(10, TimeUnit.SECONDS), "initial callback with the current (empty) result");
            insert(store, "c1");
            assertEquals(1, counts.poll(10, TimeUnit.SECONDS));
            assertFalse(observer.isClosed());
        }
        System.out.println("probe: registerObserver listener threads -> " + threads + " (caller " + caller + ")");
        assertFalse(threads.contains(caller));
    }

    @Test
    void nonSelectQueryIsRejectedSynchronously() throws Exception {
        DittoStore store = dittos.open().getStore();
        DittoException e = assertThrows(DittoException.class,
            () -> store.registerObserver("DELETE FROM cars", result -> { }));
        System.out.println("probe: registerObserver(DELETE) -> " + e.getClass().getName() + ": " + e.getMessage());
        if (e instanceof DittoException.StoreException s) System.out.println("probe: reason -> " + s.getReason());
        assertInstanceOf(DittoException.StoreException.class, e);
        assertTrue(e.getMessage().contains("non-SELECT statement in store observer"));
    }

    @Test
    void exceptionInListenerDoesWhat() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger calls = new AtomicInteger();
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            calls.incrementAndGet();
            if (!result.getItems().isEmpty()) throw new IllegalStateException("listener failure");
        });
        eventually(() -> calls.get() == 1);
        insert(store, "c1");
        eventually(observer::isClosed);
        insert(store, "c2");
        Thread.sleep(300);
        System.out.println("probe: after a throwing listener -> calls=" + calls.get() + " observer.isClosed=" + observer.isClosed());
        assertTrue(observer.isClosed(), "an exception escaping the listener closes the observer");
        assertEquals(2, calls.get(), "initial empty result, then the throwing call; nothing after");
        observer.close();
    }

    @Test
    void withheldSignalNextPausesDelivery() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<DittoSignalNext> pending = new AtomicReference<>();
        BlockingQueue<Integer> sizes = new LinkedBlockingQueue<>();
        // Typed parameters: an untyped (a, b) lambda is ambiguous with the diff overload.
        try (DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", (DittoQueryResult result, DittoSignalNext signalNext) -> {
            calls.incrementAndGet();
            sizes.add(result.getItems().size());
            pending.set(signalNext); // do not signal yet
        })) {
            assertEquals(0, sizes.poll(10, TimeUnit.SECONDS));
            for (int i = 0; i < 5; i++) insert(store, "c" + i);
            Thread.sleep(1500);
            assertEquals(1, calls.get(), "no further callbacks until signal()");
            pending.get().signal();
            // Coalesced: one callback with the latest result, not five.
            assertEquals(5, sizes.poll(10, TimeUnit.SECONDS));
            Thread.sleep(500);
            System.out.println("probe: calls after one signal following 5 writes -> " + calls.get());
            assertEquals(2, calls.get());
            assertFalse(observer.isClosed());
        }
    }

    @Test
    void diffListenerReportsInsertionsAndUpdates() throws Exception {
        DittoStore store = dittos.open().getStore();
        insert(store, "c1");
        BlockingQueue<String> diffs = new LinkedBlockingQueue<>();
        try (DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars ORDER BY _id", (DittoQueryResult result, DittoDiff diff) ->
            diffs.add("size=" + result.getItems().size() + " ins=" + diff.getInsertions() + " upd=" + diff.getUpdates()
                + " del=" + diff.getDeletions()))) {
            String first = diffs.poll(10, TimeUnit.SECONDS);
            System.out.println("probe: first diff -> " + first);
            assertEquals("size=1 ins=[0] upd=[] del=[]", first);
            insert(store, "c2");
            assertEquals("size=2 ins=[1] upd=[] del=[]", diffs.poll(10, TimeUnit.SECONDS));
            await(store.execute("UPDATE cars SET make = 'Ford' WHERE _id = 'c1'"));
            assertEquals("size=2 ins=[] upd=[0] del=[]", diffs.poll(10, TimeUnit.SECONDS));
            assertFalse(observer.isClosed());
        }
    }

    @Test
    void flowPublisherObserve() throws Exception {
        DittoStore store = dittos.open().getStore();
        Flow.Publisher<Integer> counts = store.observe("SELECT * FROM cars",
            result -> CompletableFuture.completedFuture(result.getItems().size()));
        BlockingQueue<Integer> received = new LinkedBlockingQueue<>();
        AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
        Set<String> threads = ConcurrentHashMap.newKeySet();
        counts.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription s) { subscription.set(s); s.request(Long.MAX_VALUE); }
            @Override public void onNext(Integer n) { threads.add(Thread.currentThread().getName()); received.add(n); }
            @Override public void onError(Throwable t) { System.out.println("probe: publisher error " + t); }
            @Override public void onComplete() { System.out.println("probe: publisher complete"); }
        });
        assertEquals(0, received.poll(10, TimeUnit.SECONDS));
        insert(store, "c1");
        assertEquals(1, received.poll(10, TimeUnit.SECONDS));
        int observersBefore = store.getObservers().size();
        subscription.get().cancel();
        eventually(() -> store.getObservers().size() == observersBefore - 1);
        System.out.println("probe: observe() onNext threads -> " + threads + "; observers before/after cancel -> "
            + observersBefore + "/" + store.getObservers().size());
        assertEquals(observersBefore - 1, store.getObservers().size());
    }

    @Test
    void droppedHandleKeepsObserving() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger calls = new AtomicInteger();
        registerAndForget(store, calls);
        eventually(() -> calls.get() >= 1);
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(100);
        }
        insert(store, "c1");
        eventually(() -> calls.get() >= 2);
        System.out.println("probe: dropped observer handle after GC -> calls=" + calls.get() + " live observers=" + store.getObservers().size());
        assertTrue(calls.get() >= 2, "an unreferenced observer is not closed by GC");
        assertEquals(1, store.getObservers().size());
    }

    private static void registerAndForget(DittoStore store, AtomicInteger calls) throws DittoException {
        store.registerObserver("SELECT * FROM cars", result -> calls.incrementAndGet());
    }

    @Test
    void closingDittoClosesObserversAndLaterCallsFail() throws Exception {
        Ditto ditto = dittos.open();
        DittoStoreObserver observer = ditto.getStore().registerObserver("SELECT * FROM cars", r -> { });
        ditto.close();
        assertTrue(observer.isClosed());
        observer.close(); // idempotent
        ditto.close();    // idempotent
        CompletableFuture<Void> after = ditto.getStore().execute("SELECT * FROM cars").toCompletableFuture();
        Exception e = assertThrows(Exception.class, () -> after.get(10, TimeUnit.SECONDS));
        System.out.println("probe: execute after close -> " + e.getClass().getName() + " cause " + e.getCause());
        Exception register = assertThrows(Exception.class, () -> ditto.getStore().registerObserver("SELECT * FROM cars", r -> { }));
        System.out.println("probe: registerObserver after close -> " + register.getClass().getName() + ": " + register.getMessage());
    }

    @Test
    void listenerCallbacksAreSerialized() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        CountDownLatch done = new CountDownLatch(1);
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        try (DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", result -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            seen.add(Thread.currentThread().getName());
            try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            inFlight.decrementAndGet();
            if (result.getItems().size() == 10) done.countDown();
        })) {
            for (int i = 0; i < 10; i++) insert(store, "s" + i);
            assertTrue(done.await(20, TimeUnit.SECONDS));
            assertFalse(observer.isClosed());
        }
        System.out.println("probe: max concurrent listener calls -> " + maxInFlight.get() + "; callbacks=" + seen.size()
            + " threads=" + Set.copyOf(seen));
        assertEquals(1, maxInFlight.get());
        // 10 writes against a 200 ms listener: intermediate results are coalesced, so there
        // are fewer callbacks than writes + the initial one.
        assertTrue(seen.size() < 11, "slow listener coalesces intermediate results, got " + seen.size());
    }
}
