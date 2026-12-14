package ao.co.ensa.investor.security;

import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Temporary lockout after repeated failed logins (contract: "bloqueio temporário após tentativas falhadas").
 *
 * - 5 failed logins for one account within 15 minutes lock that account for 15 minutes.
 * - 20 failed logins from one IP address within 15 minutes block that address for 15 minutes.
 * - While locked, the password is not even checked. A successful login clears the account's counter.
 *
 * Kept in memory on purpose: no database change, nothing to clean up, and a restart of the API clears every lock.
 */
@Service
public class LoginAttemptService {

    static final int MAX_ACCOUNT_FAILURES = 5;
    static final int MAX_IP_FAILURES = 20;
    static final long WINDOW_MS = 15 * 60 * 1000L;
    static final long LOCK_MS = 15 * 60 * 1000L;
    private static final int MAX_ENTRIES = 50_000;

    private static final class Counter {
        int failures;
        long firstFailureAt;
        long lockedUntil;
    }

    private final Map<String, Counter> counters = new ConcurrentHashMap<>();

    /** Milliseconds the account or the IP is still locked for; 0 when login may be attempted. */
    public long lockedForMs(String account, String ip) {
        long now = System.currentTimeMillis();
        return Math.max(remaining(accountKey(account), now), remaining(ipKey(ip), now));
    }

    /** Records a failed login. Returns true when this failure locked the account or the IP. */
    public boolean recordFailure(String account, String ip) {
        long now = System.currentTimeMillis();
        if (counters.size() > MAX_ENTRIES) purgeExpired(now);
        boolean a = bump(accountKey(account), MAX_ACCOUNT_FAILURES, now);
        boolean b = bump(ipKey(ip), MAX_IP_FAILURES, now);
        return a || b;
    }

    public void recordSuccess(String account) {
        counters.remove(accountKey(account));
    }

    private long remaining(String key, long now) {
        if (key == null) return 0;
        Counter c = counters.get(key);
        if (c == null) return 0;
        synchronized (c) {
            return c.lockedUntil > now ? c.lockedUntil - now : 0;
        }
    }

    private boolean bump(String key, int max, long now) {
        if (key == null) return false;
        Counter c = counters.computeIfAbsent(key, k -> new Counter());
        synchronized (c) {
            if (c.lockedUntil > now) return false;               // already locked
            if (c.failures == 0 || now - c.firstFailureAt > WINDOW_MS) {   // new window
                c.failures = 0;
                c.firstFailureAt = now;
            }
            c.failures++;
            if (c.failures >= max) {
                c.lockedUntil = now + LOCK_MS;
                c.failures = 0;
                return true;
            }
            return false;
        }
    }

    private void purgeExpired(long now) {
        counters.entrySet().removeIf(e -> {
            Counter c = e.getValue();
            synchronized (c) {
                return c.lockedUntil <= now && now - c.firstFailureAt > WINDOW_MS;
            }
        });
    }

    private static String accountKey(String account) {
        return account == null || account.isBlank() ? null : "u:" + account.trim().toLowerCase(Locale.ROOT);
    }

    private static String ipKey(String ip) {
        return ip == null || ip.isBlank() ? null : "ip:" + ip.trim();
    }
}
