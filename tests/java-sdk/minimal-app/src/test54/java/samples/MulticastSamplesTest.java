package samples;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ditto.java.DittoException;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.transports.DittoMulticastConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import probes.TestDitto;

/** transports.md: reliable UDP multicast (5.4.0+). */
class MulticastSamplesTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    static void enableMulticast(Ditto ditto) throws Exception {
        // snippet:start java-transports-multicast
        // 5.4+: reliable UDP multicast sync. Off by default; configure while sync is stopped.
        // Every participating peer must use the same group and port. Not available on Windows.
        // Invalid transport settings throw synchronously here (undeclared checked DittoException).
        ditto.updateTransportConfig(config -> {
            config.peerToPeer().multicast().isEnabled(true);
            config.peerToPeer().wifiAware().isEnabled(false); // see the note below: required on desktop JVMs
        });
        ditto.getSync().start();
        // snippet:end java-transports-multicast
    }

    @Test
    void multicastDefaultsAndEnable() throws Exception {
        Ditto ditto = dittos.open();
        DittoMulticastConfig defaults = ditto.getTransportConfig().getPeerToPeer().getMulticast();
        System.out.println("multicast defaults: " + defaults);
        assertFalse(defaults.isEnabled());
        enableMulticast(ditto);
        assertTrue(ditto.getTransportConfig().getPeerToPeer().getMulticast().isEnabled());
        assertTrue(ditto.getSync().isActive());
    }

    @Test
    void multicastAloneIsRejectedBecauseWifiAwareIsOnByDefault() throws Exception {
        Ditto ditto = dittos.open();
        assertTrue(ditto.getTransportConfig().getPeerToPeer().getWifiAware().isEnabled(), "JVM default has Wi-Fi Aware on");
        // updateTransportConfig declares no exception, yet throws the checked DittoException.
        Exception e = assertThrows(Exception.class, () ->
            ditto.updateTransportConfig(config -> config.peerToPeer().multicast().isEnabled(true)));
        System.out.println("multicast without disabling Wi-Fi Aware: " + e.getClass().getName() + ": " + e.getMessage());
        assertInstanceOf(DittoException.class, e);
        assertFalse(ditto.getTransportConfig().getPeerToPeer().getMulticast().isEnabled(), "rejected update not applied");
    }
}
