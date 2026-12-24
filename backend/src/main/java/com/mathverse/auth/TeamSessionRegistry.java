package com.mathverse.auth;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Tracks authenticated team sessions by team id so a password reset can invalidate
 * exactly that team's existing sessions.
 *
 * <p>Sessions are stored only in the servlet container's existing in-memory session
 * infrastructure; this registry holds references to those sessions solely so they
 * can be invalidated on team-scoped password reset. No session attributes, cookies,
 * credentials, or session identifiers are read from or written to audit logs.
 *
 * <p>All mutation and invalidation is serialized on this registry instance so
 * concurrent logins, logouts, session expiry, and team invalidation cannot corrupt
 * the session sets. Invalidating an already-invalidated session is safe, and only
 * sessions currently registered for the requested team are touched. Registered
 * sessions are removed when the container destroys them (logout, invalidation,
 * expiry, or shutdown).
 */
@Component
public class TeamSessionRegistry implements HttpSessionListener {

    private final Map<UUID, Set<HttpSession>> sessionsByTeam = new HashMap<>();

    /**
     * Registers an authenticated team session, first removing any prior registration
     * of the same session (for example after session-id rotation or a re-login).
     */
    public synchronized void registerTeamSession(UUID teamId, HttpSession session) {
        Objects.requireNonNull(teamId, "teamId must not be null");
        Objects.requireNonNull(session, "session must not be null");
        removeSessionLocked(session);
        sessionsByTeam.computeIfAbsent(teamId, key -> new HashSet<>()).add(session);
    }

    /** Removes a session from tracking, if present. Safe to call with {@code null}. */
    public synchronized void deregisterSession(HttpSession session) {
        if (session == null) {
            return;
        }
        removeSessionLocked(session);
    }

    /**
     * Invalidates every currently tracked session for the given team. Sessions
     * belonging to other teams or to Admin users are never touched. Invalidation
     * failures (including already-invalidated sessions) are swallowed per session
     * so one stale session cannot block invalidation of the rest.
     */
    public synchronized void invalidateTeamSessions(UUID teamId) {
        if (teamId == null) {
            return;
        }
        Set<HttpSession> sessions = sessionsByTeam.remove(teamId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        List<HttpSession> snapshot = new ArrayList<>(sessions);
        for (HttpSession session : snapshot) {
            invalidateSessionSafely(session);
        }
    }

    @Override
    public void sessionCreated(HttpSessionEvent event) {
        // Registration happens only for authenticated team sessions at login.
    }

    @Override
    public synchronized void sessionDestroyed(HttpSessionEvent event) {
        if (event != null) {
            removeSessionLocked(event.getSession());
        }
    }

    /** Caller must hold this instance's monitor. */
    private void removeSessionLocked(HttpSession session) {
        if (session == null) {
            return;
        }
        Iterator<Map.Entry<UUID, Set<HttpSession>>> teamIterator = sessionsByTeam.entrySet().iterator();
        while (teamIterator.hasNext()) {
            Map.Entry<UUID, Set<HttpSession>> teamEntry = teamIterator.next();
            Set<HttpSession> sessions = teamEntry.getValue();
            Iterator<HttpSession> sessionIterator = sessions.iterator();
            while (sessionIterator.hasNext()) {
                if (sameSession(sessionIterator.next(), session)) {
                    sessionIterator.remove();
                }
            }
            if (sessions.isEmpty()) {
                teamIterator.remove();
            }
        }
    }

    private static void invalidateSessionSafely(HttpSession session) {
        if (session == null) {
            return;
        }
        try {
            session.invalidate();
        } catch (RuntimeException ignored) {
            // Already invalidated / expired sessions need no further work; never
            // let one stale or concurrently invalidated session block the rest.
        }
    }

    private static boolean sameSession(HttpSession first, HttpSession second) {
        if (first == second) {
            return true;
        }
        if (first == null || second == null) {
            return false;
        }
        String firstId = sessionId(first);
        String secondId = sessionId(second);
        return firstId != null && firstId.equals(secondId);
    }

    private static String sessionId(HttpSession session) {
        try {
            return session.getId();
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
