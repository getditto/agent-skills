package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static probes.TestDitto.await;

import com.ditto.java.Ditto;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

/** Executed evidence for the 5.2.0 addition: DittoConfig.Builder.systemParameters. */
class SDK52Test {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    @Test
    void systemParametersApplyAtOpen() throws Exception {
        Ditto ditto = dittos.open(dittos.config(TestDitto.freshDir())
            .systemParameters(Map.of("DQL_STRICT_MODE", false))
            .build());
        boolean strict = await(ditto.getStore().execute("SHOW DQL_STRICT_MODE",
            result -> result.getItems().get(0).getValue().get("dql_strict_mode").asBoolean()));
        System.out.println("probe: SHOW DQL_STRICT_MODE after systemParameters(false) -> " + strict
            + "; config map -> " + ditto.getConfig().getSystemParameters());
        assertEquals(false, strict);
    }
}
