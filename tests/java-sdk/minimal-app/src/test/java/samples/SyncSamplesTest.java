package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoException;
import com.ditto.java.DittoQueryResult;
import com.ditto.java.DittoQueryResultItem;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Executed evidence for skills/java-sdk/references/sync.md (CAP-07, CAP-14). */
class SyncSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    static DittoSyncSubscription subscribe(Ditto ditto) throws DittoException {
        // snippet:start java-sync-subscribe
        // Keep the handle: the subscription lives until close() (or ditto.close()).
        DittoSyncSubscription subscription = ditto.getSync().registerSubscription(
            "SELECT * FROM cars WHERE make = :make",
            DittoCborSerializable.buildDictionary().put("make", "Toyota").build());
        // snippet:end java-sync-subscribe
        return subscription;
    }

    static void unsubscribe(DittoSyncSubscription subscription) throws IOException {
        // snippet:start java-sync-close
        subscription.close();   // Closeable: close() is declared to throw IOException; idempotent
        // snippet:end java-sync-close
    }

    @Test
    void subscribeListAndClose() throws Exception {
        Ditto ditto = dittos.open();
        DittoSyncSubscription subscription = subscribe(ditto);
        assertEquals("{\"make\":\"Toyota\"}", subscription.getQueryArgumentsJsonString());
        List<String> listed = listSubscriptions(ditto);
        assertEquals(1, listed.size());
        unsubscribe(subscription);
        assertTrue(subscription.isClosed());
        assertTrue(ditto.getSync().getSubscriptions().isEmpty());
        unsubscribe(subscription);
    }

    static List<String> listSubscriptions(Ditto ditto) {
        // snippet:start java-sync-list
        List<String> active = new ArrayList<>();
        for (DittoSyncSubscription s : ditto.getSync().getSubscriptions()) {
            active.add(s.getQuery() + " " + s.getQueryArgumentsJsonString());
        }
        // snippet:end java-sync-list
        return active;
    }

    @Test
    void subscribeWorksBeforeStart() throws Exception {
        Ditto ditto = dittos.open();
        assertFalse(ditto.getSync().isActive());
        DittoSyncSubscription s = ditto.getSync().registerSubscription("SELECT * FROM cars");
        assertFalse(s.isClosed());
    }

    static void setSyncScopes(Ditto ditto) throws Exception {
        // snippet:start java-sync-scopes
        // Before sync.start(); scopes are in memory, so re-apply after every DittoFactory.create.
        ditto.getStore().execute(
            "ALTER SYSTEM SET USER_COLLECTION_SYNC_SCOPES = :scopes",
            DittoCborSerializable.buildDictionary()
                .put("scopes", DittoCborSerializable.buildDictionary()
                    .put("local_drafts", "LocalPeerOnly")    // never leaves this process
                    .put("telemetry", "BigPeerOnly")         // Ditto Server only
                    .build())
                .build()
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);   // completes exceptionally on bad DQL
        ditto.getSync().start();
        // snippet:end java-sync-scopes
    }

    @Test
    void syncScopesApplyAndReadBack() throws Exception {
        Ditto ditto = dittos.open();
        setSyncScopes(ditto);
        String json = TestDitto.await(ditto.getStore().execute("SHOW USER_COLLECTION_SYNC_SCOPES",
            shown -> shown.getItems().get(0).getJsonString()));
        System.out.println("SHOW USER_COLLECTION_SYNC_SCOPES -> " + json);
        assertTrue(json.contains("local_drafts") && json.contains("LocalPeerOnly"));
    }

    static List<String> syncStatus(Ditto ditto) throws Exception {
        // snippet:start java-sync-status
        // Local-only collection; one document per remote peer connection.
        List<String> lines = ditto.getStore().execute("SELECT * FROM system:data_sync_info", result -> {
            List<String> rows = new ArrayList<>();
            for (DittoQueryResultItem item : result.getItems()) {
                DittoCborSerializable.Dictionary doc = item.getValue();
                DittoCborSerializable.Dictionary documents = doc.get("documents").asDictionary();
                rows.add(doc.get("_id").asString()
                    + " server=" + doc.get("is_ditto_server").asBoolean()
                    + " status=" + documents.get("sync_session_status").asString()
                    + " syncedUpTo=" + documents.get("synced_up_to_local_commit_id").asLongOrNull());
            }
            return rows;                       // copy out: the result closes when the handler returns
        }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-sync-status
        return lines;
    }

    static Long writeAndGetCommitId(Ditto ditto) throws Exception {
        // snippet:start java-sync-commit-id
        Long commitId = ditto.getStore().execute(
            "UPDATE cars SET color = 'blue' WHERE _id = :id",
            DittoCborSerializable.buildDictionary().put("id", "car-1").build(),
            DittoQueryResult::getCommitId           // null for SELECT; set for INSERT/UPDATE/DELETE
        ).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // The write has reached a peer once that peer's synced_up_to_local_commit_id >= commitId.
        // snippet:end java-sync-commit-id
        return commitId;
    }

    static boolean reachedPeer(Ditto ditto, String peerKey, long commitId) throws Exception {
        // snippet:start java-sync-commit-reached
        // Match _id in Java: `WHERE _id = :peer` on this collection matched no rows in testing.
        return ditto.getStore().execute("SELECT * FROM system:data_sync_info", result -> {
            for (DittoQueryResultItem item : result.getItems()) {
                DittoCborSerializable.Dictionary doc = item.getValue();
                if (!peerKey.equals(doc.get("_id").asString())) continue;
                Long synced = doc.get("documents").asDictionary()
                    .get("synced_up_to_local_commit_id").asLongOrNull();
                return synced != null && synced >= commitId;
            }
            return false;                                       // peer not connected (yet)
        }).toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-sync-commit-reached
    }

    @Test
    void syncStatusAndCommitTrackingAcrossTwoPeers() throws Exception {
        int port = TransportSamplesTest.freePort();
        Ditto hub = dittos.open();
        Ditto edge = dittos.open();
        for (Ditto d : List.of(hub, edge)) {
            d.updateTransportConfig(c -> {
                c.peerToPeer().lan().isEnabled(false);
                c.peerToPeer().bluetoothLe().isEnabled(false);
            });
        }
        TransportSamplesTest.listenTcp(hub, "127.0.0.1", port);
        TransportSamplesTest.connectTcp(edge, "127.0.0.1:" + port);
        hub.getSync().registerSubscription("SELECT * FROM cars");
        hub.getSync().start();
        edge.getSync().start();
        TestDitto.await(edge.getStore().execute("INSERT INTO cars DOCUMENTS (:car)",
            TestDitto.args("car", TestDitto.args("_id", "car-1", "make", "Ford"))));

        System.out.println("SELECT commitId: " + TestDitto.await(edge.getStore().execute("SELECT * FROM cars", r -> String.valueOf(r.getCommitId()))));
        Long commitId = writeAndGetCommitId(edge);
        assertNotNull(commitId);
        String hubKey = hub.getPresence().getGraph().getLocalPeer().getPeerKey();
        long deadline = System.currentTimeMillis() + 30_000;
        boolean reached = false;
        while (!reached && System.currentTimeMillis() < deadline) {
            reached = reachedPeer(edge, hubKey, commitId);
            if (!reached) Thread.sleep(200);
        }
        List<String> status = syncStatus(edge);
        System.out.println("commitId=" + commitId + " hubKey=" + hubKey + " reached=" + reached);
        System.out.println("data_sync_info on edge: " + status);
        assertTrue(reached, "commit reached hub");
        int byId = TestDitto.await(edge.getStore().execute("SELECT * FROM system:data_sync_info WHERE _id = :peer",
            TestDitto.args("peer", hubKey), r -> r.getItems().size()));
        int byCast = TestDitto.await(edge.getStore().execute("SELECT * FROM system:data_sync_info WHERE CAST(_id AS STRING) = :peer",
            TestDitto.args("peer", hubKey), r -> r.getItems().size()));
        System.out.println("data_sync_info WHERE _id = :peer -> " + byId + " row(s); CAST(_id AS STRING) = :peer -> " + byCast);
        assertTrue(status.stream().anyMatch(l -> l.startsWith(hubKey) && l.contains("status=Connected")));
    }

    @Test
    void dataSyncInfoObserverCadence() throws Exception {
        Ditto ditto = dittos.open();
        List<Long> times = new java.util.concurrent.CopyOnWriteArrayList<>();
        CompletableFuture<Void> three = new CompletableFuture<>();
        DittoStoreObserver observer = ditto.getStore().registerObserver("SELECT * FROM system:data_sync_info", result -> {
            times.add(System.currentTimeMillis());
            if (times.size() >= 3) three.complete(null);
        });
        try {
            three.get(10, TimeUnit.SECONDS);
            System.out.println("data_sync_info observer intervals ms: " + (times.get(1) - times.get(0)) + ", " + (times.get(2) - times.get(1)));
        } catch (java.util.concurrent.TimeoutException e) {
            System.out.println("data_sync_info observer fired " + times.size() + " time(s) in 10s with no peers");
        } finally {
            observer.close();
        }
    }
}
