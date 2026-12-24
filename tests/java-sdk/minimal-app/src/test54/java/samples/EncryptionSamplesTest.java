package samples;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAttachment;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoEncryptionKey;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** Executed samples for skills/java-sdk/references/encryption.md (5.4.0+). */
class EncryptionSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
        com.ditto.java.DittoLogger.setEnabled(true); // opening an encrypted store turned it off
    }

    @Test
    void encryptedStoreDisablesLogging() throws Exception {
        java.util.concurrent.atomic.AtomicInteger lines = new java.util.concurrent.atomic.AtomicInteger();
        com.ditto.java.DittoLogger.setEnabled(true);
        com.ditto.java.DittoLogger.setMinimumLogLevel(com.ditto.java.DittoLogLevel.INFO);
        com.ditto.java.DittoLogger.setCustomLogCallback((level, message) -> lines.incrementAndGet());
        try {
            DittoConfig.Builder config = base(TestDitto.freshDir());
            String keyBase64 = newStoreKeyBase64();
            // snippet:start java-encryption-logging
            Ditto ditto = openEncrypted(config, keyBase64);
            // Opening an encrypted store switches Ditto logging off process-wide (console,
            // log files and custom callbacks), so logs cannot leak store contents.
            // Opt back in only if your log sink is as protected as the store:
            com.ditto.java.DittoLogger.setEnabled(true);
            // snippet:end java-encryption-logging
            try {
                com.ditto.java.DittoLogger.setEnabled(false);
                ditto.setOfflineOnlyLicenseToken(TestDitto.license());
                int before = lines.get();
                ditto.getSync().start();
                TestDitto.await(ditto.getStore().execute("SELECT * FROM cars"));
                Thread.sleep(300);
                int whileOff = lines.get() - before;
                com.ditto.java.DittoLogger.setEnabled(true);
                ditto.getSync().stop();
                ditto.getSync().start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (lines.get() - before - whileOff == 0 && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
                int afterOptIn = lines.get() - before - whileOff;
                System.out.println("encrypted open: callback lines while disabled=" + whileOff + ", after setEnabled(true)=" + afterOptIn);
                assertEquals(0, whileOff, "an encrypted open turns logging off: the callback gets nothing");
                assertTrue(afterOptIn > 0, "setEnabled(true) turns it back on");
            } finally {
                ditto.close();
            }
        } finally {
            com.ditto.java.DittoLogger.unsetCustomLogCallback();
            com.ditto.java.DittoLogger.setMinimumLogLevel(com.ditto.java.DittoLogLevel.WARNING);
        }
    }

    @Test
    void isEnabledAfterEncryptedOpen() throws Exception {
        com.ditto.java.DittoLogger.setEnabled(true);
        Ditto ditto = openEncrypted(base(TestDitto.freshDir()), newStoreKeyBase64());
        System.out.println("DittoLogger.isEnabled() after encrypted open = " + com.ditto.java.DittoLogger.isEnabled());
        assertFalse(com.ditto.java.DittoLogger.isEnabled());
        ditto.close();
    }

    // snippet:start java-encryption-generate-key
    /** Run once per store; keep the result in your secret manager, never beside the store. */
    static String newStoreKeyBase64() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        try {
            return Base64.getEncoder().encodeToString(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
    // snippet:end java-encryption-generate-key

    // snippet:start java-encryption-open
    /** Opens (or creates) an encrypted store. The same key must be supplied on every start. */
    static Ditto openEncrypted(DittoConfig.Builder config, String keyBase64) throws DittoException {
        byte[] bytes = Base64.getDecoder().decode(keyBase64);
        DittoEncryptionKey key;
        try {
            key = DittoEncryptionKey.raw(bytes);        // exactly 32 bytes, else IllegalArgumentException
        } finally {
            Arrays.fill(bytes, (byte) 0);               // raw() copied them
        }
        // Keep `key` alive until create() returns; destroy() afterwards is optional.
        return DittoFactory.create(config.encryptionKey(key).build());
    }
    // snippet:end java-encryption-open

    private DittoConfig.Builder base(File dir) {
        return dittos.config(dir);
    }

    @Test
    void openReopenAndErrors() throws Exception {
        File dir = TestDitto.freshDir();
        String key = newStoreKeyBase64();
        Ditto ditto = openEncrypted(base(dir), key);
        try {
            ditto.setOfflineOnlyLicenseToken(TestDitto.license());
            assertTrue(ditto.isEncrypted());
            System.out.println("getConfig() = " + ditto.getConfig());
            TestDitto.await(ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:c)",
                TestDitto.args("c", TestDitto.args("_id", "k1"))));
        } finally {
            ditto.close();
        }

        Ditto again = openEncrypted(base(dir), key);
        try {
            long n = TestDitto.await(again.getStore().execute("SELECT COUNT(*) AS n FROM cars",
                r -> r.getItems().get(0).getValue().get("n").asLong()));
            assertEquals(1L, n);
        } finally {
            again.close();
        }

        String outcome = describeOpen(base(dir), null);
        System.out.println("no key -> " + outcome);
        assertTrue(outcome.startsWith("KeyRequired"));
        outcome = describeOpen(base(dir), newStoreKeyBase64());
        System.out.println("wrong key -> " + outcome);
        assertTrue(outcome.startsWith("KeyInvalid"));

        File plain = TestDitto.freshDir();
        DittoFactory.create(base(plain).build()).close();
        outcome = describeOpen(base(plain), key);
        System.out.println("key for unencrypted store -> " + outcome);
        assertTrue(outcome.startsWith("KeyUnexpected"));
    }

    @Test
    void attachmentFileAccessRejectedOnEncryptedStore() throws Exception {
        File dir = TestDitto.freshDir();
        Ditto ditto = openEncrypted(base(dir), newStoreKeyBase64());
        try {
            byte[] payload = "secret-bytes".getBytes(StandardCharsets.UTF_8);
            try (DittoAttachment attachment = TestDitto.await(
                    ditto.getStore().newAttachment(new ByteArrayInputStream(payload)))) {
                assertArrayEquals(payload, attachment.getData());
                DittoException.StoreException streamErr = assertThrows(
                    DittoException.StoreException.class, attachment::getInputStream);
                assertTrue(streamErr.getMessage().contains("encrypted stores")
                    || (streamErr.getCause() != null && streamErr.getCause().getMessage().contains("encrypted stores")),
                    "unexpected getInputStream error: " + streamErr);
                DittoException.StoreException copyErr = assertThrows(
                    DittoException.StoreException.class,
                    () -> attachment.copyToPath(new File(dir, "out.bin").getAbsolutePath()));
                assertTrue(copyErr.getMessage().contains("encrypted stores")
                    || (copyErr.getCause() != null && copyErr.getCause().getMessage().contains("encrypted stores")),
                    "unexpected copyToPath error: " + copyErr);
                System.out.println("probe: encrypted attachment getInputStream -> " + streamErr.getClass().getName()
                    + ": " + streamErr.getMessage());
            }
        } finally {
            ditto.close();
        }
    }

    private static String describeOpen(DittoConfig.Builder config, String keyBase64) {
        String outcome;
        // snippet:start java-encryption-errors
        try {
            Ditto ditto = keyBase64 == null
                ? DittoFactory.create(config.build())
                : openEncrypted(config, keyBase64);
            ditto.close();
            outcome = "opened";
        } catch (DittoException.EncryptionException e) {
            // Java 17: reasons are records of a sealed interface; use instanceof.
            var reason = e.getReason();
            if (reason instanceof DittoException.EncryptionExceptionReason.KeyRequired) {
                outcome = "KeyRequired: store is encrypted, load the key and retry";
            } else if (reason instanceof DittoException.EncryptionExceptionReason.KeyInvalid) {
                outcome = "KeyInvalid: wrong key (or badly corrupted store); never retry blindly";
            } else if (reason instanceof DittoException.EncryptionExceptionReason.KeyUnexpected) {
                outcome = "KeyUnexpected: store is unencrypted; migrate deliberately";
            } else {
                outcome = "unrecoverable: " + e.getMessage(); // UnsupportedScheme, MetadataCorrupt
            }
        } catch (DittoException e) {
            outcome = "other: " + e;
        }
        // snippet:end java-encryption-errors
        return outcome;
    }

    @Test
    void switchToEncrypted() throws Exception {
        File dir = TestDitto.freshDir();
        DittoConfig.Builder config = base(dir);
        Ditto ditto = DittoFactory.create(config.build());
        assertFalse(ditto.isEncrypted());
        String keyBase64 = newStoreKeyBase64();
        // snippet:start java-encryption-reset
        // No in-place conversion: close, delete, reopen. Unsynced local changes are lost
        // and the peer gets a new identity; data comes back by syncing.
        DittoConfig current = ditto.getConfig();
        ditto.close();                                   // every instance on this directory
        DittoFactory.deleteStore(current.getDatabaseId(),
            current.getPersistenceDirectoryPath());
        Ditto encrypted = openEncrypted(config, keyBase64);
        // snippet:end java-encryption-reset
        try {
            assertTrue(encrypted.isEncrypted());
        } finally {
            encrypted.close();
        }
    }

    @Test
    void keyRules() {
        IllegalArgumentException wrongSize = assertThrows(IllegalArgumentException.class,
            () -> DittoEncryptionKey.raw(new byte[16]));
        System.out.println("16 bytes -> " + wrongSize.getMessage());
        byte[] bytes = new byte[32];
        DittoEncryptionKey key = DittoEncryptionKey.raw(bytes);
        System.out.println("toString -> " + key);
        DittoConfig config = base(TestDitto.freshDir()).encryptionKey(key).build();
        key.destroy();
        key.destroy();
        Throwable t = assertThrows(Throwable.class, () -> DittoFactory.create(config));
        System.out.println("destroyed key -> " + t);
        assertInstanceOf(IllegalStateException.class, t);
    }
}
