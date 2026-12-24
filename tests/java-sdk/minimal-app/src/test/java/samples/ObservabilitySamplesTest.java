package samples;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoDiskUsageItem;
import com.ditto.java.DittoException;
import com.ditto.java.DittoLogLevel;
import com.ditto.java.DittoLogger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.io.File;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Executed samples for skills/java-sdk/references/observability.md (5.0.4+). */
class ObservabilitySamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
        DittoLogger.unsetCustomLogCallback();
        DittoLogger.setLogFile(null);
        DittoLogger.setMinimumLogLevel(DittoLogLevel.WARNING);
    }

    @Test
    void routeLogs() throws Exception {
        DittoLogger.setEnabled(true); // global state: another test may have turned it off
        CopyOnWriteArrayList<String> seen = new CopyOnWriteArrayList<>();
        // snippet:start java-observability-route-logs
        // Process-wide. Set before DittoFactory.create to capture startup; on 5.0.x a
        // callback set before the first create is dropped, so set it again after.
        Logger log = Logger.getLogger("ditto"); // or an SLF4J Logger in a Spring app
        DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
        DittoLogger.setCustomLogCallback((level, message) -> {
            switch (level) {
                case ERROR -> log.severe(message);
                case WARNING -> log.warning(message);
                case INFO -> log.info(message);
                default -> log.fine(message);        // DEBUG, VERBOSE
            }
        });
        // snippet:end java-observability-route-logs
        log.setLevel(Level.OFF); // keep the test output quiet
        DittoLogger.setCustomLogCallback((level, message) -> seen.add(level + " " + Thread.currentThread().getName()));
        Ditto ditto = dittos.open();
        TestDitto.await(ditto.getStore().execute("SELECT * FROM cars"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (seen.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20);
        System.out.println("custom callback lines=" + seen.size() + " first=" + (seen.isEmpty() ? "-" : seen.get(0))
            + " enabled=" + DittoLogger.isEnabled() + " level=" + DittoLogger.getMinimumLogLevel());
        assertTrue(seen.size() > 0);
    }

    @Test
    void exportAndFile() throws Exception {
        Ditto ditto = dittos.open();
        TestDitto.await(ditto.getStore().execute("SELECT * FROM cars"));
        File dir = TestDitto.freshDir();
        String exportPath = new File(dir, "ditto-logs.jsonl.gz").getPath();
        // snippet:start java-observability-export
        // Blocking: run it off request threads. The file must not exist yet and its
        // directory must; otherwise an IoException (IoAlreadyExists / IoNotFound).
        long bytes = DittoLogger.exportToFileBlocking(exportPath).toLongData();
        // snippet:end java-observability-export
        System.out.println("exported bytes=" + bytes);
        assertTrue(bytes > 0);
        DittoException.IoException existingErr = assertThrows(
            DittoException.IoException.class, () -> DittoLogger.exportToFileBlocking(exportPath));
        System.out.println("export to existing file -> " + existingErr.getClass().getName() + ": " + existingErr.getMessage());
        String logFile = new File(dir, "ditto.log").getPath();
        DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
        // snippet:start java-observability-log-file
        DittoLogger.setLogFile(logFile); // parent dir must exist; null unregisters
        // snippet:end java-observability-log-file
        Ditto second = dittos.open();
        second.getSync().start();
        TestDitto.await(second.getStore().execute("SELECT * FROM cars"));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (new File(logFile).length() == 0 && System.nanoTime() < deadline) Thread.sleep(50);
        long logBytes = new File(logFile).length();
        System.out.println("log file bytes=" + logBytes);
        assertTrue(logBytes > 0, "setLogFile should write Ditto logs to disk");
    }

    @Test
    void diskUsageAndPeerInfo() throws Exception {
        Ditto ditto = dittos.open();
        TestDitto.await(ditto.getStore().execute("INSERT INTO cars DOCUMENTS (:c)",
            TestDitto.args("c", TestDitto.args("_id", "d1"))));
        BlockingQueue<Long> sizes = new LinkedBlockingQueue<>();
        // snippet:start java-observability-disk-usage
        DittoDiskUsageItem now = ditto.getDiskUsage().getCurrent();
        System.out.println(now.getPath() + " " + now.getSizeInBytes() + " bytes");

        AutoCloseable watch = ditto.getDiskUsage().observe(item -> sizes.add(item.getSizeInBytes()));
        // snippet:end java-observability-disk-usage
        Long observedBytes = sizes.poll(15, TimeUnit.SECONDS);
        System.out.println("children=" + (now.getChildren() == null ? 0 : now.getChildren().size()) + " type=" + now.getType()
            + " observed=" + observedBytes);
        assertTrue(now.getSizeInBytes() > 0);
        assertNotNull(observedBytes);
        assertTrue(observedBytes > 0);
        // snippet:start java-observability-disk-usage-stop
        watch.close(); // before ditto.close()
        // snippet:end java-observability-disk-usage-stop

        // snippet:start java-observability-small-peer-info
        ditto.getSmallPeerInfo().setEnabled(true);                    // default true
        ditto.getSmallPeerInfo().setMetadata(Map.of("site", "plant-7", "role", "gateway"));
        // snippet:end java-observability-small-peer-info
        String metaJson = ditto.getSmallPeerInfo().getMetadataJsonString();
        System.out.println("small peer info json=" + metaJson);
        assertTrue(metaJson.contains("plant-7") && metaJson.contains("gateway"), metaJson);

        // snippet:start java-observability-system-info
        String info = ditto.getStore().execute("SELECT * FROM system:system_info", result ->
            result.getItems().size() + " rows, first: "
                + (result.getItems().isEmpty() ? "-" : result.getItems().get(0).getJsonString()))
            .toCompletableFuture().get(10, TimeUnit.SECONDS);
        // snippet:end java-observability-system-info
        System.out.println("system_info: " + info.substring(0, Math.min(250, info.length())));
        assertTrue(!info.startsWith("0 rows") && info.contains(" rows, first: {"), info);
    }
}
