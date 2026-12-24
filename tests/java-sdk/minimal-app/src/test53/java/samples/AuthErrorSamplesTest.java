package samples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAuthenticationProvider;
import com.ditto.java.DittoAuthenticator;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.Test;

import probes.TestDitto;

import java.util.concurrent.TimeUnit;

/** Executed samples for errors.md: classified login failures (5.3.0+). */
class AuthErrorSamplesTest {
    @Test
    void classifiedLoginFailure() throws Exception {
        // Port 1 on loopback refuses connections: an unreachable auth server.
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder("00000000-1111-2222-3333-444444444444")
            .connect(new DittoConfig.Connect.Server("http://127.0.0.1:1"))
            .persistenceDirectory(TestDitto.freshDir())
            .build());
        try {
            DittoException.AuthenticationException missing = assertThrows(
                DittoException.AuthenticationException.class, () -> ditto.getSync().start());
            System.out.println("start without expiration handler -> " + missing.getMessage()
                + " failureCode=" + missing.getFailureCode());
            assertNull(missing.getFailureCode());

            DittoAuthenticator auth = ditto.getAuth();
            String token = "invalid-test-token";
            String action;
            // snippet:start java-errors-login
            DittoAuthenticator.LoginResult result = auth
                .login(token, DittoAuthenticationProvider.development())
                .toCompletableFuture().get(30, TimeUnit.SECONDS);
            // login() reports failure in the result; the stage itself completes normally.
            if (result.error() == null) {
                action = "logged in";
            } else if (result.error() instanceof DittoException.AuthenticationException auth5
                    && auth5.getFailureCode() != null) {            // 5.3.0+
                action = switch (auth5.getFailureCode()) {
                    case CREDENTIALS_REJECTED -> "get a new token; retrying this one cannot work";
                    case RETRYABLE_OR_UNKNOWN -> "retry with backoff";
                };
            } else {
                action = "failed: " + result.error().getMessage();
            }
            // snippet:end java-errors-login
            System.out.println("unreachable login -> " + action + " / " + result.error());
            DittoException.AuthenticationException e = assertInstanceOf(
                DittoException.AuthenticationException.class, result.error());
            assertEquals(DittoException.AuthenticationFailureCode.RETRYABLE_OR_UNKNOWN, e.getFailureCode());
        } finally {
            ditto.close();
        }
    }
}
