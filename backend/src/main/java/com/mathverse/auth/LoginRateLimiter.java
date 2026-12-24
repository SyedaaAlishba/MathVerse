package com.mathverse.auth;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Conservative in-memory sliding-window throttle for repeated <em>failed</em>
 * login attempts (API Specification v1.2 §3.5: rate limiting applies to failed
 * logins).
 *
 * <p>Scope decisions (Phase 7):
 * <ul>
 *   <li>Keyed per role + normalized account name only — never per team data,
 *       credential, session, or answer content. No key material is logged.</li>
 *   <li>Only failed credential verification is counted; malformed requests
 *       rejected before authentication are not. A successful login resets the
 *       key, and a caller whose credentials are currently correct can log in
 *       once the failure window has passed (or immediately reset it with a
 *       valid login at any time).</li>
 *   <li>Thresholds are deliberately generous ({@value #MAX_FAILED_ATTEMPTS}
 *       failed attempts per {@value #WINDOW_MINUTES} minutes per account):
 *       legitimate teams logging in once, and the ~200-team competition burst,
 *       are unaffected. Submissions and admin operations are intentionally
 *       <b>not</b> rate-limited here; duplicate/idempotency protection,
 *       authorization, and DB serialization already guard them, and blanket
 *       throttles could reject legitimate competition traffic.</li>
 *   <li>In-memory, per application instance; it neither persists nor shares
 *       state. No schema change.</li>
 * </ul>
 *
 * <p>Bounded memory (F-13): keys whose failure deques have fallen entirely
 * outside the {@value #WINDOW_MINUTES}-minute window are physically removed by
 * {@link #evictStaleEntries()}, which runs on a Spring fixed-delay schedule of
 * approximately 60 seconds. No Caffeine or arbitrary maximum-size eviction is
 * used; active entries are never evicted.
 *
 * <p>Concurrency: every mutation of a deque is synchronized on that deque.
 * {@link #reset(String)} clears the deque under its lock instead of dropping the
 * mapping, so a {@link #recordFailure(String)} that already obtained the deque
 * always writes to the live, still-mapped entry — a failure can never be
 * recorded into an orphaned deque and lost (which would weaken throttling).
 * Cleanup locks each deque while pruning and while conditionally removing its
 * map entry, so it runs safely alongside record failures and resets.
 */
@Component
public class LoginRateLimiter {

    public static final int MAX_FAILED_ATTEMPTS = 10;
    public static final int WINDOW_MINUTES = 5;
    public static final Duration FAILED_ATTEMPT_WINDOW = Duration.ofMinutes(WINDOW_MINUTES);

    // Stale-entry cleanup runs on a fixed delay of approximately 60 seconds.
    // fixedDelay (not fixedRate) guarantees cleanups never overlap: the next
    // run starts only after the previous one completes.
    private static final long STALE_ENTRY_CLEANUP_FIXED_DELAY_MS = 60_000;

    private ConcurrentMap<String, Deque<Instant>> failedAttempts = new ConcurrentHashMap<>();
    private final int maxAttempts;
    private final Duration window;
    private final Clock clock;

    public LoginRateLimiter() {
        this(MAX_FAILED_ATTEMPTS, FAILED_ATTEMPT_WINDOW, Clock.systemUTC());
    }

    public LoginRateLimiter(int maxAttempts, Duration window, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.clock = clock;
    }

    /** Role-prefixed, case-normalized key; blank keys are never tracked. */
    public static String key(String role, String accountName) {
        if (accountName == null || accountName.isBlank()) {
            return null;
        }
        String normalized = accountName.trim().toLowerCase(Locale.ROOT);
        return role + ":" + normalized;
    }

    /**
     * Record one failed attempt; returns {@code true} when this attempt is
     * rejected with 429 because the in-window failed-attempt count has exceeded
     * {@link #MAX_FAILED_ATTEMPTS}. The first {@code maxAttempts} failures in a
     * window still receive the normal generic authentication failure.
     */
    public boolean recordFailure(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        Instant now = Instant.now(clock);
        Instant cutoff = now.minus(window);
        while (true) {
            Deque<Instant> attempts = failedAttempts.computeIfAbsent(key, k -> new ArrayDeque<>());
            synchronized (attempts) {
                // Cleanup removes an empty deque under the same deque lock. A
                // recordFailure() that obtained this deque reference before
                // eviction removed the mapping must not write into an orphaned
                // deque, or the failure would be silently lost and throttling
                // weakened. Re-check the live mapping under the lock and retry
                // against the current deque when eviction won the race.
                if (failedAttempts.get(key) != attempts) {
                    continue;
                }
                prune(attempts, cutoff);
                attempts.addLast(now);
                // Bound memory for an aggressively hammered key while retaining the
                // earliest in-window attempts needed to determine recovery; excess
                // later attempts cannot change the rate-limit decision once limited.
                while (attempts.size() > maxAttempts + 1) {
                    attempts.removeLast();
                }
                return attempts.size() > maxAttempts;
            }
        }
    }

    /**
     * Clear any recorded failures for this key after a successful login.
     *
     * <p>The deque is cleared under its own lock rather than removing the map
     * entry, so a concurrent {@link #recordFailure(String)} that already
     * obtained this deque always writes to the live, still-mapped entry.
     * Resets and failures on the same key are serialized, which keeps the
     * throttle accurate (no uncounted failures) while leaving empty deques for
     * {@link #evictStaleEntries()} to physically remove.
     */
    public void reset(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        while (true) {
            Deque<Instant> attempts = failedAttempts.get(key);
            if (attempts == null) {
                return;
            }
            synchronized (attempts) {
                // Cleanup may remove this deque between get() and lock
                // acquisition. If that happened, a concurrent recordFailure()
                // may have created a new live deque for the same key; clearing
                // this orphan would miss it. Retry against the current mapping.
                if (failedAttempts.get(key) != attempts) {
                    continue;
                }
                attempts.clear();
                return;
            }
        }
    }

    /**
     * One cleanup cycle: prune timestamps older than the failure window from
     * every entry, and physically remove map entries whose deque is empty.
     *
     * <p>Safe to run concurrently with {@link #recordFailure(String)} and
     * {@link #reset(String)}: each deque is locked while it is pruned and while
     * its map entry is conditionally removed. An entry is removed only when its
     * deque is empty, and only via {@link ConcurrentMap#remove(Object,
     * Object)}, so a deque replaced by a concurrent operation is never deleted.
     */
    @Scheduled(fixedDelay = STALE_ENTRY_CLEANUP_FIXED_DELAY_MS)
    public void evictStaleEntries() {
        Instant now = Instant.now(clock);
        Instant cutoff = now.minus(window);
        for (Map.Entry<String, Deque<Instant>> entry : failedAttempts.entrySet()) {
            String key = entry.getKey();
            Deque<Instant> attempts = entry.getValue();
            synchronized (attempts) {
                prune(attempts, cutoff);
                if (attempts.isEmpty()) {
                    // Conditional removal: never delete a deque replaced by a
                    // concurrent recordFailure()/reset(); if the mapping no
                    // longer references this deque, the removal simply no-ops.
                    failedAttempts.remove(key, attempts);
                }
            }
        }
    }

    private static void prune(Deque<Instant> attempts, Instant cutoff) {
        while (!attempts.isEmpty() && !attempts.peekFirst().isAfter(cutoff)) {
            attempts.removeFirst();
        }
    }
}
