package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoTransaction;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Executed samples and thread probes for skills/java-sdk/references/concurrency.md. */
class ConcurrencySamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static String thread() {
        String name = Thread.currentThread().getName();
        return name + (Thread.currentThread().isDaemon() ? " (daemon)" : "");
    }

    @Test
    void whereCallbacksRun() throws Exception {
        Ditto ditto = dittos.open();
        DittoStore store = ditto.getStore();
        Map<String, String> threads = new ConcurrentHashMap<>();
        threads.put("caller", thread());
        store.execute("INSERT INTO cars DOCUMENTS ({'_id': 'a', 'n': 1})").toCompletableFuture().get(10, TimeUnit.SECONDS);
        CompletableFuture<Void> done = store.execute("SELECT * FROM cars", r -> {
            threads.put("execute handler", thread());
            return 1;
        }).thenAccept(x -> threads.put("execute thenAccept (non-async)", thread())).toCompletableFuture();
        done.get(10, TimeUnit.SECONDS);
        store.execute("SELECT * FROM cars").thenRun(() -> threads.put("execute(no handler) thenRun", thread()))
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        store.<Void>transaction(tx -> {
            threads.put("transaction block", thread());
            return tx.execute("SELECT * FROM cars", r -> {
                threads.put("tx.execute handler", thread());
                return 0;
            }).thenApply(x -> {
                threads.put("tx.execute thenApply", thread());
                return new DittoTransaction.Result.Commit<Void>();
            });
        }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        CountDownLatch observed = new CountDownLatch(1);
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", r -> {
            threads.put("registerObserver listener", thread());
            observed.countDown();
        });
        assertTrue(observed.await(10, TimeUnit.SECONDS));
        observer.close();
        CountDownLatch presence = new CountDownLatch(1);
        var presenceObserver = ditto.getPresence().observe(graph -> {
            threads.put("presence observe", thread());
            presence.countDown();
        });
        assertTrue(presence.await(10, TimeUnit.SECONDS));
        presenceObserver.cancel();
        store.newAttachment(new java.io.ByteArrayInputStream(new byte[] {1, 2}))
            .thenAccept(a -> threads.put("newAttachment thenAccept", thread()))
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        new TreeMapPrinter(threads).print();
        String caller = threads.get("caller");
        assertNotEquals(caller, threads.get("execute handler"));
        assertNotEquals(caller, threads.get("registerObserver listener"));
        assertNotEquals(caller, threads.get("presence observe"));
        assertTrue(threads.get("registerObserver listener").contains("(daemon)"));
    }

    private record TreeMapPrinter(Map<String, String> threads) {
        void print() {
            new java.util.TreeMap<>(threads).forEach((k, v) -> System.out.println("probe: thread[" + k + "] -> " + v));
        }
    }

    @Test
    void blockingInsideCallbacks() throws Exception {
        DittoStore store = dittos.open().getStore();
        store.execute("INSERT INTO cars DOCUMENTS ({'_id': 'a', 'n': 1})").toCompletableFuture().get(10, TimeUnit.SECONDS);

        // Blocking on a nested execute from inside an execute handler.
        int nested = store.execute("SELECT * FROM cars", r ->
            store.execute("SELECT * FROM cars", r2 -> r2.getItems().size()).toCompletableFuture().get(5, TimeUnit.SECONDS)
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        System.out.println("probe: blocking get() on nested execute inside an execute handler -> ok (" + nested + ")");
        assertEquals(1, nested);

        // snippet:start java-concurrency-transaction-deadlock
        // WRONG: store.execute inside a read-write transaction waits for that transaction
        // to finish, and the transaction waits for it. Nothing fails; the stage never
        // completes. Use the tx handle for every statement inside the block.
        CompletableFuture<DittoTransaction.Result<Void>> stuck = store.<Void>transaction(tx ->
            store.execute("UPDATE cars SET n = 2 WHERE _id = 'a'")          // should be tx.execute
                .thenApply(done -> new DittoTransaction.Result.Commit<Void>())
        ).toCompletableFuture();
        try {
            stuck.get(5, TimeUnit.SECONDS);
        } catch (TimeoutException hung) {
            // Never completes: the symptom is a hang, not an exception from Ditto.
        }
        // snippet:end java-concurrency-transaction-deadlock
        assertFalse(stuck.isDone(), "store.execute inside a read-write transaction never completes");
        stuck.cancel(true);
        System.out.println("probe: store.execute (outside tx) inside a read-write transaction -> still pending after 5 s (deadlock)");
        // After cancelling the deadlocked stage, verify whether plain reads still work or remain blocked.
        try {
            store.execute("SELECT * FROM cars").toCompletableFuture().get(5, TimeUnit.SECONDS);
            System.out.println("probe: store usable after that -> yes");
        } catch (Exception e) {
            System.out.println("probe: store usable after that -> " + e);
        }
    }

    @Test
    void observerWritesAndBlocking() throws Exception {
        DittoStore store = dittos.open().getStore();
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> outcome = new AtomicReference<>("none");
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", r -> {
            int call = calls.incrementAndGet();
            if (call == 2) {
                try {
                    store.execute("INSERT INTO log DOCUMENTS ({'_id': 'x'}) ON ID CONFLICT DO UPDATE")
                        .toCompletableFuture().get(5, TimeUnit.SECONDS);
                    outcome.set("blocking write to another collection inside listener -> ok");
                } catch (Exception e) {
                    outcome.set("blocking write inside listener -> " + e);
                }
            }
        });
        store.execute("INSERT INTO cars DOCUMENTS ({'_id': 'a'})").toCompletableFuture().get(10, TimeUnit.SECONDS);
        long deadline = System.currentTimeMillis() + 10_000;
        while (outcome.get().equals("none") && System.currentTimeMillis() < deadline) Thread.sleep(20);
        System.out.println("probe: " + outcome.get());
        assertTrue(outcome.get().endsWith("-> ok"), outcome.get());
        observer.close();
    }

    @Test
    void parallelWriters() throws Exception {
        DittoStore store = dittos.open().getStore();
        // snippet:start java-concurrency-parallel-writes
        // DittoStore is thread-safe: call it from any thread. Fan out with the stages
        // themselves rather than a thread per write.
        List<CompletableFuture<Void>> writes = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            writes.add(store.execute(
                "INSERT INTO events DOCUMENTS (:e)",
                DittoCborSerializable.buildDictionary()
                    .put("e", DittoCborSerializable.buildDictionary().put("_id", "e" + i).put("seq", i).build())
                    .build()
            ).toCompletableFuture());
        }
        CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);
        // snippet:end java-concurrency-parallel-writes
        assertEquals(200L, (long) store.execute("SELECT COUNT(*) AS n FROM events",
            r -> r.getItems().get(0).getValue().get("n").asLong()).toCompletableFuture().get(10, TimeUnit.SECONDS));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int base = t * 100;
            futures.add(pool.submit(() -> {
                for (int i = 0; i < 25; i++) {
                    store.execute("UPDATE events SET touched = true WHERE seq = :s",
                        DittoCborSerializable.buildDictionary().put("s", base / 4 + i).build()).toCompletableFuture().get(10, TimeUnit.SECONDS);
                }
                return null;
            }));
        }
        for (var f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        System.out.println("probe: 8 platform threads x 25 blocking get() writes -> ok");
    }

    @Test
    void transactionsSerialize() throws Exception {
        DittoStore store = dittos.open().getStore();
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> order = new java.util.concurrent.CopyOnWriteArrayList<>();
        CompletableFuture<DittoTransaction.Result<Void>> first = store.<Void>transaction("first", tx -> {
            order.add("first:start");
            firstEntered.countDown();
            return CompletableFuture.runAsync(() -> {
                try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }).thenCompose(x -> tx.execute("INSERT INTO t DOCUMENTS ({'_id': 'one'})"))
              .thenApply(x -> { order.add("first:end"); return new DittoTransaction.Result.Commit<Void>(); });
        }).toCompletableFuture();
        assertTrue(firstEntered.await(10, TimeUnit.SECONDS));
        CompletableFuture<DittoTransaction.Result<Void>> second = store.<Void>transaction("second", tx -> {
            order.add("second:start");
            return CompletableFuture.completedFuture(new DittoTransaction.Result.Commit<Void>());
        }).toCompletableFuture();
        CompletableFuture<Integer> plainRead = store.execute("SELECT * FROM t", r -> {
            order.add("plain read");
            return r.getItems().size();
        }).toCompletableFuture();
        CompletableFuture<Integer> readOnly = store.<Integer>transaction(true, tx -> {
            order.add("read-only tx");
            return CompletableFuture.completedFuture(new DittoTransaction.Result.Commit<>(0));
        }).thenApply(r -> 0).toCompletableFuture();
        CompletableFuture<Void> plainWrite = store.execute("INSERT INTO other DOCUMENTS ({'_id': 'w'})")
            .thenRun(() -> order.add("plain write")).toCompletableFuture();
        Thread.sleep(500);
        order.add("released");
        release.countDown();
        CompletableFuture.allOf(first, second, plainRead, readOnly, plainWrite).get(20, TimeUnit.SECONDS);
        System.out.println("probe: transaction ordering -> " + order);
        assertTrue(order.indexOf("first:end") < order.indexOf("second:start"),
            "second read-write transaction must wait for first to end: " + order);
        assertTrue(order.indexOf("plain read") < order.indexOf("released"),
            "plain read must not block on an active read-write transaction: " + order);
        assertTrue(order.indexOf("read-only tx") < order.indexOf("released"),
            "read-only transaction must not block on an active read-write transaction: " + order);
    }

    // snippet:start java-concurrency-offload
    // Ditto completes stages on its own worker threads. A non-async continuation
    // (thenApply, thenAccept, …) runs on that thread too; move CPU- or I/O-heavy follow-up
    // work onto your executor with the *Async variants.
    static CompletionStage<Integer> countAndReport(DittoStore store, ExecutorService appExecutor) {
        return store.execute("SELECT * FROM cars", result -> {
                List<String> ids = new ArrayList<>();             // copy on Ditto's thread
                for (DittoQueryResultItem item : result.getItems()) {
                    ids.add(item.getValue().get("_id").asStringOrNull());
                }
                return ids;
            })
            .thenApplyAsync(ids -> {                              // runs on appExecutor
                expensiveReport(ids);
                return ids.size();
            }, appExecutor);
    }
    // snippet:end java-concurrency-offload

    private static final AtomicReference<String> reportThread = new AtomicReference<>();

    private static void expensiveReport(List<String> ids) {
        reportThread.set(Thread.currentThread().getName());
    }

    @Test
    void offload() throws Exception {
        DittoStore store = dittos.open().getStore();
        store.execute("INSERT INTO cars DOCUMENTS ({'_id': 'a'})").toCompletableFuture().get(10, TimeUnit.SECONDS);
        ExecutorService app = Executors.newSingleThreadExecutor(r -> new Thread(r, "app-worker"));
        assertEquals(1, countAndReport(store, app).toCompletableFuture().get(10, TimeUnit.SECONDS));
        assertEquals("app-worker", reportThread.get());
        app.shutdown();
    }

    @Test
    void blockingCaller() throws Exception {
        DittoStore store = dittos.open().getStore();
        // snippet:start java-concurrency-blocking-caller
        // On a request thread (Spring MVC, a CLI, a test) blocking is fine: bound the wait
        // and unwrap the failure. Never do this on a Ditto callback thread.
        try {
            long count = store.execute("SELECT COUNT(*) AS n FROM cars",
                    result -> result.getItems().get(0).getValue().get("n").asLong())
                .toCompletableFuture()
                .get(5, TimeUnit.SECONDS);
            System.out.println(count + " cars");
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException("query failed", e.getCause()); // the DittoException
        } catch (TimeoutException e) {
            throw new IllegalStateException("query timed out", e);
        }
        // snippet:end java-concurrency-blocking-caller
    }

    @Test
    void closeWhileListening() throws Exception {
        Ditto ditto = dittos.open();
        DittoStore store = ditto.getStore();
        CountDownLatch inListener = new CountDownLatch(1);
        AtomicReference<String> after = new AtomicReference<>("not run");
        DittoStoreObserver observer = store.registerObserver("SELECT * FROM cars", r -> {
            inListener.countDown();
            try {
                Thread.sleep(500);
                after.set("listener finished; items=" + r.getItems().size());
            } catch (Throwable t) {
                after.set("listener saw " + t);
            }
        });
        assertTrue(inListener.await(10, TimeUnit.SECONDS));
        long start = System.nanoTime();
        observer.close();
        long closeMs = (System.nanoTime() - start) / 1_000_000;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (after.get().equals("not run") && System.nanoTime() < deadline) Thread.sleep(20);
        System.out.println("probe: observer.close() during a running listener returned after " + closeMs + " ms; " + after.get());
        assertTrue(after.get().startsWith("listener finished"), after.get());
    }
}
