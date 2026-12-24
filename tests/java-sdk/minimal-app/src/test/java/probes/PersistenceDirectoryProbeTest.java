package probes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Where a relative persistence directory goes, per Builder overload: the File overload
 * calls getAbsolutePath() (working directory); the String overload passes the relative
 * string to the SDK, which resolves it under its per-user application data root.
 */
class PersistenceDirectoryProbeTest {
    private final TestDitto dittos = new TestDitto();

    @AfterEach
    void close() {
        dittos.close();
    }

    @Test
    void relativeFileResolvesAgainstTheWorkingDirectory() throws Exception {
        String relative = "build/ditto-test-data/relative-file-" + UUID.randomUUID();
        Ditto ditto = dittos.open(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(new File(relative))
            .build());
        String resolved = ditto.getAbsolutePersistenceDirectory();
        String expected = new File(relative).getAbsolutePath();
        System.out.println("probe: persistenceDirectory(new File(relative)) -> " + resolved.replace(System.getProperty("user.dir"), "<cwd>"));
        assertEquals(Path.of(expected).normalize(), Path.of(resolved).normalize());
    }

    @Test
    void relativeStringResolvesOutsideTheWorkingDirectory() throws Exception {
        String relative = "java-skill-relative-string-" + UUID.randomUUID();
        Ditto ditto = dittos.open(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(relative)
            .build());
        String resolved = ditto.getAbsolutePersistenceDirectory();
        try {
            System.out.println("probe: persistenceDirectory(\"relative\") -> "
                + resolved.replace(System.getProperty("user.home"), "~"));
            assertTrue(resolved.endsWith(relative), resolved);
            assertNotEquals(Path.of(new File(relative).getAbsolutePath()).normalize(), Path.of(resolved).normalize());
        } finally {
            dittos.close();
            deleteRecursively(new File(resolved));
        }
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        file.delete();
    }
}
