package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStore;
import com.ditto.java.DittoTransaction;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigInteger;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Executed samples for skills/java-sdk/references/store.md. */
class StoreSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    private static void seed(DittoStore store) throws Exception {
        await(store.execute("INSERT INTO cars DOCUMENTS (:a), (:b)",
            DittoCborSerializable.buildDictionary()
                .put("a", DittoCborSerializable.buildDictionary().put("_id", "car1").put("make", "Toyota").put("mileage", 120).build())
                .put("b", DittoCborSerializable.buildDictionary().put("_id", "car2").put("make", "Ford").put("mileage", 75).build())
                .build()));
    }

    // snippet:start java-store-execute-forms
    static void executeForms(DittoStore store) throws Exception {
        // 1. No handler: CompletionStage<Void>. For writes, DDL and ALTER SYSTEM.
        //    Ditto closes the result for you.
        store.execute(
            "UPDATE cars SET make = :make WHERE _id = :id",
            DittoCborSerializable.buildDictionary().put("make", "Lexus").put("id", "car1").build()
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);

        // 2. Handler: map the result to plain Java inside the handler. The result and its
        //    items are closed as soon as the handler returns; the stage completes with
        //    whatever the handler returned.
        List<String> makes = store.execute(
            "SELECT * FROM cars ORDER BY _id",
            result -> {
                List<String> out = new java.util.ArrayList<>();
                for (DittoQueryResultItem item : result.getItems()) {
                    out.add(item.getValue().get("make").asString());
                }
                return out;
            }
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        System.out.println("makes: " + makes);

        // 3. executeRaw: you own the DittoQueryResult. Close it (it is AutoCloseable).
        try (DittoQueryResult result = store.executeRaw("SELECT * FROM cars")
                .toCompletableFuture().get(10, TimeUnit.SECONDS)) {
            System.out.println("rows: " + result.getItems().size());
        }
    }
    // snippet:end java-store-execute-forms

    @Test
    void executeFormsRun() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        executeForms(store);
        assertEquals("Lexus", await(store.execute("SELECT * FROM cars WHERE _id = 'car1'",
            r -> r.getItems().get(0).getValue().get("make").asString())));
    }

    @Test
    void escapedResultIsClosed() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        // WRONG: returning the result (or its items) from the handler. They are closed when
        // the handler returns, so the first access afterwards throws
        // IllegalStateException: Query result item has already been closed.
        DittoQueryResult leaked = store.execute("SELECT * FROM cars", result -> result)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertThrows(IllegalStateException.class, () -> leaked.getItems().get(0).getValue());
    }

    // snippet:start java-store-arguments
    static DittoCborSerializable.Dictionary carArguments() {
        DittoCborSerializable.Dictionary car = DittoCborSerializable.buildDictionary()
            .put("_id", "car3")
            .put("make", "Volvo")
            .put("mileage", 42_000L)                              // long
            .put("price", 31_999.99)                              // double
            .put("electric", true)
            .put("vin", DittoCborSerializable.of(new BigInteger("18446744073709551615"))) // u64 max
            .put("notes", DittoCborSerializable.nullValue())      // explicit null
            .put("tags", DittoCborSerializable.buildArray().add("family").add("awd").build())
            .put("owner", DittoCborSerializable.buildDictionary() // nested object
                .put("name", "Ada")
                .put("since", 2021)
                .build())
            .build();
        // Placeholders are keyed without the leading ':'.
        return DittoCborSerializable.buildDictionary().put("car", car).build();
    }
    // snippet:end java-store-arguments

    @Test
    void argumentsAndReading() throws Exception {
        DittoStore store = dittos.open().getStore();
        await(store.execute("INSERT INTO cars DOCUMENTS (:car)", carArguments()));
        DittoCborSerializable.Dictionary value = await(store.execute(
            "SELECT * FROM cars WHERE _id = 'car3'", r -> r.getItems().get(0).getValue()));
        // snippet:start java-store-read-values
        String make = value.get("make").asString();                 // throws if not a string
        long mileage = value.get("mileage").asLong();
        double price = value.get("price").asDouble();
        boolean electric = value.get("electric").asBoolean();
        BigInteger vin = value.get("vin").asBigInteger();
        String ownerName = value.get("owner").asDictionary().get("name").asString();
        List<String> tags = new java.util.ArrayList<>();
        for (DittoCborSerializable tag : value.get("tags").asList()) {
            tags.add(tag.asString());
        }
        // Three flavours for optional fields:
        Long notesOrNull = value.get("notes").asLongOrNull();        // null on CBOR null OR wrong type
        String notes = value.get("notes").asNullableString();       // null on CBOR null, throws on wrong type
        boolean hasColor = !value.get("color").isNull();            // a missing key reads as CBOR null
        // snippet:end java-store-read-values
        assertEquals("Volvo", make);
        assertEquals(42_000L, mileage);
        assertEquals(31_999.99, price);
        assertTrue(electric);
        assertEquals(new BigInteger("18446744073709551615"), vin);
        assertEquals("Ada", ownerName);
        assertEquals(List.of("family", "awd"), tags);
        assertNull(notesOrNull);
        assertNull(notes);
        assertFalse(hasColor);
    }

    @Test
    void strictNumbers() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        DittoCborSerializable.Dictionary car = await(store.execute(
            "SELECT * FROM cars WHERE _id = 'car1'", r -> r.getItems().get(0).getValue()));
        // Accessors never convert between integer and floating-point CBOR. mileage was
        // written as an int, so asDouble() fails the read:
        // FatalException: Fatal error: Could not deserialize Double from 120
        assertThrows(DittoException.class, () -> car.get("mileage").asDouble());
        assertNull(car.get("mileage").asDoubleOrNull());
        double mileage = readNumber(car.get("mileage"));
        assertEquals(120.0, mileage);

        store.execute("INSERT INTO prices DOCUMENTS (:p)", DittoCborSerializable.buildDictionary()
            .put("p", DittoCborSerializable.buildDictionary().put("_id", "half").put("v", 0.5).put("cents", 0.1).build()).build())
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        DittoCborSerializable.Dictionary prices = await(store.execute("SELECT * FROM prices", r -> r.getItems().get(0).getValue()));
        System.out.println("probe: put(0.5) reads back as " + prices.get("v").getClass().getSimpleName()
            + " asDoubleOrNull=" + prices.get("v").asDoubleOrNull() + " asFloatOrNull=" + prices.get("v").asFloatOrNull() + "; put(0.1) as " + prices.get("cents").getClass().getSimpleName()
            + " asDoubleOrNull=" + prices.get("cents").asDoubleOrNull());
        assertEquals(0.5, readNumber(prices.get("v")));
        assertEquals(0.1, readNumber(prices.get("cents")));
        assertEquals(new BigInteger("18446744073709551615").doubleValue(),
            readNumber(DittoCborSerializable.of(new BigInteger("18446744073709551615"))));
        DittoCborSerializable.Dictionary aggregates = await(store.execute(
            "SELECT AVG(mileage) AS avg, SUM(mileage) AS total, COUNT(*) AS n, MAX(mileage) AS top FROM cars",
            r -> r.getItems().get(0).getValue()));
        System.out.println("probe: aggregates -> avg " + aggregates.get("avg").getClass().getSimpleName()
            + "=" + aggregates.get("avg") + ", sum " + aggregates.get("total").getClass().getSimpleName()
            + "=" + aggregates.get("total") + ", count " + aggregates.get("n").getClass().getSimpleName()
            + ", max " + aggregates.get("top").getClass().getSimpleName());
        DittoCborSerializable.Dictionary arithmetic = await(store.execute(
            "SELECT mileage * 2 AS doubled, mileage / 2 AS halved, mileage + 0.5 AS plus FROM cars WHERE _id = 'car1'",
            r -> r.getItems().get(0).getValue()));
        System.out.println("probe: arithmetic -> doubled " + arithmetic.get("doubled").getClass().getSimpleName()
            + "=" + arithmetic.get("doubled") + ", halved " + arithmetic.get("halved").getClass().getSimpleName()
            + "=" + arithmetic.get("halved") + ", plus " + arithmetic.get("plus").getClass().getSimpleName());
    }

    // snippet:start java-store-read-number
    /** Reads any numeric field as a double, whichever CBOR number type a peer wrote. */
    static double readNumber(DittoCborSerializable field) throws DittoException {
        Double asDouble = field.asDoubleOrNull();
        if (asDouble != null) return asDouble;
        // 5.0–5.3: a double that fits exactly in float32 (0.5, 31999.5) is stored as a
        // CBOR float32 and asDouble() rejects it. 5.4 reads it as a double.
        Float asFloat = field.asFloatOrNull();
        if (asFloat != null) return asFloat;
        Long asLong = field.asLongOrNull();
        if (asLong != null) return asLong;
        return field.asBigInteger().doubleValue();   // unsigned values above Long.MAX_VALUE
    }
    // snippet:end java-store-read-number

    // snippet:start java-store-json-record
    record CarView(String _id, String make, long mileage) { }

    // Jackson 3 (tools.jackson), which Spring Boot 4 ships. Configure it to ignore fields
    // the record does not declare: other peers may add fields at any time.
    static final JsonMapper JSON = JsonMapper.builder()
        .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    static CompletionStage<List<CarView>> allCars(DittoStore store) {
        return store.execute("SELECT * FROM cars ORDER BY _id", result -> {
            List<CarView> cars = new java.util.ArrayList<>();
            for (DittoQueryResultItem item : result.getItems()) {
                cars.add(JSON.readValue(item.getJsonString(), CarView.class));
            }
            return cars;
        });
    }
    // snippet:end java-store-json-record

    @Test
    void jsonRecords() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        await(store.execute("UPDATE cars SET color = 'red' WHERE _id = 'car1'"));
        List<CarView> cars = await(allCars(store));
        assertEquals(List.of(new CarView("car1", "Toyota", 120), new CarView("car2", "Ford", 75)), cars);
    }

    @Test
    void mutationResult() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        Set<String> changed = store.execute(
            "UPDATE cars SET serviced = true WHERE mileage > :limit",
            DittoCborSerializable.buildDictionary().put("limit", 100).build(),
            result -> {
                Set<String> ids = new java.util.HashSet<>();
                for (DittoCborSerializable id : result.getMutatedDocumentIds()) {
                    ids.add(id.asString());            // _id values, typed as CBOR
                }
                System.out.println("commit " + result.getCommitId()); // local commit id of the write
                return ids;
            }
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertEquals(Set.of("car1"), changed);
    }

    @Test
    void upsertAndConflict() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        DittoCborSerializable.Dictionary args = DittoCborSerializable.buildDictionary()
            .put("car", DittoCborSerializable.buildDictionary().put("_id", "car1").put("make", "Toyota").put("mileage", 130).build())
            .build();
        // snippet:start java-store-insert-conflict
        // Plain INSERT of an _id that exists fails the stage (not the call). The message
        // ends "… using FAIL conflict policy"; the DittoException subclass differs by
        // version (StoreException on 5.0.x, UnknownException on 5.1+), so don't match on it.
        String conflict = null;
        try {
            store.execute("INSERT INTO cars DOCUMENTS (:car)", args)
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof DittoException
                    && e.getCause().getMessage().contains("FAIL conflict policy")) {
                conflict = e.getCause().getMessage(); // the document already exists
            } else {
                throw e;
            }
        }

        // Upsert instead: update the existing document's fields.
        store.execute("INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE", args)
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-store-insert-conflict
        assertNotNull(conflict, "plain INSERT of an existing _id fails the stage");
        assertEquals(130L, (long) await(store.execute("SELECT * FROM cars WHERE _id = 'car1'",
            r -> r.getItems().get(0).getValue().get("mileage").asLong())));
    }

    // snippet:start java-store-error-handling
    /** CompletionStage failures arrive wrapped; unwrap to reach the DittoException. */
    static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    static CompletionStage<Optional<String>> makeOf(DittoStore store, String id) {
        return store.execute(
                "SELECT * FROM cars WHERE _id = :id",
                DittoCborSerializable.buildDictionary().put("id", id).build(),
                result -> result.getItems().isEmpty()
                    ? Optional.<String>empty()
                    : Optional.of(result.getItems().get(0).getValue().get("make").asString()))
            .exceptionally(failure -> {
                if (unwrap(failure) instanceof DittoException.StoreException store1) {
                    // Invalid DQL, unsupported statement, read-only transaction, …
                    System.err.println("query rejected: " + store1.getReason());
                }
                throw failure instanceof CompletionException ce ? ce : new CompletionException(failure);
            });
    }
    // snippet:end java-store-error-handling

    @Test
    void errorHandling() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        assertEquals(Optional.of("Toyota"), await(makeOf(store, "car1")));
        assertEquals(Optional.empty(), await(makeOf(store, "nope")));

        // WRONG: execute() reports query failures through the stage, so this catch never
        // runs and the error is dropped unless something waits on the stage.
        try {
            store.execute("SELEKT * FROM cars"); // returns a failed stage, does not throw
        } catch (RuntimeException e) {
            throw new AssertionError("not reached", e);
        }
        CompletableFuture<Void> bad = store.execute("SELEKT * FROM cars").toCompletableFuture();
        ExecutionException e = assertThrows(ExecutionException.class, () -> bad.get(10, TimeUnit.SECONDS));
        assertInstanceOf(DittoException.StoreException.class, unwrap(e));
    }

    // DittoStore and DittoTransaction both implement DittoQueryExecuting (execute and
    // executeRaw), so one data-access method serves both contexts.
    static CompletionStage<Void> setMileage(com.ditto.java.DittoQueryExecuting db, String id, long mileage) {
        return db.execute("UPDATE cars SET mileage = :m WHERE _id = :id",
            DittoCborSerializable.buildDictionary().put("m", mileage).put("id", id).build());
    }

    @Test
    void queryExecuting() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        await(setMileage(store, "car1", 1));
        await(store.<Void>transaction(tx -> setMileage(tx, "car2", 2)
            .thenApply(done -> new DittoTransaction.Result.Commit<Void>())));
        assertEquals(List.of(1L, 2L), await(store.execute("SELECT * FROM cars ORDER BY _id", r -> {
            List<Long> out = new java.util.ArrayList<>();
            for (DittoQueryResultItem item : r.getItems()) out.add(item.getValue().get("mileage").asLong());
            return out;
        })));
    }

    @Test
    void transactions() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        // snippet:start java-store-transaction
        // Move mileage between two documents atomically. The block returns a stage that
        // completes with Commit (persist, optionally with a value) or Rollback (discard).
        DittoTransaction.Result<Long> outcome = store.transaction("transfer-mileage", tx ->
            tx.execute("SELECT * FROM cars WHERE _id IN ['car1', 'car2'] ORDER BY _id",
                    result -> new long[] {
                        result.getItems().get(0).getValue().get("mileage").asLong(),
                        result.getItems().get(1).getValue().get("mileage").asLong()})
                .thenCompose(m -> m[0] < 100
                    ? CompletableFuture.completedFuture(new DittoTransaction.Result.Rollback<Long>())
                    // Bind computed values: 5.0.x rejects field references such as
                    // SET mileage = mileage - 100 ("Document references in mutation values").
                    : tx.execute("UPDATE cars SET mileage = :m WHERE _id = 'car1'",
                            DittoCborSerializable.buildDictionary().put("m", m[0] - 100).build())
                        .thenCompose(done -> tx.execute("UPDATE cars SET mileage = :m WHERE _id = 'car2'",
                            DittoCborSerializable.buildDictionary().put("m", m[1] + 100).build()))
                        .thenApply(done -> new DittoTransaction.Result.Commit<>(m[0] - 100)))
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);

        if (outcome instanceof DittoTransaction.Result.Commit<Long> commit) {
            System.out.println("committed, car1 now " + commit.getValue());
        } else {
            System.out.println("rolled back");
        }
        // snippet:end java-store-transaction
        assertInstanceOf(DittoTransaction.Result.Commit.class, outcome);
        assertEquals(175L, (long) await(store.execute("SELECT * FROM cars WHERE _id = 'car2'",
            r -> r.getItems().get(0).getValue().get("mileage").asLong())));

        // Read-only transactions run concurrently with each other and see one snapshot.
        // A mutating statement inside one fails with StoreException (TransactionReadOnly):
        // "<store> A mutating DQL query was attempted using a read-only transaction."
        DittoTransaction.Result<Long> snapshot = store.<Long>transaction(true, tx ->
            tx.execute("SELECT COUNT(*) AS n FROM cars",
                    result -> result.getItems().get(0).getValue().get("n").asLong())
                .thenApply(n -> new DittoTransaction.Result.Commit<>(n))
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertEquals(2L, ((DittoTransaction.Result.Commit<Long>) snapshot).getValue());

        AtomicReference<String> hint = new AtomicReference<>();
        await(store.<Void>transaction("named", tx -> {
            hint.set(tx.getInfo().getHint() + "/" + tx.getInfo().isReadOnly());
            return CompletableFuture.completedFuture(new DittoTransaction.Result.Commit<Void>());
        }));
        assertEquals("named/false", hint.get());
    }

    @Test
    void indexing() throws Exception {
        DittoStore store = dittos.open().getStore();
        seed(store);
        // snippet:start java-store-index
        store.execute("CREATE INDEX IF NOT EXISTS cars_make ON cars (make)")
            .toCompletableFuture().get(10, TimeUnit.SECONDS);

        List<String> indexes = store.execute("SELECT * FROM system:indexes", result -> {
            List<String> out = new java.util.ArrayList<>();
            for (DittoQueryResultItem item : result.getItems()) {
                out.add(item.getValue().get("_id").asString());   // "<collection>.<index>"
            }
            return out;
        }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-store-index
        assertTrue(indexes.contains("cars.cars_make"));

        String plan = store.execute("EXPLAIN SELECT * FROM cars WHERE make = 'Ford'",
            r -> r.getItems().get(0).getJsonString()).toCompletableFuture().get(10, TimeUnit.SECONDS);
        System.out.println("probe: EXPLAIN -> " + (plan.length() > 300 ? plan.substring(0, 300) + "…" : plan)
            + " usesIndex=" + plan.contains("cars_make"));
        assertTrue(plan.contains("cars_make"), "EXPLAIN should reference the cars_make index: " + plan);

        await(store.execute("DROP INDEX cars_make ON cars"));
        System.out.println("probe: DROP INDEX ... ON cars -> ok");
        List<String> afterDrop = store.execute("SELECT * FROM system:indexes", result -> {
            List<String> out = new java.util.ArrayList<>();
            for (DittoQueryResultItem item : result.getItems()) {
                out.add(item.getValue().get("_id").asString());
            }
            return out;
        }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertFalse(afterDrop.contains("cars.cars_make"), "index should be removed by DROP INDEX");
    }

    @Test
    void evict() throws Exception {
        com.ditto.java.Ditto ditto = dittos.open();
        DittoStore store = ditto.getStore();
        seed(store);
        // snippet:start java-store-evict
        // EVICT removes documents from THIS peer only (no tombstone, nothing syncs). Cancel
        // the subscriptions that match them first, or sync brings them straight back.
        Set<String> evicted = store.execute(
            "EVICT FROM cars WHERE mileage < :max",
            DittoCborSerializable.buildDictionary().put("max", 100).build(),
            result -> {
                Set<String> ids = new java.util.HashSet<>();
                for (DittoCborSerializable id : result.getMutatedDocumentIds()) ids.add(id.asString());
                return ids;
            }
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-store-evict
        assertEquals(Set.of("car2"), evicted);
        System.out.println("probe: disk usage after evict -> " + ditto.getDiskUsage().getCurrent().getSizeInBytes());
    }
}
