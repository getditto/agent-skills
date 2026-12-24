package probes;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;
import com.ditto.java.DittoLogLevel;
import com.ditto.java.DittoLogger;
import com.ditto.java.serialization.DittoCborSerializable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/**
 * Opens real Ditto instances for the behavior probes. Each instance gets a fresh
 * directory under build/ (not @TempDir: JUnit may delete a temp dir while a native
 * handle still has it open).
 */
public final class TestDitto implements AutoCloseable {
    public static final String DATABASE_ID =
        envOrDefault("DITTO_DATABASE_ID", "00000000-1111-2222-3333-444444444444");

    public static String envOrDefault(String key, String fallback) {
        String value = System.getenv(key);
        return (value == null || value.isBlank()) ? fallback : value;
    }

    static {
        DittoLogger.setMinimumLogLevel(DittoLogLevel.WARNING);
    }

    private final List<Ditto> opened = new ArrayList<>();

    public static String license() {
        String license = System.getenv("DITTO_OFFLINE_LICENSE");
        if (license == null || license.isBlank()) throw new IllegalStateException("DITTO_OFFLINE_LICENSE not set");
        return license;
    }

    public static File freshDir() {
        File dir = new File("build/ditto-test-data/" + UUID.randomUUID());
        if (!dir.mkdirs()) throw new IllegalStateException("cannot create " + dir);
        return dir.getAbsoluteFile();
    }

    public DittoConfig.Builder config(File dir) {
        return new DittoConfig.Builder(DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(dir);
    }

    /** Opened and licensed; sync not started. */
    public Ditto open(DittoConfig config) throws DittoException {
        Ditto ditto = DittoFactory.create(config);
        opened.add(ditto);
        ditto.setOfflineOnlyLicenseToken(license());
        return ditto;
    }

    public Ditto open() throws DittoException {
        return open(config(freshDir()).build());
    }

    /** Not licensed, not started. */
    public Ditto openUnlicensed() {
        Ditto ditto = DittoFactory.create(config(freshDir()).build());
        opened.add(ditto);
        return ditto;
    }

    public static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(20, TimeUnit.SECONDS);
    }

    public static DittoCborSerializable.Dictionary args(Object... keyValues) {
        DittoCborSerializable.Dictionary.Builder builder = DittoCborSerializable.buildDictionary();
        for (int i = 0; i < keyValues.length; i += 2) {
            String key = (String) keyValues[i];
            Object value = keyValues[i + 1];
            if (value instanceof String s) builder.put(key, s);
            else if (value instanceof Integer n) builder.put(key, n);
            else if (value instanceof Long n) builder.put(key, n);
            else if (value instanceof Double d) builder.put(key, d);
            else if (value instanceof Boolean b) builder.put(key, b);
            else if (value instanceof DittoCborSerializable c) builder.put(key, c);
            else throw new IllegalArgumentException(key + ": " + value);
        }
        return builder.build();
    }

    @Override
    public void close() {
        for (int i = opened.size() - 1; i >= 0; i--) {
            opened.get(i).close();
        }
        opened.clear();
        resetLogger();
    }

    /**
     * DittoLogger is process-wide: an encrypted open turns it off, and tests install
     * callbacks and log files. Restore the defaults so no test depends on class order.
     */
    public static void resetLogger() {
        DittoLogger.unsetCustomLogCallback();
        DittoLogger.setLogFile(null);
        DittoLogger.setEnabled(true);
        DittoLogger.setMinimumLogLevel(DittoLogLevel.WARNING);
    }
}
