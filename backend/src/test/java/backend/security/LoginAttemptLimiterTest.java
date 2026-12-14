package backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LoginAttemptLimiterTest {
    @Test
    void throttlesRepeatedAttemptsForTheSameAddressAndAccount() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter();
        for (int attempt = 0; attempt < 10; attempt++) {
            limiter.checkAndRecord("user@example.com", "127.0.0.1");
        }

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> limiter.checkAndRecord("user@example.com", "127.0.0.1"));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, error.getStatusCode());
    }

    @Test
    void successfulLoginCanClearThatAddressAndAccountBucket() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter();
        for (int attempt = 0; attempt < 10; attempt++) {
            limiter.checkAndRecord("user@example.com", "127.0.0.1");
        }

        limiter.clear("user@example.com", "127.0.0.1");

        limiter.checkAndRecord("user@example.com", "127.0.0.1");
    }
}
