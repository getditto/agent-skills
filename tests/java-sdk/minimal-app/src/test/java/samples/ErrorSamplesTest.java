package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Executed samples for skills/java-sdk/references/errors.md (5.0.4+). */
class ErrorSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    // snippet:start java-errors-await
    /** Waits for a Ditto stage and rethrows the DittoException that failed it. */
    static <T> T await(CompletionStage<T> stage) throws DittoException, InterruptedException, TimeoutException {
        try {
            return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof DittoException ditto) throw ditto;
            if (cause instanceof RuntimeException runtime) throw runtime; // e.g. thrown by your handler
            throw new CompletionException(cause);
        }
    }
    // snippet:end java-errors-await

    @Test
    void classify() throws Exception {
        Ditto ditto = dittos.open();
        String outcome = classify(ditto, "SELECT FROM WHERE");
        System.out.println("invalid DQL -> " + outcome);
        assertTrue(outcome.startsWith("bad query"));
        outcome = classify(ditto, "SELECT * FROM cars");
        assertEquals("ok", outcome);
    }

    private static String classify(Ditto ditto, String dql) throws Exception {
        String outcome;
        // snippet:start java-errors-classify
        try {
            await(ditto.getStore().execute(dql));
            outcome = "ok";
        } catch (DittoException.StoreException e) {
            var reason = e.getReason();
            if (reason instanceof DittoException.StoreExceptionReason.QueryInvalid
                    || reason instanceof DittoException.StoreExceptionReason.QueryNotSupported) {
                outcome = "bad query (a bug, do not retry): " + e.getMessage();
            } else if (reason instanceof DittoException.StoreExceptionReason.TransactionReadOnly) {
                outcome = "write inside a read-only transaction: " + e.getMessage();
            } else {
                outcome = "store failure: " + e.getMessage();
            }
        } catch (DittoException.FatalException e) {
            outcome = "instance unusable (closed?): close it and create a new one";
        } catch (DittoException e) {
            outcome = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        // snippet:end java-errors-classify
        return outcome;
    }

    @Test
    void duplicateInsert() throws Exception {
        Ditto ditto = dittos.open();
        var car = TestDitto.args("car", TestDitto.args("_id", "c1", "make", "Toyota"));
        await(ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:car)", car));
        DittoException e = assertThrows(DittoException.class,
            () -> await(ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:car)", car)));
        System.out.println("duplicate INSERT -> " + e.getClass().getName() + ": " + e.getMessage());
        // snippet:start java-errors-duplicate-insert
        // Make "already exists" a non-error instead of catching it: the exception class
        // differs between SDK lines (StoreException on 5.0, UnknownException on 5.1+).
        await(ditto.getStore().execute(
            "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO NOTHING", car)); // or DO UPDATE
        // snippet:end java-errors-duplicate-insert
    }

    static void startSync(Ditto ditto) {
        // snippet:start java-errors-sync-start
        try {
            ditto.getSync().start();       // throws synchronously, not via a stage
        } catch (DittoException.ActivationException e) {
            // Missing, expired or invalid license (offline/SharedKey identities).
            System.err.println("license problem: " + e.getMessage());
        } catch (DittoException.AuthenticationException e) {
            // Server connect without an expiration handler.
            System.err.println("auth not configured: " + e.getMessage());
        } catch (DittoException e) {
            System.err.println("sync failed to start: " + e.getMessage());
        }
        // snippet:end java-errors-sync-start
    }

    @Test
    void handlerExceptionAndSync() throws Exception {
        Ditto ditto = dittos.open();
        IllegalStateException mine = assertThrows(IllegalStateException.class, () ->
            await(ditto.getStore().execute("SELECT * FROM cars", r -> {
                throw new IllegalStateException("from handler");
            })));
        System.out.println("handler exception -> " + mine);

        Ditto unlicensed = dittos.openUnlicensed();
        startSync(unlicensed);
        DittoException.ActivationException a = assertThrows(DittoException.ActivationException.class,
            () -> unlicensed.getSync().start());
        System.out.println("unlicensed start -> reason=" + a.getReason().getClass().getSimpleName());
    }

    @Test
    void afterClose() throws Exception {
        Ditto ditto = dittos.open();
        ditto.close();
        DittoException e = assertThrows(DittoException.class, () -> await(ditto.getStore().execute("SELECT * FROM cars")));
        assertInstanceOf(DittoException.FatalException.class, e);
        System.out.println("execute after close -> " + e.getMessage());
    }
}
