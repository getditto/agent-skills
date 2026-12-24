package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;
import com.ditto.java.DittoStoreObserver;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.serialization.DittoCborSerializable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

// snippet:start java-testing-fixture
/** One isolated, licensed Ditto per test; nothing leaks into the next test. */
class TestingSamplesTest {
    private final List<Ditto> opened = new ArrayList<>();

    Ditto openPeer() throws Exception {
        String license = System.getenv("DITTO_OFFLINE_LICENSE");
        if (license == null || license.isBlank()) throw new IllegalStateException("set DITTO_OFFLINE_LICENSE");
        // A unique directory under build/, not @TempDir: JUnit may delete a @TempDir
        // before the native store has let go of it.
        File dir = new File("build/ditto-test-data/" + UUID.randomUUID()).getAbsoluteFile();
        String envId = System.getenv("DITTO_DATABASE_ID");
        String databaseId = (envId == null || envId.isBlank())
            ? "00000000-1111-2222-3333-444444444444" : envId;
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(databaseId)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(dir)
            .build());
        opened.add(ditto);
        ditto.setOfflineOnlyLicenseToken(license);
        return ditto;
    }

    @AfterEach
    void closeAll() {
        // Ditto is not AutoCloseable: close explicitly, newest first.
        for (int i = opened.size() - 1; i >= 0; i--) opened.get(i).close();
        opened.clear();
    }
    // snippet:end java-testing-fixture

    private Ditto ditto;

    @BeforeEach
    void open() throws Exception {
        ditto = openPeer();
    }

    @Test
    void waitForObserverNotSleep() throws Exception {
        // snippet:start java-testing-await-observer
        CompletableFuture<Long> sawCar = new CompletableFuture<>();
        DittoStoreObserver observer = ditto.getStore().registerObserver(
            "SELECT * FROM cars WHERE _id = 'c1'",
            result -> {
                try {
                    if (!result.getItems().isEmpty()) {
                        sawCar.complete(result.getItems().get(0).getValue().get("year").asLong());
                    }
                } catch (DittoException e) {
                    sawCar.completeExceptionally(e);     // fail the test, not the observer
                }
            });
        try {
            ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:car)",
                DittoCborSerializable.buildDictionary()
                    .put("car", DittoCborSerializable.buildDictionary()
                        .put("_id", "c1").put("year", 2024).build())
                    .build())
                .toCompletableFuture().get(10, TimeUnit.SECONDS); // a failed write fails here, not as a timeout
            // Bounded wait on the event itself; a sleep is either flaky or slow.
            assertEquals(2024L, sawCar.get(10, TimeUnit.SECONDS));
        } finally {
            observer.close();
        }
        // snippet:end java-testing-await-observer
    }

    @Test
    void twoPeersOverLoopback() throws Exception {
        // snippet:start java-testing-two-peers
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();                 // a free port for this run
        }
        Ditto server = ditto;
        Ditto client = openPeer();
        // Only the TCP link under test: no LAN/Bluetooth discovery of other machines.
        server.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.listen().tcp().isEnabled(true).interfaceIp("127.0.0.1").port(port);
        });
        client.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.connect().addTcpServers("127.0.0.1:" + port);
        });
        server.getSync().start();
        client.getSync().start();

        DittoSyncSubscription subscription = client.getSync().registerSubscription("SELECT * FROM cars");
        CompletableFuture<String> arrived = new CompletableFuture<>();
        DittoStoreObserver observer = client.getStore().registerObserver(
            "SELECT * FROM cars WHERE _id = 'synced'", result -> {
                try {
                    if (!result.getItems().isEmpty()) {
                        arrived.complete(result.getItems().get(0).getValue().get("make").asString());
                    }
                } catch (DittoException e) {
                    arrived.completeExceptionally(e);
                }
            });
        server.getStore().execute("INSERT INTO cars DOCUMENTS ({'_id': 'synced', 'make': 'Volvo'})")
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        assertEquals("Volvo", arrived.get(30, TimeUnit.SECONDS));
        observer.close();
        subscription.close();
        // snippet:end java-testing-two-peers
    }

    @Test
    void storeWorksWithoutLicense() throws Exception {
        Ditto unlicensed = DittoFactory.create(new DittoConfig.Builder("java-tests")
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(new File("build/ditto-test-data/" + UUID.randomUUID()).getAbsoluteFile())
            .build());
        opened.add(unlicensed);
        unlicensed.getStore().execute("INSERT INTO cars DOCUMENTS ({'_id': 'u1'})")
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        long n = unlicensed.getStore().execute("SELECT COUNT(*) AS n FROM cars",
            r -> r.getItems().get(0).getValue().get("n").asLong()).toCompletableFuture().get(10, TimeUnit.SECONDS);
        System.out.println("unlicensed store count=" + n);
        assertEquals(1L, n);
    }

    @Test
    void offlineFromServer() throws Exception {
        Ditto cloud = DittoFactory.create(new DittoConfig.Builder("00000000-1111-2222-3333-444444444444")
            .connect(new DittoConfig.Connect.Server("https://example.invalid"))
            .persistenceDirectory(new File("build/ditto-test-data/" + UUID.randomUUID()).getAbsoluteFile())
            .build());
        opened.add(cloud);
        System.out.println("server-config websocket urls before=" + cloud.getTransportConfig().getConnect().getWebsocketUrls());
        // snippet:start java-testing-offline
        // Simulate "server unreachable" while keeping peer-to-peer transports on.
        cloud.updateTransportConfig(config -> config.connect().setWebsocketUrls(List.of()));
        // snippet:end java-testing-offline
        System.out.println("after=" + cloud.getTransportConfig().getConnect().getWebsocketUrls());
        assertEquals(0, cloud.getTransportConfig().getConnect().getWebsocketUrls().size());
    }
// snippet:start java-testing-fixture
}
// snippet:end java-testing-fixture
