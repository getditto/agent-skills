package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAuthenticationProvider;
import com.ditto.java.DittoAuthenticationStatus;
import com.ditto.java.DittoAuthenticator;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import probes.TestDitto;

import java.io.File;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/** Executed evidence for skills/java-sdk/references/connect.md (CAP-03, CAP-04, CAP-05). */
class ConnectSamplesTest {
    private final List<Ditto> opened = new CopyOnWriteArrayList<>();

    @AfterEach
    void closeAll() {
        opened.forEach(Ditto::close);
    }

    static Ditto openSmallPeersOnly(String databaseId, String offlineLicense, File dataDir) throws DittoException {
        // snippet:start java-connect-small-peers
        DittoConfig config = new DittoConfig.Builder(databaseId)
            .connect(new DittoConfig.Connect.SmallPeersOnly()) // P2P only; no Ditto Server
            .persistenceDirectory(dataDir.getAbsoluteFile())    // always pass an absolute path
            .build();
        Ditto ditto = DittoFactory.create(config);              // synchronous; no CompletionStage
        try {
            ditto.setOfflineOnlyLicenseToken(offlineLicense);   // required before sync.start()
            ditto.getSync().start();
        } catch (DittoException e) {
            ditto.close();                                      // don't leak the open store
            throw e;
        }
        // snippet:end java-connect-small-peers
        return ditto;
    }

    @Test
    void smallPeersOnlyOpensLicensesAndStarts() throws Exception {
        File dir = TestDitto.freshDir();
        Ditto ditto = openSmallPeersOnly(TestDitto.DATABASE_ID, TestDitto.license(), dir);
        opened.add(ditto);
        assertTrue(ditto.isActivated());
        assertTrue(ditto.getSync().isActive());
        assertNull(ditto.getAuth(), "SmallPeersOnly has no authenticator");
        assertEquals(dir.getPath(), new File(ditto.getAbsolutePersistenceDirectory()).getPath());
    }

