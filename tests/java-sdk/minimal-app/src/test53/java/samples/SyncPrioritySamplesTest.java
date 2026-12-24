package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.DittoSyncSubscriptionOptions;
import com.ditto.java.DittoSyncSubscriptionPriority;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

/** sync.md: subscription priorities (5.3.0+). */
class SyncPrioritySamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    static DittoSyncSubscription highPriority(Ditto ditto) throws DittoException {
        // snippet:start java-sync-priority
        // 5.3+: HIGH, NORMAL (default), LOW or BULK — a scheduling hint, not a filter.
        DittoSyncSubscription orders = ditto.getSync().registerSubscription(
            "SELECT * FROM orders WHERE status = :status",
            DittoCborSerializable.buildDictionary().put("status", "open").build(),
            new DittoSyncSubscriptionOptions.Builder()
                .priority(DittoSyncSubscriptionPriority.HIGH)
                .build());
        // snippet:end java-sync-priority
        return orders;
    }

    @Test
    void priorityRoundTrips() throws Exception {
        Ditto ditto = dittos.open();
        DittoSyncSubscription s = highPriority(ditto);
        assertEquals(DittoSyncSubscriptionPriority.HIGH, s.getPriority());
        DittoSyncSubscription plain = ditto.getSync().registerSubscription("SELECT * FROM cars");
        System.out.println("default priority: " + plain.getPriority());
        assertEquals(DittoSyncSubscriptionPriority.NORMAL, plain.getPriority());
    }
}
