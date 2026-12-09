package org.example.secshare.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory brute-force throttle for the login endpoint (CWE-307).
 *
 * <p>Counts consecutive <em>failed</em> login attempts per (account, client-IP) pair. After
 * {@code maxFailures} failures the pair is locked out for {@code lockoutMinutes}; while locked,
 * {@link #checkAllowed} rejects further attempts with {@code 429 Too Many Requests} — before any
 * password is checked, so a correct guess made during the lockout window is not honoured either.
 * A successful login clears the counter ({@link #recordSuccess}).
 *
 * <p>Scoped by account so that throttling one targeted account never locks unrelated users out,
 * and by IP so that a single attacker host cannot wash out its counter by cycling accounts. State
 * is best-effort in-memory (per instance); a stale entry is lazily reset once its window elapses.
 * A distributed deployment would back this with a shared store (see the write-up's residual risk).
 */
@Component
public class LoginRateLimiter {

    private final int maxFailures;
    private final Duration lockout;
    private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

    public LoginRateLimiter(
            @Value("${app.security.login.max-failures:5}") int maxFailures,
            @Value("${app.security.login.lockout-minutes:15}") long lockoutMinutes
    ) {
        this.maxFailures = maxFailures;
        this.lockout = Duration.ofMinutes(lockoutMinutes);
    }

    /** Rejects the attempt with 429 when the (account, ip) pair is currently locked out. */
    public void checkAllowed(String email, String ip) {
        Attempt a = attempts.get(key(email, ip));
        if (a != null && a.lockedUntil != null && Instant.now().isBefore(a.lockedUntil)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed login attempts. Try again later.");
        }
    }

    /** Records a failed attempt and arms the lockout once the threshold is reached. */
    public void recordFailure(String email, String ip) {
        String key = key(email, ip);
        Instant now = Instant.now();
        attempts.compute(key, (k, existing) -> {
            Attempt a = (existing == null || existing.isStale(now)) ? new Attempt() : existing;
            a.count++;
            if (a.count >= maxFailures) {
                a.lockedUntil = now.plus(lockout);
            }
            a.lastSeen = now;
            return a;
        });
    }

    /** Clears the counter for a pair after a successful authentication. */
    public void recordSuccess(String email, String ip) {
        attempts.remove(key(email, ip));
    }

    private String key(String email, String ip) {
        String e = email == null ? "" : email.trim().toLowerCase();
        String i = ip == null ? "" : ip;
        return e + "|" + i;
    }

    private final class Attempt {
        int count;
        Instant lockedUntil;
        Instant lastSeen = Instant.now();

        /** An entry whose lockout has elapsed (or that never locked and sat idle) can reset. */
        boolean isStale(Instant now) {
            if (lockedUntil != null) {
                return now.isAfter(lockedUntil);
            }
            return now.isAfter(lastSeen.plus(lockout));
        }
    }
}
