package samples;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.ditto.java.Ditto;
import com.ditto.java.DittoAuthenticationProvider;
import com.ditto.java.DittoConfig;
import com.ditto.java.DittoException;
import com.ditto.java.DittoFactory;

import org.junit.jupiter.api.Test;
import probes.TestDitto;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** connect.md: login failure codes (5.3.0+). */
class AuthFailureSamplesTest {

    static CompletionStage<String> login(Ditto ditto, String token) {
        // snippet:start java-connect-login-failure-code
        return ditto.getAuth()
            .login(token, DittoAuthenticationProvider.development())
            .thenApply(result -> {
                DittoException error = result.error();     // failures complete normally; check error
                if (error == null) return "ok";
                if (error instanceof DittoException.AuthenticationException auth
                        && auth.getFailureCode() == DittoException.AuthenticationFailureCode.CREDENTIALS_REJECTED) {
                    return "rejected";                      // get a new token; retrying won't help
                }
                return "retry";                             // RETRYABLE_OR_UNKNOWN, null code, or other error
            });
        // snippet:end java-connect-login-failure-code
    }

    @Test
    void badTokenOutcome() throws Exception {
        String url = TestDitto.envOrDefault("DITTO_URL", "https://example.invalid");
        Ditto ditto = DittoFactory.create(new DittoConfig.Builder(TestDitto.DATABASE_ID)
            .serverConnect(url).persistenceDirectory(TestDitto.freshDir()).build());
        try {
            var raw = ditto.getAuth().login("not-a-real-token", DittoAuthenticationProvider.development())
                .toCompletableFuture().get(30, TimeUnit.SECONDS);
            DittoException error = raw.error();
            assertNotNull(error);
            String code = error instanceof DittoException.AuthenticationException a ? String.valueOf(a.getFailureCode()) : "n/a";
            System.out.println("bad token (" + (url.contains("example.invalid") ? "unreachable" : "real server")
                + "): " + error.getClass().getName() + " failureCode=" + code + " msg=" + error.getMessage());
            System.out.println("sample outcome: " + login(ditto, "not-a-real-token").toCompletableFuture().get(30, TimeUnit.SECONDS));
        } finally {
            ditto.close();
        }
    }
}
