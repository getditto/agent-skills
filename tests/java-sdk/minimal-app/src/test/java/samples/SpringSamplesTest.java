package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoFactory;
import com.ditto.java.DittoLogLevel;
import com.ditto.java.DittoLogger;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import probes.TestDitto;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.List;

/** references/spring-boot.md: routing the Ditto core log into SLF4J/Logback. */
class SpringSamplesTest {

    // snippet:start java-spring-log-bridge
    /**
     * Call before DittoFactory.create, e.g. from main() before SpringApplication.run.
     * On 5.0.x a callback set before the first create is dropped: call it again after.
     */
    static void routeDittoLogsToSlf4j() {
        Logger log = LoggerFactory.getLogger("ditto");
        DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
        DittoLogger.setCustomLogCallback((level, message) -> {
            switch (level) {
                case ERROR -> log.error(message);
                case WARNING -> log.warn(message);
                case INFO -> log.info(message);
                case DEBUG, VERBOSE -> log.debug(message);
            }
        });
    }
    // snippet:end java-spring-log-bridge

    /** Child-process entry point: open and close Ditto with or without the bridge. */
    public static void main(String[] args) throws Exception {
        if (args[0].equals("bridge")) {
            Logger probe = LoggerFactory.getLogger("ditto");
            DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
            DittoLogger.setCustomLogCallback((level, message) -> probe.info("[bridged] " + message));
        }
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(new File(args[1]).getAbsoluteFile())
            .build());
        if (args[0].equals("bridge-after")) {
            Logger probe = LoggerFactory.getLogger("ditto");
            DittoLogger.setMinimumLogLevel(DittoLogLevel.INFO);
            DittoLogger.setCustomLogCallback((level, message) -> probe.info("[bridged] " + message));
        }
        // Callback delivery is asynchronous (5.0.4 delivered nothing when closed at once).
        ditto.getStore().execute("SELECT * FROM cars").toCompletableFuture().get(10, java.util.concurrent.TimeUnit.SECONDS);
        Thread.sleep(500);
        ditto.close();
    }

    private static List<String> runChild(String mode) throws Exception {
        String java = Paths.get(System.getProperty("java.home"), "bin", "java").toString();
        Process process = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
            SpringSamplesTest.class.getName(), mode, TestDitto.freshDir().getPath())
            .redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output.lines().toList();
    }

    @Test
    void customCallbackReplacesTheDefaultConsoleOutput() throws Exception {
        List<String> plain = runChild("plain");
        List<String> bridged = runChild("bridge");
        long plainDitto = plain.stream().filter(l -> l.contains("Ditto") || l.contains("ditto")).count();
        long bridgedLines = bridged.stream().filter(l -> l.contains("[bridged]")).count();
        long unbridged = bridged.stream().filter(l -> !l.contains("[bridged]") && !l.isBlank()
            && !l.contains("SLF4J") && !l.contains("Sharing is only supported")).count();
        System.out.println("probe: default console lines=" + plainDitto + ", bridged=" + bridgedLines
            + ", other lines with bridge=" + unbridged);
        plain.stream().limit(3).forEach(l -> System.out.println("probe: default line: " + l));
        bridged.stream().filter(l -> !l.contains("[bridged]") && !l.startsWith("Loading native library")).limit(20)
            .forEach(l -> System.out.println("probe: non-bridged line: " + l));
        long after = runChild("bridge-after").stream().filter(l -> l.contains("[bridged]")).count();
        System.out.println("probe: " + com.ditto.java.Ditto.VERSION + " callback set before first create -> "
            + bridgedLines + " lines; set after create -> " + after + " lines");
        assertTrue(after > 0, "a callback set after create receives core log lines");
        if (com.ditto.java.Ditto.VERSION.startsWith("5.0.")) {
            assertEquals(0, bridgedLines, "5.0.x drops a callback set before the first create");
        } else {
            assertTrue(bridgedLines > 0, "5.1+ keeps a callback set before the first create");
        }
    }

    @Test
    void bridgeCompilesAndInstalls() {
        routeDittoLogsToSlf4j();
        DittoLogger.unsetCustomLogCallback();
        DittoLogger.setMinimumLogLevel(DittoLogLevel.WARNING);
    }
}