    static Ditto openServer(String databaseId, String serverUrl, String devToken, File dataDir) throws DittoException {
        // snippet:start java-connect-server
        DittoConfig config = new DittoConfig.Builder(databaseId)
            .serverConnect(serverUrl)                 // https://<id>.cloud.dittolive.app from the Portal
            .persistenceDirectory(dataDir.getAbsoluteFile())
            .build();
        Ditto ditto = DittoFactory.create(config);
        DittoAuthenticator auth = ditto.getAuth();    // non-null for Connect.Server

        // Required before sync.start(). Runs at first start and again before the token expires.
        auth.setExpirationHandler((expiring, secondsRemaining) ->
            expiring.getAuth()
                .login(devToken, DittoAuthenticationProvider.development())
                .thenAccept(result -> {
                    if (result.error() != null) {
                        System.err.println("Ditto login failed: " + result.error().getMessage());
                    }
                }));
        try {
            ditto.getSync().start();
        } catch (DittoException e) {
            ditto.close();
            throw e;
        }
        // snippet:end java-connect-server
        return ditto;
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DITTO_URL", matches = "https://.+")
    @EnabledIfEnvironmentVariable(named = "DITTO_TOKEN", matches = ".+")
    void serverConnectLogsIn() throws Exception {
        Ditto ditto = openServer(TestDitto.DATABASE_ID, System.getenv("DITTO_URL"),
            System.getenv("DITTO_TOKEN"), TestDitto.freshDir());
        opened.add(ditto);
        long deadline = System.currentTimeMillis() + 30_000;
        while (!ditto.getAuth().getStatus().isAuthenticated() && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
        }
        DittoAuthenticationStatus status = ditto.getAuth().getStatus();
        System.out.println("server auth: authenticated=" + status.isAuthenticated() + " userId=" + (status.getUserId() != null));
        assertTrue(status.isAuthenticated());
        assertTrue(ditto.getSync().isActive());
        while (!ditto.getPresence().getGraph().getLocalPeer().isConnectedToDittoServer()
                && System.currentTimeMillis() < deadline + 30_000) {
            Thread.sleep(200);
        }
        System.out.println("connected to Ditto Server: " + ditto.getPresence().getGraph().getLocalPeer().isConnectedToDittoServer()
            + " websocketUrls derived from the server URL: "
            + ditto.getTransportConfig().getConnect().getWebsocketUrls().stream().allMatch(u -> u.startsWith("wss://")));
        assertTrue(ditto.getPresence().getGraph().getLocalPeer().isConnectedToDittoServer());
    }

    @Test
    void serverStartWithoutExpirationHandlerThrows() {
        DittoConfig config = new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect("https://example.invalid")
            .persistenceDirectory(TestDitto.freshDir())
            .build();
        Ditto ditto = DittoFactory.create(config);
        opened.add(ditto);
        assertNotNull(ditto.getAuth());
        DittoException e = assertThrows(DittoException.class, () -> ditto.getSync().start());
        System.out.println("start without expiration handler: " + e.getClass().getName() + ": " + e.getMessage());
        assertInstanceOf(DittoException.AuthenticationException.class, e);
        assertFalse(ditto.getSync().isActive());
    }

    @Test
    void loginWithBadTokenReportsErrorInResult() throws Exception {
        DittoConfig config = new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect(TestDitto.envOrDefault("DITTO_URL", "https://example.invalid"))
            .persistenceDirectory(TestDitto.freshDir())
            .build();
        Ditto ditto = DittoFactory.create(config);
        opened.add(ditto);
        DittoAuthenticator.LoginResult result = ditto.getAuth()
            .login("not-a-real-token", DittoAuthenticationProvider.development())
            .toCompletableFuture().get(30, TimeUnit.SECONDS);
        System.out.println("bad login: error=" + (result.error() == null ? null
            : result.error().getClass().getName() + ": " + result.error().getMessage()));
        assertNotNull(result.error(), "a failed login completes normally with error set");
    }

    static AutoCloseable watchAuthStatus(Ditto ditto) {
        // snippet:start java-connect-auth-status
        // observeStatus(listener) returns AutoCloseable; it fires once at registration.
        AutoCloseable statusObserver = ditto.getAuth().observeStatus(status ->
            System.out.println("authenticated=" + status.isAuthenticated() + " user=" + status.getUserId()));
        // later: statusObserver.close();   (close() is declared to throw Exception)
        // snippet:end java-connect-auth-status
        return statusObserver;
    }

    @Test
    void authStatusObserverFiresAndCloses() throws Exception {
        DittoConfig config = new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect("https://example.invalid")
            .persistenceDirectory(TestDitto.freshDir())
            .build();
        Ditto ditto = DittoFactory.create(config);
        opened.add(ditto);
        CompletableFuture<Boolean> first = new CompletableFuture<>();
        AutoCloseable observer = ditto.getAuth().observeStatus(s -> first.complete(s.isAuthenticated()));
        assertFalse(first.get(10, TimeUnit.SECONDS));
        observer.close();
        watchAuthStatus(ditto).close();
    }

    static void lifecycle(Ditto ditto) throws DittoException {
        // snippet:start java-connect-lifecycle
        ditto.getSync().start();        // idempotent; throws DittoException if not activated
        boolean syncing = ditto.getSync().isActive();
        ditto.getSync().stop();         // local store keeps working; no network traffic
        // ...
        ditto.close();                  // ends sync, subscriptions and observers; releases the directory lock
        // snippet:end java-connect-lifecycle
        if (!syncing) throw new AssertionError("expected sync to be active");
    }

    @Test
    void lifecycleRunsAndCloseReleasesLock() throws Exception {
        File dir = TestDitto.freshDir();
        DittoConfig config = new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .connect(new DittoConfig.Connect.SmallPeersOnly()).persistenceDirectory(dir).build();
        Ditto ditto = DittoFactory.create(config);
        ditto.setOfflineOnlyLicenseToken(TestDitto.license());
        lifecycle(ditto);
        ditto.close(); // second close: no throw
        Ditto reopened = DittoFactory.create(config);
        opened.add(reopened);
        assertFalse(reopened.getSync().isActive(), "sync does not auto-start on open");
    }

    @Test
    void versionAndDefaults() {
        System.out.println("Ditto.VERSION=" + Ditto.VERSION);
        DittoConfig def = DittoConfig.getDefault();
        System.out.println("default config: dbId=" + def.getDatabaseId() + " connect=" + def.getConnect().getClass().getSimpleName()
            + " dir=" + def.getPersistenceDirectoryPath());
        assertEquals(System.getProperty("ditto.expectedVersion"), Ditto.VERSION);
    }
}
