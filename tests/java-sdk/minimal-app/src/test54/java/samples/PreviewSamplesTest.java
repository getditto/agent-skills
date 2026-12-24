package samples;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoExperimental;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.io.File;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Executed samples for skills/java-sdk/references/preview.md. */
class PreviewSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    @Test
    void multicast() throws Exception {
        Ditto ditto = dittos.open();
        // snippet:start java-preview-multicast
        // 5.4+: reliable UDP multicast sync. Off by default; not available on Windows.
        // Configure while sync is stopped; every participating peer uses the same group/port.
        // Invalid multicast or P2P settings throw synchronously from updateTransportConfig.
        ditto.updateTransportConfig(config -> {
            // The default config has Wi-Fi Aware on; enabling multicast validates the whole
            // P2P block, and Wi-Fi Aware is unsupported on a server, so switch it off too.
            config.peerToPeer().wifiAware().isEnabled(false);
            config.peerToPeer().multicast().isEnabled(true).groupAddress("224.1.2.3").port(6003);
        });
        ditto.getSync().start();
        // snippet:end java-preview-multicast
        var m = ditto.getTransportConfig().getPeerToPeer().getMulticast();
        System.out.println("multicast after start: enabled=" + m.isEnabled() + " group=" + m.getGroupAddress()
            + " port=" + m.getPort() + " syncActive=" + ditto.getSync().isActive());
        assertTrue(m.isEnabled());
        ditto.getSync().stop();
    }

    @Test
    void experimentalConfig() throws Exception {
        String databaseId = TestDitto.DATABASE_ID;
        File directory = TestDitto.freshDir();
        // snippet:start java-preview-experimental
        DittoConfig config = new DittoConfig.Builder(databaseId)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(directory)
            .experimental(experimental -> experimental.isCoreExceptionBridgingEnabled(true))
            .build();
        // snippet:end java-preview-experimental
        System.out.println("default experimental = "
            + DittoConfig.getDefault().getExperimental().isCoreExceptionBridgingEnabled()
            + ", configured = " + config.getExperimental().isCoreExceptionBridgingEnabled());
        assertTrue(config.getExperimental().isCoreExceptionBridgingEnabled());
        dittos.open(config);
    }

    /** Child-process entry point: a panic may abort the JVM. */
    public static void main(String[] args) throws Exception {
        boolean bridging = Boolean.parseBoolean(args[0]);
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(new File(args[1]))
            .experimental(e -> e.isCoreExceptionBridgingEnabled(bridging))
            .build());
        try {
            DittoExperimental.triggerTestPanic();
            System.out.println("CHILD: triggerTestPanic returned normally");
        } catch (Throwable t) {
            System.out.println("CHILD: caught " + t.getClass().getName() + ": " + t.getMessage());
        }
        ditto.close();
        System.out.println("CHILD: exiting normally");
    }

    @Test
    void triggerTestPanicInChildProcess() throws Exception {
        for (boolean bridging : new boolean[] {false, true}) {
            Process p = new ProcessBuilder(List.of(
                ProcessHandle.current().info().command().orElse("java"),
                "-cp", System.getProperty("java.class.path"),
                PreviewSamplesTest.class.getName(), String.valueOf(bridging),
                TestDitto.freshDir().getAbsolutePath()))
                .redirectErrorStream(true).start();
            // Drain stdout/stderr concurrently so verbose native logs cannot fill the OS pipe buffer.
            CompletableFuture<String> output = CompletableFuture.supplyAsync(() -> {
                try {
                    return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                } catch (java.io.IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            boolean done = p.waitFor(60, TimeUnit.SECONDS);
            if (!done) p.destroyForcibly();
            String out = output.get(10, TimeUnit.SECONDS);
            StringBuilder relevant = new StringBuilder();
            for (String line : out.split("\n")) {
                if (!line.contains("ditto_configuration") && !line.contains("dial9")) relevant.append("    ").append(line, 0, Math.min(line.length(), 250)).append('\n');
            }
            System.out.println("triggerTestPanic bridging=" + bridging + " exited=" + done
                + " code=" + (done ? p.exitValue() : -1) + "\n" + relevant);
            assertTrue(done, "child process did not exit within 60 s");
            assertNotEquals(0, p.exitValue(), "triggerTestPanic must abort the child JVM");
            if (bridging) {
                assertTrue(out.contains("DittoException$FatalException"),
                    "bridged panic should surface FatalException:\n" + relevant);
            } else {
                assertFalse(out.contains("DittoException$FatalException"),
                    "unbridged panic should not throw FatalException:\n" + relevant);
            }
        }
    }
}
