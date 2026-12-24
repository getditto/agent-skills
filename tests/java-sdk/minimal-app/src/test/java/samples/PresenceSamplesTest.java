package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAsyncCancellable;
import com.ditto.java.DittoConnection;
import com.ditto.java.DittoConnectionRequestAuthorization;
import com.ditto.java.DittoException;
import com.ditto.java.DittoPeer;
import com.ditto.java.DittoPresenceGraph;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Executed evidence for skills/java-sdk/references/presence.md (CAP-13). */
class PresenceSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    static String describe(Ditto ditto) {
        // snippet:start java-presence-graph
        DittoPresenceGraph graph = ditto.getPresence().getGraph();   // point-in-time snapshot
        StringBuilder out = new StringBuilder("me: " + graph.getLocalPeer().getDeviceName() + "\n");
        for (DittoPeer peer : graph.getRemotePeers()) {
            out.append(peer.getDeviceName())
               .append(" key=").append(peer.getPeerKey())
               .append(" os=").append(peer.getOs())                  // nullable
               .append(" server=").append(peer.isConnectedToDittoServer());
            for (DittoConnection c : peer.getConnections()) {
                out.append(" via ").append(c.getConnectionType());    // BLUETOOTH, ACCESS_POINT, WEBSOCKET...
            }
            out.append('\n');
        }
        // snippet:end java-presence-graph
        return out.toString();
    }

    static DittoAsyncCancellable observe(Ditto ditto, List<Integer> remoteCounts) {
        // snippet:start java-presence-observe
        // Fires once immediately, then on every mesh change, on a Ditto worker thread.
        DittoAsyncCancellable presenceObserver = ditto.getPresence().observe(graph ->
            remoteCounts.add(graph.getRemotePeers().size()));
        // later: presenceObserver.cancel();   (idempotent; ditto.close() also stops it)
        // snippet:end java-presence-observe
        return presenceObserver;
    }

    static void setMetadata(Ditto ditto) {
        // snippet:start java-presence-metadata
        // Visible to other peers in the graph and in their connection-request handler.
        // JSON-compatible values only; at most 4 KB once encoded.
        ditto.getPresence().setPeerMetadata(Map.of("role", "hub", "site", "store-42"));
        String mine = ditto.getPresence().getPeerMetadataJsonString();   // {"role":"hub",...}
        // snippet:end java-presence-metadata
        if (!mine.contains("hub")) throw new AssertionError(mine);
    }

    static void onlyEdgesMayConnect(Ditto ditto) {
        // snippet:start java-presence-connection-handler
        // Called on a Ditto thread for each incoming connection. Answer within 10 s and never
        // throw — a timeout or exception denies the connection.
        ditto.getPresence().setConnectionRequestHandler(request -> {
            String role = request.getPeerMetadataObject().toMap().get("role") instanceof String s ? s : null;
            return CompletableFuture.completedFuture("edge".equals(role)
                ? DittoConnectionRequestAuthorization.ALLOW
                : DittoConnectionRequestAuthorization.DENY);
        });
        // snippet:end java-presence-connection-handler
    }

    private static void radiosOff(Ditto ditto) {
        ditto.updateTransportConfig(c -> {
            c.peerToPeer().lan().isEnabled(false);
            c.peerToPeer().bluetoothLe().isEnabled(false);
        });
    }

    @Test
    void singlePeerGraphObserveAndMetadata() throws Exception {
        Ditto ditto = dittos.open();
        System.out.print(describe(ditto));
        assertTrue(ditto.getPresence().getGraph().getRemotePeers().isEmpty());
        List<Integer> counts = new CopyOnWriteArrayList<>();
        DittoAsyncCancellable observer = observe(ditto, counts);
        long deadline = System.currentTimeMillis() + 5_000;
        while (counts.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50);
        assertEquals(List.of(0), counts, "fires immediately with no remotes");
        observer.cancel();
        observer.cancel();
        setMetadata(ditto);
        System.out.println("local peer metadata in graph: " + ditto.getPresence().getGraph().getLocalPeer().getPeerMetadataObject());
        System.out.println("graph json (truncated): " + ditto.getPresence().getGraph().serializeToJson().substring(0, 80));
    }

    @Test
    void metadataOver4KbIsRejected() throws Exception {
        Ditto ditto = dittos.open();
        Exception rejected = null;
        try {
            // setPeerMetadata throws DittoException without declaring it, so catch Exception.
            ditto.getPresence().setPeerMetadata(Map.of("blob", "x".repeat(5000)));
        } catch (Exception e) {
            rejected = e;
            System.out.println("5000-char metadata: " + e.getClass().getName() + ": " + e.getMessage());
        }
        assertInstanceOf(DittoException.ValidationException.class, rejected);
        assertEquals("Metadata size limit exceeded.", rejected.getMessage());
    }

    @Test
    void flowPublisherVariant() throws Exception {
        Ditto ditto = dittos.open();
        CompletableFuture<Integer> first = new CompletableFuture<>();
        ditto.getPresence().observe().subscribe(new Flow.Subscriber<DittoPresenceGraph>() {
            Flow.Subscription sub;
            @Override public void onSubscribe(Flow.Subscription s) { sub = s; s.request(1); }
            @Override public void onNext(DittoPresenceGraph g) { first.complete(g.getRemotePeers().size()); sub.cancel(); }
            @Override public void onError(Throwable t) { first.completeExceptionally(t); }
            @Override public void onComplete() { }
        });
        assertEquals(0, first.get(10, TimeUnit.SECONDS));
    }

    @Test
    void connectionHandlerAllowsAndDeniesByMetadata() throws Exception {
        int port = TransportSamplesTest.freePort();
        Ditto hub = dittos.open();
        Ditto edge = dittos.open();
        Ditto stranger = dittos.open();
        for (Ditto d : List.of(hub, edge, stranger)) radiosOff(d);
        AtomicInteger calls = new AtomicInteger();
        List<String> threads = new CopyOnWriteArrayList<>();
        onlyEdgesMayConnect(hub);
        var sampleHandler = hub.getPresence().getConnectionRequestHandler();
        assertNotNull(sampleHandler);
        hub.getPresence().setConnectionRequestHandler(request -> {
            calls.incrementAndGet();
            threads.add(Thread.currentThread().getName() + " type=" + request.getConnectionType()
                + " meta=" + request.getPeerMetadataJson());
            return sampleHandler.handleConnectionRequest(request);
        });
        TransportSamplesTest.listenTcp(hub, "127.0.0.1", port);
        edge.getPresence().setPeerMetadata(Map.of("role", "edge"));
        stranger.getPresence().setPeerMetadata(Map.of("role", "other"));
        TransportSamplesTest.connectTcp(edge, "127.0.0.1:" + port);
        TransportSamplesTest.connectTcp(stranger, "127.0.0.1:" + port);
        hub.getSync().start();
        edge.getSync().start();
        stranger.getSync().start();
        String edgeKey = edge.getPresence().getGraph().getLocalPeer().getPeerKey();
        String strangerKey = stranger.getPresence().getGraph().getLocalPeer().getPeerKey();
        long deadline = System.currentTimeMillis() + 20_000;
        boolean edgeSeen = false;
        while (!edgeSeen && System.currentTimeMillis() < deadline) {
            edgeSeen = hub.getPresence().getGraph().getRemotePeers().stream()
                .anyMatch(p -> p.getPeerKey().equals(edgeKey) && !p.getConnections().isEmpty());
            Thread.sleep(100);
        }
        Thread.sleep(3_000);
        boolean strangerConnected = hub.getPresence().getGraph().getRemotePeers().stream()
            .anyMatch(p -> p.getPeerKey().equals(strangerKey) && !p.getConnections().isEmpty());
        System.out.println("handler calls=" + calls.get() + " " + threads);
        System.out.print("hub graph:\n" + describe(hub));
        assertTrue(edgeSeen, "edge allowed");
        assertFalse(strangerConnected, "stranger denied");
    }

    @Test
    void settingNullHandlerDoesNotClearIt() throws Exception {
        Ditto ditto = dittos.open();
        onlyEdgesMayConnect(ditto);
        ditto.getPresence().setConnectionRequestHandler(null);
        System.out.println("handler after setConnectionRequestHandler(null): "
            + (ditto.getPresence().getConnectionRequestHandler() == null ? "cleared" : "STILL SET"));
        assertNotNull(ditto.getPresence().getConnectionRequestHandler(),
            "setConnectionRequestHandler(null) is ignored; the previous handler stays");
    }
}
