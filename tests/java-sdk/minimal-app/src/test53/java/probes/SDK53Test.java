package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAttachment;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.DittoSyncSubscriptionOptions;
import com.ditto.java.DittoSyncSubscriptionPriority;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

/** Executed evidence for the 5.3.0 additions: subscription priority, local attachment availability. */
class SDK53Test {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    @Test
    void subscriptionPriority() throws Exception {
        Ditto ditto = dittos.open();
        try (DittoSyncSubscription normal = ditto.getSync().registerSubscription("SELECT * FROM menu")) {
            assertEquals(DittoSyncSubscriptionPriority.NORMAL, normal.getPriority());
        }
        for (DittoSyncSubscriptionPriority priority : DittoSyncSubscriptionPriority.values()) {
            try (DittoSyncSubscription sub = ditto.getSync().registerSubscription(
                "SELECT * FROM orders", null,
                new DittoSyncSubscriptionOptions.Builder().priority(priority).build())) {
                assertEquals(priority, sub.getPriority());
            }
        }
        System.out.println("probe: priorities -> " + java.util.Arrays.toString(DittoSyncSubscriptionPriority.values()));
    }

    @Test
    void attachmentAvailableLocally() throws Exception {
        Ditto ditto = dittos.open();
        DittoAttachment attachment = await(ditto.getStore().newAttachment(new ByteArrayInputStream(new byte[] {1, 2, 3})));
        // Insert, read back the token, then check without fetching.
        await(ditto.getStore().execute("INSERT INTO COLLECTION docs (file ATTACHMENT) DOCUMENTS (:doc)",
            com.ditto.java.serialization.DittoCborSerializable.buildDictionary()
                .put("doc", com.ditto.java.serialization.DittoCborSerializable.buildDictionary()
                    .put("_id", "a1").put("file", attachment).build())
                .build()));
        var token = await(ditto.getStore().execute("SELECT * FROM COLLECTION docs (file ATTACHMENT)",
            r -> r.getItems().get(0).getValue().get("file").asAttachmentToken()));
        assertTrue(await(ditto.getStore().isAttachmentAvailableLocally(token)));
        attachment.close();
    }
}
