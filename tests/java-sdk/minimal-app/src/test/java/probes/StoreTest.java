package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static probes.TestDitto.args;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAttachment;
import com.ditto.java.DittoAttachmentFetchResult;
import com.ditto.java.DittoAttachmentToken;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoTransaction;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Executed evidence for skills/java-sdk/references/store.md, attachments.md and errors.md. */
class StoreTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static DittoCborSerializable.Dictionary car(String id, String make, int mileage) {
        return args("_id", id, "make", make, "mileage", mileage);
    }

    @Test
    void executeFormsAndValueAccessors() throws Exception {
        DittoStore store = dittos.open().getStore();
        // Fire-and-forget form: CompletionStage<Void>, result closed for you.
        await(store.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("c1", "Toyota", 120))));

        // Handler form: copy values out inside the handler.
        long mileage = await(store.execute("SELECT * FROM cars WHERE _id = :id", args("id", "c1"),
            result -> result.getItems().get(0).getValue().get("mileage").asLong()));
        assertEquals(120L, mileage);

        // An int written through put(String, int) reads back through every integer accessor.
        DittoCborSerializable.Dictionary value = await(store.execute("SELECT * FROM cars",
            result -> result.getItems().get(0).getValue()));
        assertEquals(120, value.get("mileage").asInt());
        System.out.println("probe: mileage as CBOR -> " + value.get("mileage").getClass().getSimpleName());
        // Accessors do not convert between integer and floating-point CBOR types.
        DittoException notDouble = assertThrows(DittoException.class, () -> value.get("mileage").asDouble());
        System.out.println("probe: asDouble() on an integer -> " + notDouble.getClass().getName() + ": " + notDouble.getMessage());
        assertNull(value.get("mileage").asDoubleOrNull());

        // A missing key: what does get() return?
        DittoCborSerializable missing = value.get("color");
        System.out.println("probe: missing key -> " + missing.getClass().getSimpleName() + " isNull=" + missing.isNull());
        assertTrue(missing.isNull());
        assertEquals(null, missing.asStringOrNull());
        DittoException wrongType = assertThrows(DittoException.class, () -> value.get("make").asLong());
        System.out.println("probe: asLong() on a string -> " + wrongType.getClass().getName() + ": " + wrongType.getMessage());

        // JSON escape hatch.
        String json = await(store.execute("SELECT * FROM cars", result -> result.getItems().get(0).getJsonString()));
        System.out.println("probe: jsonString -> " + json);
        assertTrue(json.contains("\"make\":\"Toyota\""));
    }

    @Test
    void resultEscapingTheHandlerIsClosed() throws Exception {
        DittoStore store = dittos.open().getStore();
        await(store.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("c1", "Toyota", 1))));

        DittoQueryResult leaked = await(store.execute("SELECT * FROM cars", result -> result));
        assertTrue(leaked.isClosed());
        Exception closed = assertThrows(Exception.class, () -> leaked.getItems().get(0).getValue());
        System.out.println("probe: result used after handler -> " + closed.getClass().getName() + ": " + closed.getMessage());

        List<? extends DittoQueryResultItem> leakedItems = await(store.execute("SELECT * FROM cars", DittoQueryResult::getItems));
        Exception itemClosed = assertThrows(Exception.class, () -> leakedItems.get(0).getValue());
        System.out.println("probe: items used after handler -> " + itemClosed.getClass().getName() + ": " + itemClosed.getMessage());

        // executeRaw: you own the result.
        try (DittoQueryResult raw = await(store.executeRaw("SELECT * FROM cars"))) {
            assertEquals(1, raw.getItems().size());
            assertFalse(raw.isClosed());
        }
    }

    @Test
    void mutationResultReportsIdsAndCommit() throws Exception {
        DittoStore store = dittos.open().getStore();
        try (DittoQueryResult raw = await(store.executeRaw(
            "INSERT INTO cars DOCUMENTS (:car)", args("car", car("c9", "Ford", 5))))) {
            System.out.println("probe: mutatedDocumentIds -> " + raw.getMutatedDocumentIds() + " commitId=" + raw.getCommitId());
            assertEquals(1, raw.getMutatedDocumentIds().size());
            assertEquals("c9", raw.getMutatedDocumentIds().iterator().next().asString());
            assertNotNull(raw.getCommitId());
        }
    }

    @Test
    void duplicateInsertFailsTheStage() throws Exception {
        DittoStore store = dittos.open().getStore();
        await(store.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("c1", "Toyota", 1))));
        CompletableFuture<Void> second = store.execute("INSERT INTO cars DOCUMENTS (:car)",
            args("car", car("c1", "Toyota", 2))).toCompletableFuture();

        // get() wraps in ExecutionException, join() in CompletionException; the cause is the DittoException.
        ExecutionException viaGet = assertThrows(ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
        System.out.println("probe: duplicate insert -> " + viaGet.getCause().getClass().getName() + ": " + viaGet.getCause().getMessage());
        assertInstanceOf(DittoException.class, viaGet.getCause());
        CompletionException viaJoin = assertThrows(CompletionException.class, second::join);
        // The subclass changed: StoreException on 5.0.x, UnknownException from 5.1. Match the
        // message (or catch DittoException), not the subclass.
        Class<? extends DittoException> expected = com.ditto.java.Ditto.VERSION.startsWith("5.0.")
            ? DittoException.StoreException.class : DittoException.UnknownException.class;
        assertTrue(expected.isInstance(viaJoin.getCause()), "expected " + expected.getName());
        assertTrue(viaJoin.getCause().getMessage().contains("using FAIL conflict policy"));

        // ON ID CONFLICT DO UPDATE is the upsert.
        await(store.execute("INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE", args("car", car("c1", "Toyota", 3))));
    }

    @Test
    void invalidDqlFailsTheStageNotTheCall() throws Exception {
        DittoStore store = dittos.open().getStore();
        // No exception at the call site: execute returns a failed stage.
        CompletableFuture<Void> bad = store.execute("SELEKT * FROM cars").toCompletableFuture();
        ExecutionException e = assertThrows(ExecutionException.class, () -> bad.get(10, TimeUnit.SECONDS));
        System.out.println("probe: invalid DQL -> " + e.getCause().getClass().getName() + ": " + e.getCause().getMessage());
        if (e.getCause() instanceof DittoException.StoreException s) System.out.println("probe: invalid DQL reason -> " + s.getReason());
    }

    @Test
    void handlerExceptionFailsTheStage() throws Exception {
        DittoStore store = dittos.open().getStore();
        CompletableFuture<Object> failing = store.execute("SELECT * FROM cars",
            result -> { throw new IllegalStateException("boom"); }).toCompletableFuture();
        ExecutionException e = assertThrows(ExecutionException.class, () -> failing.get(10, TimeUnit.SECONDS));
        System.out.println("probe: handler throws -> " + e.getCause().getClass().getName() + ": " + e.getCause().getMessage());
    }

    @Test
    void transactionsCommitRollbackAndReadOnly() throws Exception {
        DittoStore store = dittos.open().getStore();
        DittoTransaction.Result<String> committed = await(store.transaction("probe-commit", tx ->
            tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t1", "Saab", 1)))
                .thenCompose(done -> tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t2", "Saab", 2))))
                .thenApply(done -> new DittoTransaction.Result.Commit<>(tx.getInfo().getHint()))));
        assertInstanceOf(DittoTransaction.Result.Commit.class, committed);
        assertEquals("probe-commit", ((DittoTransaction.Result.Commit<String>) committed).getValue());

        DittoTransaction.Result<Void> rolledBack = await(store.transaction(tx ->
            tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t3", "Saab", 3)))
                .thenApply(done -> new DittoTransaction.Result.Rollback<>())));
        assertInstanceOf(DittoTransaction.Result.Rollback.class, rolledBack);

        // A failed stage inside the block rolls everything back and fails the outer stage.
        CompletableFuture<DittoTransaction.Result<Void>> failed = store.<Void>transaction(tx ->
            tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t4", "Saab", 4)))
                .thenCompose(done -> tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t1", "dup", 0))))
                .thenApply(done -> new DittoTransaction.Result.Commit<Void>())).toCompletableFuture();
        ExecutionException e = assertThrows(ExecutionException.class, () -> failed.get(10, TimeUnit.SECONDS));
        System.out.println("probe: failing statement in transaction -> " + e.getCause().getClass().getName() + ": " + e.getCause().getMessage());

        long count = await(store.execute("SELECT COUNT(*) AS n FROM cars",
            result -> result.getItems().get(0).getValue().get("n").asLong()));
        assertEquals(2L, count, "t1 and t2 only: t3 rolled back, t4 rolled back with the failed statement");

        CompletableFuture<DittoTransaction.Result<Void>> readOnly = store.<Void>transaction(true, tx ->
            tx.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("t5", "Saab", 5)))
                .thenApply(done -> new DittoTransaction.Result.Commit<Void>())).toCompletableFuture();
        ExecutionException ro = assertThrows(ExecutionException.class, () -> readOnly.get(10, TimeUnit.SECONDS));
        System.out.println("probe: mutation in read-only transaction -> " + ro.getCause().getClass().getName() + ": " + ro.getCause().getMessage());
        if (ro.getCause() instanceof DittoException.StoreException s) System.out.println("probe: read-only reason -> " + s.getReason());
    }

    @Test
    void indexAndEvict() throws Exception {
        DittoStore store = dittos.open().getStore();
        await(store.execute("INSERT INTO cars DOCUMENTS (:car)", args("car", car("e1", "Volvo", 1))));
        await(store.execute("CREATE INDEX IF NOT EXISTS cars_make ON cars (make)"));
        String indexes = await(store.execute("SELECT * FROM system:indexes",
            result -> result.getItems().stream().map(DittoQueryResultItem::getJsonString).toList().toString()));
        System.out.println("probe: system:indexes -> " + indexes);
        assertTrue(indexes.contains("cars_make"));

        await(store.execute("EVICT FROM cars WHERE _id = :id", args("id", "e1")));
        long left = await(store.execute("SELECT COUNT(*) AS n FROM cars", r -> r.getItems().get(0).getValue().get("n").asLong()));
        assertEquals(0L, left);
    }

    @Test
    void attachmentRoundTripLocally() throws Exception {
        Ditto ditto = dittos.open();
        DittoStore store = ditto.getStore();
        byte[] bytes = "hello attachment".getBytes(StandardCharsets.UTF_8);
        DittoAttachment attachment = await(store.newAttachment(new ByteArrayInputStream(bytes),
            args("name", "hello.txt")));
        System.out.println("probe: attachment id=" + attachment.getId() + " length=" + attachment.getLength());

        // The attachment object goes straight into the arguments; declare the field type.
        await(store.execute("INSERT INTO COLLECTION photos (image ATTACHMENT) DOCUMENTS (:doc)",
            DittoCborSerializable.buildDictionary()
                .put("doc", DittoCborSerializable.buildDictionary()
                    .put("_id", "p1")
                    .put("image", attachment)
                    .build())
                .build()));

        DittoAttachmentToken token = await(store.execute("SELECT * FROM COLLECTION photos (image ATTACHMENT) WHERE _id = 'p1'",
            result -> result.getItems().get(0).getValue().get("image").asAttachmentToken()));
        AtomicReference<String> progress = new AtomicReference<>("none");
        DittoAttachmentFetchResult fetched = await(store.fetchAttachment(token, (downloaded, total) -> {
            progress.set(downloaded + "/" + total);
            return CompletableFuture.completedFuture(null);
        }));
        assertInstanceOf(DittoAttachmentFetchResult.Completed.class, fetched);
        try (DittoAttachment local = fetched.asCompleted().getAttachment()) {
            assertEquals("hello attachment", new String(local.getData(), StandardCharsets.UTF_8));
            assertEquals("hello.txt", local.getMetadata().get("name").asString());
        }
        System.out.println("probe: local fetch progress callback -> " + progress.get());
        attachment.close();
    }
}
