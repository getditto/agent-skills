package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static probes.TestDitto.args;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoEncryptionKey;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;
import com.ditto.java.transports.DittoTransportConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.security.SecureRandom;

/** Executed evidence for the 5.4.0 additions: encryption at rest, deleteStore, multicast config. */
class SDK54Test {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    private static byte[] randomKey() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    @Test
    void encryptedStoreReopensOnlyWithItsKey() throws Exception {
        File dir = TestDitto.freshDir();
        byte[] keyBytes = randomKey();

        Ditto encrypted = dittos.open(dittos.config(dir).encryptionKey(DittoEncryptionKey.raw(keyBytes)).build());
        assertTrue(encrypted.isEncrypted());
        await(encrypted.getStore().execute("INSERT INTO cars DOCUMENTS (:car)", args("car", args("_id", "e1", "make", "Saab"))));
        System.out.println("probe: getConfig() of an encrypted store -> " + encrypted.getConfig());
        encrypted.close();

        Throwable noKey = assertThrows(Throwable.class, () -> DittoFactory.create(dittos.config(dir).build()));
        System.out.println("probe: reopen without key -> " + noKey.getClass().getName() + ": " + noKey.getMessage()
            + (noKey instanceof DittoException.EncryptionException e ? " reason=" + e.getReason() : ""));

        Throwable wrongKey = assertThrows(Throwable.class,
            () -> DittoFactory.create(dittos.config(dir).encryptionKey(DittoEncryptionKey.raw(randomKey())).build()));
        System.out.println("probe: reopen with wrong key -> " + wrongKey.getClass().getName() + ": " + wrongKey.getMessage()
            + (wrongKey instanceof DittoException.EncryptionException e ? " reason=" + e.getReason() : ""));

        Ditto reopened = dittos.open(dittos.config(dir).encryptionKey(DittoEncryptionKey.raw(keyBytes)).build());
        String make = await(reopened.getStore().execute("SELECT * FROM cars WHERE _id = 'e1'",
            r -> r.getItems().get(0).getValue().get("make").asString()));
        assertEquals("Saab", make);
        reopened.close();

        // An unencrypted store opened with a key.
        File plainDir = TestDitto.freshDir();
        dittos.open(dittos.config(plainDir).build()).close();
        Throwable unexpected = assertThrows(Throwable.class,
            () -> DittoFactory.create(dittos.config(plainDir).encryptionKey(DittoEncryptionKey.raw(keyBytes)).build()));
        System.out.println("probe: key for an unencrypted store -> " + unexpected.getClass().getName() + ": " + unexpected.getMessage());
    }

    @Test
    void keyMustBe32Bytes() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> DittoEncryptionKey.raw(new byte[16]));
        System.out.println("probe: 16-byte key -> " + e.getMessage());
    }

    @Test
    void destroyedKeyCannotOpen() {
        DittoEncryptionKey key = DittoEncryptionKey.raw(randomKey());
        DittoConfig config = dittos.config(TestDitto.freshDir()).encryptionKey(key).build();
        key.destroy();
        Throwable e = assertThrows(Throwable.class, () -> DittoFactory.create(config));
        System.out.println("probe: open with destroyed key -> " + e.getClass().getName() + ": " + e.getMessage());
    }

    @Test
    void deleteStoreRequiresClosedStore() throws Exception {
        File dir = TestDitto.freshDir();
        Ditto ditto = dittos.open(dittos.config(dir).build());
        await(ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:car)", args("car", args("_id", "d1"))));
        DittoException open = assertThrows(DittoException.class,
            () -> DittoFactory.deleteStore(TestDitto.DATABASE_ID, dir.getAbsolutePath()));
        System.out.println("probe: deleteStore while open -> " + open.getClass().getName() + ": " + open.getMessage());
        ditto.close();
        DittoFactory.deleteStore(TestDitto.DATABASE_ID, dir.getAbsolutePath());
        Ditto fresh = dittos.open(dittos.config(dir).build());
        long count = await(fresh.getStore().execute("SELECT COUNT(*) AS n FROM cars", r -> r.getItems().get(0).getValue().get("n").asLong()));
        assertEquals(0L, count);
        // Missing store is a no-op.
        DittoFactory.deleteStore(TestDitto.DATABASE_ID, TestDitto.freshDir().getAbsolutePath() + "/missing");
    }

    @Test
    void multicastConfigDefaults() throws Exception {
        DittoTransportConfig defaults = new DittoTransportConfig.Builder().build();
        var multicast = defaults.getPeerToPeer().getMulticast();
        System.out.println("probe: multicast defaults -> enabled=" + multicast.isEnabled() + " group=" + multicast.getGroupAddress()
            + " port=" + multicast.getPort() + " iface=" + multicast.getInterfaceName());
        assertFalse(multicast.isEnabled());
        Ditto ditto = dittos.open();
        System.out.println("probe: multicast in an opened instance -> enabled=" + ditto.getTransportConfig().getPeerToPeer().getMulticast().isEnabled());
        assertInstanceOf(DittoTransportConfig.class, ditto.getTransportConfig());
    }
}
