package probes;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.Test;

import java.util.UUID;

/**
 * What an offline license does when the configured database ID is not the one it was
 * issued for. Asserts the observed behavior documented in minimal-app.md / spring-boot.md.
 */
class LicenseMismatchProbeTest {

    @Test
    void licenseWithADifferentDatabaseId() throws Exception {
        String otherId = UUID.randomUUID().toString();
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(otherId)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(TestDitto.freshDir())
            .build());
        try {
            ditto.setOfflineOnlyLicenseToken(TestDitto.license());
            ditto.getSync().start();
            System.out.println("probe: offline license with a different database ID -> accepted: activated="
                + ditto.isActivated() + ", sync active=" + ditto.getSync().isActive());
            assertTrue(ditto.isActivated(), "offline license accepted for another database ID");
            assertTrue(ditto.getSync().isActive(), "sync started with mismatched database ID");
        } finally {
            ditto.close();
        }
    }
}
