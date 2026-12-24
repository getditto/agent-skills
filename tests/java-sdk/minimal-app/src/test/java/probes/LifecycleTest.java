package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;
import com.ditto.java.DittoLogLevel;
import com.ditto.java.DittoLogger;
import com.ditto.java.DittoPresenceGraph;
import com.ditto.java.DittoSyncSubscription;
import com.ditto.java.transports.DittoTransportConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Executed evidence for connect.md, sync.md, transports.md, presence.md, observability.md and errors.md. */
class LifecycleTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    @Test
    void startWithoutLicenseFails() {
        Ditto ditto = dittos.openUnlicensed();
        assertFalse(ditto.isActivated());
        DittoException e = assertThrows(DittoException.class, () -> ditto.getSync().start());
        System.out.println("probe: sync.start() unlicensed -> " + e.getClass().getName() + ": " + e.getMessage());
        assertFalse(ditto.getSync().isActive());
    }

    @Test
    void invalidLicenseFails() {
        Ditto ditto = dittos.openUnlicensed();
        DittoException e = assertThrows(DittoException.class, () -> ditto.setOfflineOnlyLicenseToken("not-a-license"));
        System.out.println("probe: bad license -> " + e.getClass().getName() + ": " + e.getMessage());
    }

    @Test
    void startStopAndSubscriptions() throws Exception {
        Ditto ditto = dittos.open();
        assertTrue(ditto.isActivated());
        ditto.getSync().start();
        assertTrue(ditto.getSync().isActive());
        ditto.getSync().start(); // idempotent

        DittoSyncSubscription subscription = ditto.getSync().registerSubscription(
            "SELECT * FROM cars WHERE make = :make", TestDitto.args("make", "Toyota"));
        assertEquals(1, ditto.getSync().getSubscriptions().size());
        assertEquals("SELECT * FROM cars WHERE make = :make", subscription.getQuery());
        System.out.println("probe: subscription args json -> " + subscription.getQueryArgumentsJsonString());

        DittoException limit = assertThrows(DittoException.class,
            () -> ditto.getSync().registerSubscription("SELECT * FROM cars ORDER BY make LIMIT 5"));
        System.out.println("probe: subscription with ORDER BY/LIMIT -> " + limit.getClass().getName() + ": " + limit.getMessage());

        DittoException mutating = assertThrows(DittoException.class,
            () -> ditto.getSync().registerSubscription("DELETE FROM cars"));
        System.out.println("probe: subscription with DELETE -> " + mutating.getClass().getName() + ": " + mutating.getMessage());

        subscription.close();
        assertTrue(subscription.isClosed());
        assertEquals(0, ditto.getSync().getSubscriptions().size());
        subscription.close(); // idempotent

        ditto.getSync().stop();
        assertFalse(ditto.getSync().isActive());
    }

    @Test
    void sameDirectoryTwiceFails() throws Exception {
        File dir = TestDitto.freshDir();
        DittoConfig config = dittos.config(dir).build();
        dittos.open(config);
        Throwable e = assertThrows(Throwable.class, () -> DittoFactory.create(config));
        System.out.println("probe: second create on an open directory -> " + e.getClass().getName() + ": " + e.getMessage());
    }

    @Test
    void persistenceDirectoryAndConfig() throws Exception {
        File dir = TestDitto.freshDir();
        Ditto ditto = dittos.open(dittos.config(dir).build());
        assertEquals(dir.getAbsolutePath(), new File(ditto.getAbsolutePersistenceDirectory()).getAbsolutePath());
        assertEquals(TestDitto.DATABASE_ID, ditto.getConfig().getDatabaseId());
        assertNull(ditto.getAuth(), "SmallPeersOnly has no authenticator");

        Ditto relative = DittoFactory.create(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .persistenceDirectory("build/ditto-test-data/relative-" + System.nanoTime()).build());
        String resolved = relative.getAbsolutePersistenceDirectory();
        try {
            System.out.println("probe: relative persistenceDirectory resolves to -> " + resolved);
            assertNotNull(resolved);
        } finally {
            relative.close();
            deleteRecursively(new File(resolved));
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        file.delete();
    }

    @Test
    void serverConnectHasAnAuthenticator() {
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect("https://REPLACE_ME.invalid")
            .persistenceDirectory(TestDitto.freshDir())
            .build());
        try {
            assertNotNull(ditto.getAuth());
            assertFalse(ditto.getAuth().getStatus().isAuthenticated());
            Exception offline = assertThrows(RuntimeException.class, () -> ditto.setOfflineOnlyLicenseToken(TestDitto.license()));
            System.out.println("probe: offline license on a Server config -> " + offline.getClass().getName() + ": " + offline.getMessage());
        } finally {
            ditto.close();
        }
    }

    @Test
    void transportConfigUpdateAndPresence() throws Exception {
        Ditto ditto = dittos.open();
        ditto.updateTransportConfig(config -> {
            config.peerToPeer().lan().isEnabled(false);
            config.peerToPeer().bluetoothLe().isEnabled(false);
            config.listen().tcp().isEnabled(true).interfaceIp("127.0.0.1").port(0);
        });
        DittoTransportConfig current = ditto.getTransportConfig();
        assertFalse(current.getPeerToPeer().getLan().isEnabled());
        assertTrue(current.getListen().getTcp().isEnabled());

        DittoTransportConfig fresh = new DittoTransportConfig.Builder().build();
        System.out.println("probe: new DittoTransportConfig.Builder().build() -> lan=" + fresh.getPeerToPeer().getLan().isEnabled()
            + " ble=" + fresh.getPeerToPeer().getBluetoothLe().isEnabled() + " tcpListen=" + fresh.getListen().getTcp().isEnabled());

        ditto.getSync().start();
        DittoPresenceGraph graph = ditto.getPresence().getGraph();
        System.out.println("probe: local peer key prefix -> " + graph.getLocalPeer().getPeerKey().substring(0, 8)
            + " deviceName=" + graph.getLocalPeer().getDeviceName() + " remote=" + graph.getRemotePeers().size());
        BlockingQueue<String> threads = new LinkedBlockingQueue<>();
        var cancellable = ditto.getPresence().observe(g -> threads.add(Thread.currentThread().getName()));
        System.out.println("probe: presence observe first callback thread -> " + threads.poll(10, TimeUnit.SECONDS));
        cancellable.cancel();
    }

    @Test
    void loggerAndDiskUsage() throws Exception {
        TestDitto.resetLogger(); // never inherit "disabled" from an earlier encrypted open
        List<String> lines = new CopyOnWriteArrayList<>();
        DittoLogger.setCustomLogCallback((level, message) -> lines.add(level + " " + message));
        DittoLogLevel before = DittoLogger.getMinimumLogLevel();
        try {
            DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
            Ditto ditto = dittos.open();
            ditto.getSync().start();
            await(ditto.getStore().execute("SELECT * FROM cars"));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (lines.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20);
            System.out.println("probe: custom log callback lines -> " + lines.size()
                + (lines.isEmpty() ? "" : " e.g. " + lines.get(0)));
            assertFalse(lines.isEmpty());

            File export = new File(TestDitto.freshDir(), "export.jsonl.gz");
            var bytes = DittoLogger.exportToFileBlocking(export.getAbsolutePath());
            System.out.println("probe: exportToFileBlocking bytes -> " + bytes + " exists=" + export.exists());

            var usage = ditto.getDiskUsage().getCurrent();
            System.out.println("probe: disk usage -> " + usage.getSizeInBytes() + " bytes at " + usage.getPath());
            assertTrue(usage.getSizeInBytes() > 0);
        } finally {
            DittoLogger.unsetCustomLogCallback();
            DittoLogger.setMinimumLogLevel(before);
        }
    }
}
