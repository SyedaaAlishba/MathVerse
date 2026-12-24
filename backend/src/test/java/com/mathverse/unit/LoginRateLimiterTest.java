package com.mathverse.unit;

import com.mathverse.auth.LoginRateLimiter;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

class LoginRateLimiterTest {

    private static final Instant START = Instant.parse("2026-12-02T10:30:00Z");

    @Test
    void onlyFailuresBeyondConservativeThresholdAreRejected() {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);
        String key = LoginRateLimiter.key("team", "TEAM-001");

        for (int attempt = 1; attempt <= 10; attempt++) {
            assertThat(limiter.recordFailure(key))
                    .as("failed attempt %s inside allowance", attempt)
                    .isFalse();
        }
        assertThat(limiter.recordFailure(key)).isTrue();
        assertThat(limiter.recordFailure(key)).isTrue();
    }

    @Test
    void failureWindowExpires() {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(1, Duration.ofMinutes(5), clock);
        String key = LoginRateLimiter.key("admin", "event-admin");

        assertThat(limiter.recordFailure(key)).isFalse();
        assertThat(limiter.recordFailure(key)).isTrue();

        clock.advance(Duration.ofMinutes(5));
        assertThat(limiter.recordFailure(key)).isFalse();
    }

    @Test
    void resetClearsOnlyMatchingKey_andKeysAreRoleScopedAndCaseNormalized() {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(1, Duration.ofMinutes(5), clock);
        String teamKey = LoginRateLimiter.key("team", " TEAM-001 ");
        String adminKey = LoginRateLimiter.key("admin", "team-001");

        assertThat(teamKey).isEqualTo("team:team-001").isNotEqualTo(adminKey);
        assertThat(LoginRateLimiter.key("team", "   ")).isNull();

        assertThat(limiter.recordFailure(teamKey)).isFalse();
        assertThat(limiter.recordFailure(teamKey)).isTrue();
        assertThat(limiter.recordFailure(adminKey)).isFalse();

        limiter.reset(teamKey);
        assertThat(limiter.recordFailure(teamKey)).isFalse();
        // The separate admin key still has its own recorded failure; resetting
        // the team key must not clear another account/role.
        assertThat(limiter.recordFailure(adminKey)).isTrue();
    }

    @Test
    void blankKeysAreNeverTracked() {
        LoginRateLimiter limiter = new LoginRateLimiter(1, Duration.ofMinutes(5), Clock.systemUTC());
        assertThat(limiter.recordFailure(null)).isFalse();
        assertThat(limiter.recordFailure("")).isFalse();
        assertThat(limiter.recordFailure("   ")).isFalse();
        limiter.reset(null); // no error
    }

    @Test
    void expiredEntriesArePhysicallyRemovedWhileActiveEntriesAreRetained() {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);
        String expiredKey = LoginRateLimiter.key("team", "TEAM-EXPIRED");
        String activeKey = LoginRateLimiter.key("team", "TEAM-ACTIVE");

        assertThat(limiter.recordFailure(expiredKey)).isFalse(); // timestamp START
        assertThat(limiter.recordFailure(activeKey)).isFalse();  // timestamp START
        assertThat(trackedEntries(limiter)).containsKeys(expiredKey, activeKey);

        // 6 minutes later: START is outside the 5-minute window.
        clock.advance(Duration.ofMinutes(6));
        // Touch the active key again so it carries an in-window timestamp.
        assertThat(limiter.recordFailure(activeKey)).isFalse();

        limiter.evictStaleEntries();

        assertThat(trackedEntries(limiter))
                .doesNotContainKey(expiredKey) // physically removed, not merely pruned
                .containsKey(activeKey);      // active entry never removed prematurely

        Deque<Instant> active = trackedEntries(limiter).get(activeKey);
        assertThat(active).hasSize(1);
        assertThat(active.peekFirst()).isAfter(START.minus(Duration.ofMinutes(5)));

        // The active key is still counted normally after cleanup.
        assertThat(limiter.recordFailure(activeKey)).isFalse();
        assertThat(trackedEntries(limiter).get(activeKey)).hasSize(2);
    }

    @Test
    void manyUniqueExpiredKeysAreCleaned() {
        int keyCount = 1_000;
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);

        for (int i = 0; i < keyCount; i++) {
            assertThat(limiter.recordFailure(LoginRateLimiter.key("team", "TEAM-" + i)))
                    .isFalse();
        }
        assertThat(trackedEntries(limiter)).hasSize(keyCount);

        clock.advance(Duration.ofMinutes(6)); // every entry is now outside the window
        limiter.evictStaleEntries();

        assertThat(trackedEntries(limiter)).isEmpty(); // all abandoned entries reclaimed

        // No size-based eviction of actives: a fresh key still gets the full allowance.
        String freshKey = LoginRateLimiter.key("team", "TEAM-FRESH");
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.recordFailure(freshKey)).isFalse();
        }
        assertThat(limiter.recordFailure(freshKey)).isTrue();
    }

    @Test
    void concurrentRecordFailureCleanupAndResetRemainSafe() throws Exception {
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), Clock.systemUTC());
        int keyCount = 100;
        String[] keys = IntStream.range(0, keyCount)
                .mapToObj(i -> LoginRateLimiter.key("team", "TEAM-CONC-" + i))
                .toArray(String[]::new);

        ExecutorService executor = Executors.newFixedThreadPool(16);
        try {
            long stopAt = System.currentTimeMillis() + 5_000;
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                futures.add(executor.submit(() -> {
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    while (System.currentTimeMillis() < stopAt) {
                        String key = keys[rnd.nextInt(keyCount)];
                        switch (rnd.nextInt(3)) {
                            case 0 -> limiter.recordFailure(key);
                            case 1 -> limiter.reset(key);
                            default -> limiter.evictStaleEntries();
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get(); // fail the test if any task threw
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail("cleanup/record/reset task was interrupted", e);
                } catch (ExecutionException e) {
                    fail("cleanup/record/reset task failed", e.getCause());
                }
            }
        } finally {
            executor.shutdownNow();
        }

        // Invariant: no retained timestamp falls outside the failure window.
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofMinutes(5));
        for (Deque<Instant> attempts : trackedEntries(limiter).values()) {
            for (Instant recorded : attempts) {
                assertThat(recorded)
                        .as("recorded timestamp must be within the failure window")
                        .isAfter(cutoff)
                        .isBefore(now.plus(Duration.ofSeconds(10)));
            }
        }

        // Throttling is not weakened: a hot key still allows 10 failures and
        // rate-limits the 11th despite the concurrent storm.
        String hotKey = LoginRateLimiter.key("team", "TEAM-HOT");
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.recordFailure(hotKey)).isFalse();
        }
        assertThat(limiter.recordFailure(hotKey)).isTrue();
    }

    @Test
    void adminAndTeamRateLimitingRemainsIndependent() {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);
        String adminKey = LoginRateLimiter.key("admin", "event-admin");
        String teamKey = LoginRateLimiter.key("team", "event-admin"); // same account, different role

        assertThat(adminKey).isNotEqualTo(teamKey); // role isolation

        // Admin key: 10 failures allowed, 11th rate-limited.
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.recordFailure(adminKey)).isFalse();
        }
        assertThat(limiter.recordFailure(adminKey)).isTrue();

        // The team key with the same account name is unaffected by admin exhaustion.
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.recordFailure(teamKey)).isFalse();
        }
        assertThat(limiter.recordFailure(teamKey)).isTrue();

        // Resetting one role does not clear the other; each keeps its own state.
        limiter.reset(adminKey);
        assertThat(limiter.recordFailure(adminKey)).isFalse(); // fresh after reset
        assertThat(limiter.recordFailure(teamKey)).isTrue();   // still exhausted
    }

    @Test
    void recordFailureIsNotLostWhenEvictionRemovesDequeDuringLockRace() throws Exception {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);
        String key = LoginRateLimiter.key("team", "TEAM-RACE");

        // Pre-populate a stale deque so evictStaleEntries() will prune it to
        // empty and remove the mapping while holding the deque lock.
        ArrayDeque<Instant> staleDeque = new ArrayDeque<>();
        staleDeque.addLast(START.minus(Duration.ofMinutes(10)));

        CountDownLatch computeReturned = new CountDownLatch(1);
        CountDownLatch evictDone = new CountDownLatch(1);
        AtomicBoolean intercept = new AtomicBoolean(true);

        ConcurrentHashMap<String, Deque<Instant>> instrumented = new ConcurrentHashMap<>() {
            @Override
            public Deque<Instant> computeIfAbsent(String mapKey,
                    java.util.function.Function<? super String, ? extends Deque<Instant>> mappingFunction) {
                Deque<Instant> result = super.computeIfAbsent(mapKey, mappingFunction);
                if (intercept.compareAndSet(true, false) && key.equals(mapKey)) {
                    computeReturned.countDown();
                    try {
                        if (!evictDone.await(5, TimeUnit.SECONDS)) {
                            throw new RuntimeException("timed out waiting for eviction");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                }
                return result;
            }
        };
        instrumented.put(key, staleDeque);
        injectAttemptsMap(limiter, instrumented);

        AtomicReference<Boolean> failureResult = new AtomicReference<>();
        AtomicReference<Throwable> failureError = new AtomicReference<>();
        Thread recorder = new Thread(() -> {
            try {
                failureResult.set(limiter.recordFailure(key));
            } catch (Throwable t) {
                failureError.set(t);
            }
        }, "record-failure-race");

        recorder.start();
        assertThat(computeReturned.await(5, TimeUnit.SECONDS))
                .as("recordFailure should reach computeIfAbsent before locking")
                .isTrue();

        // Eviction now holds the deque lock, prunes it empty, and removes the
        // mapping. recordFailure() is paused after computeIfAbsent() and before
        // synchronized(attempts), so it will try to lock the orphaned deque next.
        limiter.evictStaleEntries();
        assertThat(trackedEntries(limiter))
                .as("eviction should have removed the stale mapping")
                .doesNotContainKey(key);

        evictDone.countDown();
        recorder.join(5000);
        assertThat(recorder.isAlive()).as("recorder thread should finish").isFalse();
        assertThat(failureError.get()).as("recordFailure should not throw").isNull();
        assertThat(failureResult.get()).as("first failure is within allowance").isFalse();

        // The failure must not be lost: it must be recorded in the live mapping.
        Map<String, Deque<Instant>> entries = trackedEntries(limiter);
        assertThat(entries).as("failure must be recorded in a live deque, not orphaned").containsKey(key);
        assertThat(entries.get(key)).hasSize(1);

        // Throttling remains intact for the same key.
        for (int i = 0; i < 9; i++) {
            assertThat(limiter.recordFailure(key)).as("attempt %s should still be within allowance", i + 2).isFalse();
        }
        assertThat(limiter.recordFailure(key)).as("11th failure exceeds maxAttempts=10").isTrue();
    }

    @Test
    void resetAppliesToLiveDequeWhenEvictionRemovesDequeDuringLockRace() throws Exception {
        MutableClock clock = new MutableClock(START);
        LoginRateLimiter limiter = new LoginRateLimiter(10, Duration.ofMinutes(5), clock);
        String key = LoginRateLimiter.key("team", "TEAM-RESET-RACE");

        // Stale deque D1: will be removed by eviction.
        ArrayDeque<Instant> staleDeque = new ArrayDeque<>();
        staleDeque.addLast(START.minus(Duration.ofMinutes(10)));

        CountDownLatch getReturned = new CountDownLatch(1);
        CountDownLatch evictDone = new CountDownLatch(1);
        AtomicBoolean intercept = new AtomicBoolean(true);

        // D2 represents a failure recorded concurrently after eviction removed D1
        // but before reset could clear D1. The reset must apply to D2 (live), not D1 (orphan).
        ArrayDeque<Instant> liveDeque = new ArrayDeque<>();
        liveDeque.addLast(START); // a fresh failure that must be cleared by reset

        ConcurrentHashMap<String, Deque<Instant>> instrumented = new ConcurrentHashMap<>() {
            @Override
            public Deque<Instant> get(Object mapKey) {
                Deque<Instant> result = super.get(mapKey);
                if (intercept.compareAndSet(true, false) && key.equals(mapKey) && result == staleDeque) {
                    getReturned.countDown();
                    try {
                        if (!evictDone.await(5, TimeUnit.SECONDS)) {
                            throw new RuntimeException("timed out waiting for eviction");
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    }
                }
                return result;
            }
        };
        instrumented.put(key, staleDeque);
        injectAttemptsMap(limiter, instrumented);

        AtomicReference<Throwable> resetError = new AtomicReference<>();
        Thread resetter = new Thread(() -> {
            try {
                limiter.reset(key);
            } catch (Throwable t) {
                resetError.set(t);
            }
        }, "reset-race");

        resetter.start();
        assertThat(getReturned.await(5, TimeUnit.SECONDS))
                .as("reset should read the stale deque before locking")
                .isTrue();

        // Evict removes the stale mapping while reset holds only the reference.
        limiter.evictStaleEntries();
        assertThat(trackedEntries(limiter)).doesNotContainKey(key);

        // Simulate a concurrent recordFailure that created a new live deque after
        // eviction removed the old one but before reset acquired the orphaned lock.
        instrumented.put(key, liveDeque);

        evictDone.countDown();
        resetter.join(5000);
        assertThat(resetter.isAlive()).as("reset thread should finish").isFalse();
        assertThat(resetError.get()).as("reset should not throw").isNull();

        // Reset must have cleared the live deque, not the orphaned stale deque.
        Map<String, Deque<Instant>> entries = trackedEntries(limiter);
        assertThat(entries).containsKey(key);
        assertThat(entries.get(key))
                .as("reset must clear the live deque; clearing only the orphan would lose the reset")
                .isEmpty();
    }

    /**
     * Test-only access to the private failure map, used to assert that stale
     * entries are physically removed (not just logically pruned).
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Deque<Instant>> trackedEntries(LoginRateLimiter limiter) {
        try {
            Field field = LoginRateLimiter.class.getDeclaredField("failedAttempts");
            field.setAccessible(true);
            return (Map<String, Deque<Instant>>) field.get(limiter);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new AssertionError("unable to access failedAttempts map", e);
        }
    }

    private static void injectAttemptsMap(LoginRateLimiter limiter, Map<String, Deque<Instant>> map) {
        try {
            Field field = LoginRateLimiter.class.getDeclaredField("failedAttempts");
            field.setAccessible(true);
            field.set(limiter, map);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new AssertionError("unable to inject failedAttempts map", e);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
