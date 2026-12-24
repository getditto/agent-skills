package samples;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.io.File;

/**
 * references/errors.md: DittoFactory.create declares no exceptions but throws checked
 * DittoException subclasses (here StoreException for a locked directory), so a direct
 * `catch (DittoException e)` around it does not compile.
 */
class CreateErrorSamplesTest {

    // snippet:start java-errors-create
    /** DittoFactory.create declares no `throws`, yet throws checked DittoExceptions. */
    static Ditto openDitto(DittoConfig config) throws DittoException {
        try {
            return DittoFactory.create(config);
        } catch (Exception e) {
            if (e instanceof DittoException dittoException) throw dittoException; // e.g. StoreException: File already locked
            throw e; // unchecked (IllegalArgumentException, ...)
        }
    }
    // snippet:end java-errors-create

    @Test
    void secondOpenOnALockedDirectoryThrowsACheckedStoreException() throws Exception {
        File dir = TestDitto.freshDir();
        DittoConfig config = new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly())
            .persistenceDirectory(dir)
            .build();
        Ditto first = openDitto(config);
        try {
            DittoException e = assertThrows(DittoException.class, () -> openDitto(config));
            assertInstanceOf(DittoException.StoreException.class, e);
            assertTrue(e.getMessage().contains("File already locked"), e.getMessage());
            System.out.println("probe: create on a locked directory -> " + e.getClass().getName());
        } finally {
            first.close();
        }
    }
}
