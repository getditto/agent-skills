// One Ditto instance per process, owned by the Spring container. Generated into the
// java-sdk skill's examples/minimal-app.md by scripts/sync-snippets.py; CI fails on drift.
// snippet:start java-spring-ditto-configuration
package com.example.cars;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;

@Configuration
public class DittoConfiguration {

    // destroyMethod = "close": Spring closes Ditto on shutdown, after every bean that
    // depends on it (and so after their observers and subscriptions) is destroyed.
    @Bean(destroyMethod = "close")
    public Ditto ditto(
        @Value("${ditto.database-id}") String databaseId,
        @Value("${ditto.offline-license}") String offlineLicense,
        @Value("${ditto.persistence-directory}") String persistenceDirectory
    ) throws DittoException {
        DittoConfig config = new DittoConfig.Builder(databaseId)
            // Peer-to-peer only. For Ditto Cloud: use .serverConnect(url) instead, remove
            // setOfflineOnlyLicenseToken below (it throws for a Server identity), and set
            // an expiration handler on ditto.getAuth() before starting sync.
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(new File(persistenceDirectory).getAbsoluteFile())
            .build();
        Ditto ditto = DittoFactory.create(config);
        try {
            ditto.setOfflineOnlyLicenseToken(offlineLicense);
            ditto.getSync().start();
        } catch (DittoException | RuntimeException e) {
            ditto.close(); // a failed bean is never destroyed by Spring
            throw e;
        }
        return ditto;
    }
}
// snippet:end java-spring-ditto-configuration
