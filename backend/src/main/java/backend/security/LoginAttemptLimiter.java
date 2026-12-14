package backend.security;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class LoginAttemptLimiter {
    private static final int MAX_ATTEMPTS = 10;
    private static final int MAX_TRACKED_KEYS = 10_000;
    private static final long WINDOW_MILLIS = 60_000;
    private final Map<String, ArrayDeque<Long>> attempts = new LinkedHashMap<>();

    public synchronized void checkAndRecord(String email, String remoteAddress) {
        long now = System.currentTimeMillis();
        String key = (remoteAddress == null ? "unknown" : remoteAddress)
                + ":" + email.trim().toLowerCase(java.util.Locale.ROOT);
        ArrayDeque<Long> times = attempts.get(key);
        if (times == null) {
            if (attempts.size() >= MAX_TRACKED_KEYS) {
                pruneExpired(now);
            }
            if (attempts.size() >= MAX_TRACKED_KEYS) {
                throw rateLimited();
            }
            times = new ArrayDeque<>();
            attempts.put(key, times);
        }
        while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MILLIS) {
            times.removeFirst();
        }
        if (times.size() >= MAX_ATTEMPTS) {
            throw rateLimited();
        }
        times.addLast(now);
    }

    public synchronized void clear(String email, String remoteAddress) {
        attempts.remove((remoteAddress == null ? "unknown" : remoteAddress)
                + ":" + email.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private void pruneExpired(long now) {
        Iterator<Map.Entry<String, ArrayDeque<Long>>> entries = attempts.entrySet().iterator();
        while (entries.hasNext()) {
            ArrayDeque<Long> times = entries.next().getValue();
            while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MILLIS) {
                times.removeFirst();
            }
            if (times.isEmpty()) entries.remove();
        }
    }

    private ResponseStatusException rateLimited() {
        return new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Too many login attempts. Wait a minute before trying again."
        );
    }
}
