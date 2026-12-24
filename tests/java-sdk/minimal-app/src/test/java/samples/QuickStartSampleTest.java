package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.io.File;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** The SKILL.md "Minimum viable app" excerpt, executed. */
class QuickStartSampleTest {

    static String quickStart(File dir, String databaseId, String license) throws Exception {
        // snippet:start java-excerpt-quickstart
        DittoConfig config = new DittoConfig.Builder(databaseId)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(dir.getAbsoluteFile()) // always absolute
            .build();
        Ditto ditto = DittoFactory.create(config); // not AutoCloseable
        try {
            ditto.setOfflineOnlyLicenseToken(license);
            ditto.getSync().start();

            DittoSyncSubscription subscription = ditto.getSync().registerSubscription("SELECT * FROM cars");
            CompletableFuture<String> firstMake = new CompletableFuture<>();
            DittoStoreObserver observer = ditto.getStore().registerObserver("SELECT * FROM cars", result -> {
                // Ditto thread; the result is closed on return: copy values out.
                if (!result.getItems().isEmpty()) {
                    try {
                        firstMake.complete(result.getItems().get(0).getValue().get("make").asString());
                    } catch (DittoException e) {
                        firstMake.completeExceptionally(e); // never let a listener throw
                    }
                }
            });

            ditto.getStore().execute(
                "INSERT INTO cars DOCUMENTS (:car) ON ID CONFLICT DO UPDATE",
                DittoCborSerializable.buildDictionary()
                    .put("car", DittoCborSerializable.buildDictionary()
                        .put("_id", "car1").put("make", "Toyota").build())
                    .build()
            ).toCompletableFuture().get(10, TimeUnit.SECONDS); // errors arrive here

            String make = firstMake.get(10, TimeUnit.SECONDS);
            observer.close();
            subscription.close();
            return make;
        } finally {
            ditto.close(); // closes any handle still open
        }
        // snippet:end java-excerpt-quickstart
    }

    @Test
    void quickStartRuns() throws Exception {
        assertEquals("Toyota", quickStart(TestDitto.freshDir(), TestDitto.DATABASE_ID, TestDitto.license()));
    }
}
