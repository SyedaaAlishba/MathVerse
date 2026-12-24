package com.mathverse.auth;

import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class TeamSessionRegistryTest {

    @Test
    void invalidateTeamSessions_invalidatesOnlyThatTeamsSessions() {
        TeamSessionRegistry registry = new TeamSessionRegistry();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();

        MockHttpSession teamAFirst = session();
        MockHttpSession teamASecond = session();
        MockHttpSession teamBSession = session();
        MockHttpSession adminSession = session(); // Admin sessions are simply never registered.

        registry.registerTeamSession(teamA, teamAFirst);
        registry.registerTeamSession(teamA, teamASecond);
        registry.registerTeamSession(teamB, teamBSession);

        registry.invalidateTeamSessions(teamA);

        assertThat(teamAFirst.isInvalid()).isTrue();
        assertThat(teamASecond.isInvalid()).isTrue();
        assertThat(teamBSession.isInvalid()).isFalse();
        assertThat(adminSession.isInvalid()).isFalse();

        // Repeated invalidation of an already-invalidated team is safe.
        assertThatCode(() -> registry.invalidateTeamSessions(teamA)).doesNotThrowAnyException();
        assertThat(teamBSession.isInvalid()).isFalse();
        assertThat(adminSession.isInvalid()).isFalse();
    }

    @Test
    void invalidateTeamSessions_alreadyInvalidatedSessions_doNotBlockRemainingSessions() {
        TeamSessionRegistry registry = new TeamSessionRegistry();
        UUID teamId = UUID.randomUUID();

        MockHttpSession alreadyInvalidated = session();
        MockHttpSession stillValid = session();
        registry.registerTeamSession(teamId, alreadyInvalidated);
        registry.registerTeamSession(teamId, stillValid);
        alreadyInvalidated.invalidate(); // concurrently invalidated / expired elsewhere

        registry.invalidateTeamSessions(teamId);

        assertThat(alreadyInvalidated.isInvalid()).isTrue();
        assertThat(stillValid.isInvalid()).isTrue();
    }

    @Test
    void registerTeamSession_reRegistrationMovesSessionAndRotationSafe() {
        TeamSessionRegistry registry = new TeamSessionRegistry();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        MockHttpSession session = session();

        registry.registerTeamSession(teamA, session);
        registry.registerTeamSession(teamA, session); // e.g. session-id rotation on re-login
        registry.registerTeamSession(teamB, session); // session reused for another principal

        registry.invalidateTeamSessions(teamA);
        assertThat(session.isInvalid()).isFalse(); // no stale registration under team A

        // Re-create session under team B (previous invalidation check above used a live session)
        MockHttpSession sessionB = session();
        registry.registerTeamSession(teamB, sessionB);
        registry.invalidateTeamSessions(teamB);
        assertThat(sessionB.isInvalid()).isTrue();
    }

    @Test
    void sessionDestroyed_removesRegistration() {
        TeamSessionRegistry registry = new TeamSessionRegistry();
        UUID teamId = UUID.randomUUID();
        MockHttpSession session = session();
        registry.registerTeamSession(teamId, session);

        registry.sessionDestroyed(new HttpSessionEvent(session));
        session.invalidate(); // already removed; invalidate for realism
        registry.sessionDestroyed(new HttpSessionEvent(session)); // idempotent

        MockHttpSession replacement = session();
        registry.registerTeamSession(teamId, replacement);
        registry.invalidateTeamSessions(teamId);
        assertThat(replacement.isInvalid()).isTrue();
    }

    @Test
    void invalidateTeamSessions_concurrentInvalidationAndOtherTeamRegistration_isSafe() throws Exception {
        TeamSessionRegistry registry = new TeamSessionRegistry();
        UUID teamA = UUID.randomUUID();
        UUID teamB = UUID.randomUUID();
        UUID teamC = UUID.randomUUID();

        List<MockHttpSession> teamASessions = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            MockHttpSession session = session();
            teamASessions.add(session);
            registry.registerTeamSession(teamA, session);
        }

        List<MockHttpSession> teamBSessions = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            teamBSessions.add(session());
        }

        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads / 2; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    registry.invalidateTeamSessions(teamA);
                    return null;
                }));
            }
            for (int i = 0; i < threads / 2; i++) {
                final int batch = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    int from = batch * 10;
                    for (int j = from; j < from + 10 && j < teamBSessions.size(); j++) {
                        registry.registerTeamSession(teamB, teamBSessions.get(j));
                        registry.registerTeamSession(teamC, session());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        for (MockHttpSession session : teamASessions) {
            assertThat(session.isInvalid()).isTrue();
        }
        for (MockHttpSession session : teamBSessions) {
            assertThat(session.isInvalid()).isFalse();
        }

        registry.invalidateTeamSessions(teamB);
        for (MockHttpSession session : teamBSessions) {
            assertThat(session.isInvalid()).isTrue();
        }
    }

    private static MockHttpSession session() {
        return new MockHttpSession();
    }
}
