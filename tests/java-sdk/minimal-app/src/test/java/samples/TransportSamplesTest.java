package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConditionSource;
import com.ditto.java.DittoTransportCondition;
import com.ditto.java.DittoUInt;
import com.ditto.java.transports.DittoTransportConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.net.ServerSocket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Executed evidence for skills/java-sdk/references/transports.md (CAP-06). */
class TransportSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void defaultTransportConfig() throws Exception {
        Ditto ditto = dittos.open();
        DittoTransportConfig config = ditto.getTransportConfig();
        System.out.println("default transports: lan=" + config.getPeerToPeer().getLan().isEnabled()
            + " mdns=" + config.getPeerToPeer().getLan().isMdnsEnabled()
            + " lanMulticast=" + config.getPeerToPeer().getLan().isMulticastEnabled()
            + " ble=" + config.getPeerToPeer().getBluetoothLe().isEnabled()
            + " wifiAware=" + config.getPeerToPeer().getWifiAware().isEnabled()
            + " tcpListen=" + config.getListen().getTcp().isEnabled()
            + " httpListen=" + config.getListen().getHttp().isEnabled()
            + " tcpServers=" + config.getConnect().getTcpServers()
            + " websocketUrls=" + config.getConnect().getWebsocketUrls()
            + " retryMs=" + config.getConnect().getRetryIntervalMs()
            + " syncGroup=" + config.getGlobal().getSyncGroup().toLong());
        DittoTransportConfig empty = new DittoTransportConfig.Builder().build();
        assertFalse(empty.getPeerToPeer().getLan().isEnabled());
        assertFalse(empty.getPeerToPeer().getBluetoothLe().isEnabled());
    }

    static void lanOnly(Ditto ditto) {
        // snippet:start java-transports-update
        // The builder is a copy of the current config: change only what you mean to change.
        ditto.updateTransportConfig(config -> {
            config.peerToPeer().bluetoothLe().isEnabled(false); // e.g. a server with no radio
            config.peerToPeer().lan().isEnabled(true);
            config.global().syncGroup(DittoUInt.fromLong(7));    // optional mesh partition (not security)
        });
        // snippet:end java-transports-update
    }

    @Test
    void updateKeepsOtherSettings() throws Exception {
        Ditto ditto = dittos.open();
        ditto.updateTransportConfig(c -> c.connect().addTcpServers("127.0.0.1:1"));
        lanOnly(ditto);
        DittoTransportConfig after = ditto.getTransportConfig();
        assertFalse(after.getPeerToPeer().getBluetoothLe().isEnabled());
        assertTrue(after.getPeerToPeer().getLan().isEnabled());
        assertEquals(7L, after.getGlobal().getSyncGroup().toLong());
        assertTrue(after.getConnect().getTcpServers().contains("127.0.0.1:1"), "update kept earlier settings");
    }

    static void replaceAll(Ditto ditto) {
        // snippet:start java-transports-replace
        // A new Builder starts with EVERY transport disabled — list all you want.
        DittoTransportConfig onlyLan = new DittoTransportConfig.Builder()
            .peerToPeer(p2p -> p2p.lan().isEnabled(true))
            .build();
        ditto.setTransportConfig(onlyLan);
        // snippet:end java-transports-replace
    }

    @Test
    void replaceDropsEverythingElse() throws Exception {
        Ditto ditto = dittos.open();
        ditto.updateTransportConfig(c -> c.connect().addTcpServers("127.0.0.1:1"));
        replaceAll(ditto);
        DittoTransportConfig after = ditto.getTransportConfig();
        assertTrue(after.getPeerToPeer().getLan().isEnabled());
        assertFalse(after.getPeerToPeer().getBluetoothLe().isEnabled());
        assertTrue(after.getConnect().getTcpServers().isEmpty(), "setTransportConfig replaced the tcp servers");
    }

    @Test
    void replaceOnServerInstanceDropsDerivedWebsocketUrl() throws Exception {
        Ditto ditto = com.ditto.java.DittoFactory.create(new com.ditto.java.DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect("https://example.invalid").persistenceDirectory(TestDitto.freshDir()).build());
        try {
            System.out.println("server instance websocketUrls at open: " + ditto.getTransportConfig().getConnect().getWebsocketUrls());
            assertEquals(java.util.Set.of("wss://example.invalid/"), ditto.getTransportConfig().getConnect().getWebsocketUrls());
            lanOnly(ditto);
            assertEquals(1, ditto.getTransportConfig().getConnect().getWebsocketUrls().size(), "update keeps it");
            replaceAll(ditto);
            System.out.println("after setTransportConfig(new Builder()...): " + ditto.getTransportConfig().getConnect().getWebsocketUrls());
            assertTrue(ditto.getTransportConfig().getConnect().getWebsocketUrls().isEmpty(), "replace dropped the server URL");
        } finally {
            ditto.close();
        }
    }

    static void listenTcp(Ditto hub, String interfaceIp, int port) {
        // snippet:start java-transports-listen-tcp
        // Accept incoming small-peer connections on a fixed port (server-side hub).
        hub.updateTransportConfig(config -> config.listen().tcp()
            .isEnabled(true)
            .interfaceIp(interfaceIp)   // "0.0.0.0" for all interfaces
            .port(port));
        // snippet:end java-transports-listen-tcp
    }

    static void connectTcp(Ditto edge, String hubHostAndPort) {
        // snippet:start java-transports-connect-tcp
        // Dial a known peer directly ("host:port"), in addition to discovery.
        edge.updateTransportConfig(config -> config.connect()
            .addTcpServers(hubHostAndPort)
            .retryIntervalMs(5_000));
        // snippet:end java-transports-connect-tcp
    }

    static void listenWebsocket(Ditto hub, int port) {
        // snippet:start java-transports-listen-websocket
        hub.updateTransportConfig(config -> config.listen().http()
            .isEnabled(true)
            .interfaceIp("0.0.0.0")
            .port(port)
            .isWebsocketSync(true));     // peers connect with ws://host:port
        // snippet:end java-transports-listen-websocket
    }

    static void connectWebsocket(Ditto edge, String url) {
        // snippet:start java-transports-connect-websocket
        edge.updateTransportConfig(config -> config.connect().addWebsocketUrls(url));
        // snippet:end java-transports-connect-websocket
    }

    private static void radiosOff(Ditto ditto) {
        ditto.updateTransportConfig(c -> {
            c.peerToPeer().lan().isEnabled(false);
            c.peerToPeer().bluetoothLe().isEnabled(false);
        });
    }

    private static void awaitDoc(Ditto ditto, String id) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            boolean found = TestDitto.await(ditto.getStore().execute(
                "SELECT * FROM cars WHERE _id = :id", TestDitto.args("id", id), r -> !r.getItems().isEmpty()));
            if (found) return;
            Thread.sleep(100);
        }
        throw new AssertionError("document " + id + " did not sync");
    }

    @Test
    void tcpListenAndConnectSyncADocument() throws Exception {
        int port = freePort();
        Ditto hub = dittos.open();
        Ditto edge = dittos.open();
        radiosOff(hub);
        radiosOff(edge);
        listenTcp(hub, "127.0.0.1", port);
        connectTcp(edge, "127.0.0.1:" + port);
        hub.getSync().start();
        edge.getSync().start();
        hub.getSync().registerSubscription("SELECT * FROM cars");
        TestDitto.await(edge.getStore().execute("INSERT INTO cars DOCUMENTS (:car)",
            TestDitto.args("car", TestDitto.args("_id", "tcp-1", "make", "Ford"))));
        awaitDoc(hub, "tcp-1");
        var connection = hub.getPresence().getGraph().getRemotePeers().get(0).getConnections().get(0);
        System.out.println("tcp connection type seen by hub: " + connection.getConnectionType());
    }

    @Test
    void websocketListenAndConnectSyncADocument() throws Exception {
        int port = freePort();
        Ditto hub = dittos.open();
        Ditto edge = dittos.open();
        radiosOff(hub);
        radiosOff(edge);
        listenWebsocket(hub, port);
        connectWebsocket(edge, "ws://127.0.0.1:" + port);
        hub.getSync().start();
        edge.getSync().start();
        hub.getSync().registerSubscription("SELECT * FROM cars");
        TestDitto.await(edge.getStore().execute("INSERT INTO cars DOCUMENTS (:car)",
            TestDitto.args("car", TestDitto.args("_id", "ws-1", "make", "Kia"))));
        awaitDoc(hub, "ws-1");
        var connection = hub.getPresence().getGraph().getRemotePeers().get(0).getConnections().get(0);
        System.out.println("websocket connection type seen by hub: " + connection.getConnectionType());
    }

    static void watchConditions(Ditto ditto, Map<DittoConditionSource, DittoTransportCondition> latest) {
        // snippet:start java-transports-conditions
        // Called on a Ditto thread when a transport's condition changes; keep it fast.
        ditto.setCallback((condition, source) -> {
            latest.put(source, condition);                  // e.g. TCP -> TCP_LISTEN_FAILURE
            if (condition != DittoTransportCondition.OK) {
                System.err.println("Ditto transport " + source + ": " + condition);
            }
        });
        // snippet:end java-transports-conditions
    }

    @Test
    void conditionCallbackRegisters() throws Exception {
        Map<DittoConditionSource, DittoTransportCondition> latest = new ConcurrentHashMap<>();
        Ditto ditto = dittos.open();
        watchConditions(ditto, latest);
        assertTrue(ditto.getCallback() != null);
        ditto.getSync().start();
        Thread.sleep(2_000);
        System.out.println("transport conditions after 2s of default-config sync: " + latest);
    }
}
