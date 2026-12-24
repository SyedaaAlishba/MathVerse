/**
 * Reusable, server-authoritative countdown hook.
 *
 * Calculates remaining time from `deadlineAt - serverTime`, ticking once per second.
 * Re-anchors to the latest server snapshot whenever it changes, so background-tab
 * delays, client clock drift, etc. do not cause countdown drift.
 *
 * When `paused` is true the countdown freezes at the backend-reported
 * `remainingSecondsAtPause` value (passed via the `pausedSnapshot` option).
 *
 * The returned `remainingSeconds` is always clamped to [0, +∞) and safe to display
 * with `formatServerTime`.
 *
 * If `serverTime` is not provided, the hook falls back to clock-based recalculation
 * using `deadlineAt - Date.now()` on each tick. This satisfies the "background-tab
 * delays must not cause countdown drift" requirement because each tick recomputes
 * from the live deadline and current time rather than blindly decrementing.
 */
import { useEffect, useRef, useState } from 'react';

type UseCountdownOptions = {
  /** ISO-8601 deadline timestamp from the backend */
  deadlineAt: string | null;
  /** ISO-8601 server timestamp from the latest team/admin snapshot.
   *  Optional: when not provided, clock-based recalculation via
   *  `deadlineAt - Date.now()` is used on each tick. */
  serverTime: string | null;
  /** True when the round/super-over is currently paused (backend authoritative) */
  paused: boolean;
  /** Seconds remaining at the moment the pause was applied (backend value) */
  pausedSnapshot: number | null;
  /** Optional: when true, the countdown will not auto-start until the first
   *  server snapshot arrives (useful for initial render before server data is
   *  available). */
  startWhenReady?: boolean;
};

/**
 * Returns the remaining seconds countdown value.
 *
 * - When `serverTime` is provided:
 *     remaining = max(0, ceil((deadlineAtMs - serverTimeMs) / 1000))
 *   Each tick re-anchors to the live server time offset, so background-tab
 *   delays and client clock drift are automatically corrected.
 *   The tick uses adjusted client time (nowMs + offset) rather than raw Date.now().
 *
 * - When `serverTime` is null and `deadlineAt` is provided:
 *     remaining = max(0, ceil((deadlineAtMs - nowMs) / 1000))
 *   on every tick. This is clock-based recalculation anchored to the initial
 *   server snapshot. Re-anchoring occurs when the component's data
 *   dependencies change (new monitoring snapshot, pause/unpause, etc.).
 *
 * - When `paused` is true the value freezes at `pausedSnapshot` (the backend
 *   `remainingSecondsAtPause`). Resuming re-anchors to the current
 *   `deadlineAt - serverTime` (or `deadlineAt - now` if no serverTime).
 *
 * - Terminal states (COMPLETED/UNRESOLVED/READY for Super Over, or no active
 *   round for AdminMonitoring) should be handled by the caller by not passing
 *  `deadlineAt` / setting `paused` appropriately.
 */
export function useCountdown({
  deadlineAt,
  serverTime,
  paused,
  pausedSnapshot,
  startWhenReady = false,
}: UseCountdownOptions) {
  const [remainingSeconds, setRemainingSeconds] = useState<number | null>(
    null,
  );
  const tickRef = useRef<number | null>(null);
  const latestDeadlineAtRef = useRef<string | null>(deadlineAt);
  const latestServerTimeRef = useRef<string | null>(serverTime);
  const latestPausedSnapshotRef = useRef<number | null>(pausedSnapshot);
  const pausedRef = useRef<boolean>(paused);

  // --- Track server/client offset for clock-corrected ticks ---
  // When serverTime is provided, we compute an offset (serverMs - nowMs)
  // at the time the countdown starts. Every tick then uses adjustedNow =
  // nowMs + offset so that the remaining calculation is anchored to the
  // server's time reference, correcting for client clock drift and
  // background-tab time loss.
  const initialNowRef = useRef<number | null>(null);
  const serverTimeMsRef = useRef<number | null>(null);

  // Sync refs so the latest values are always available inside the effect.
  useEffect(() => {
    latestDeadlineAtRef.current = deadlineAt;
  }, [deadlineAt]);
  useEffect(() => {
    latestServerTimeRef.current = serverTime;
  }, [serverTime]);
  useEffect(() => {
    latestPausedSnapshotRef.current = pausedSnapshot;
  }, [pausedSnapshot]);
  pausedRef.current = paused;

  // --- Single effect: initialize anchor + start tick loop + handle pause/resume + cleanup ---
  useEffect(() => {
    // --- Initial anchor computation ---
    if (startWhenReady && (!deadlineAt || (serverTime == null && pausedSnapshot == null))) {
      setRemainingSeconds(null);
      // Clean up any existing interval on disable.
      if (tickRef.current != null) {
        clearInterval(tickRef.current);
        tickRef.current = null;
      }
      return;
    }

    // Case 1: serverTime provided — anchor via deadlineAt - serverTime
    if (deadlineAt != null && serverTime != null) {
      const deadlineMs = new Date(deadlineAt).getTime();
      const serverMs = new Date(serverTime).getTime();
      if (!Number.isNaN(deadlineMs) && !Number.isNaN(serverMs)) {
        // Compute the server/client offset at the moment the countdown starts.
        const nowMs = Date.now();
        serverTimeMsRef.current = serverMs;
        initialNowRef.current = nowMs;

        // When the timer is paused, freeze at the backend-reported pausedSnapshot
        // rather than decrementing from deadlineAt - serverTime.
        if (paused && pausedSnapshot != null && pausedSnapshot >= 0) {
          setRemainingSeconds(pausedSnapshot);
          // Clean up any active interval since the timer is frozen.
          if (tickRef.current != null) {
            clearInterval(tickRef.current);
            tickRef.current = null;
          }
        } else {
          // Use the server-anchored initial value: deadlineAt - serverTime.
          const raw = Math.max(0, Math.ceil((deadlineMs - serverMs) / 1000));
          setRemainingSeconds(raw);

          // Start the tick loop only if not paused.
          // The tick loop uses adjusted client time (nowMs + offset) so that
          // background-tab delays and client clock drift are automatically corrected.
          if (!paused) {
            startTickLoop();
          }
        }
        return;
      }
    }

    // Case 2: serverTime not provided, but deadlineAt is available.
    // Use the pausedSnapshot as the initial anchor, or compute from
    // deadlineAt - now at the moment of mount.
    if (deadlineAt != null) {
      if (pausedSnapshot != null && pausedSnapshot >= 0 && paused) {
        setRemainingSeconds(pausedSnapshot);
      } else {
        // Compute initial value from deadlineAt - now (client time).
        const deadlineMs = new Date(deadlineAt).getTime();
        const nowMs = Date.now();
        if (!Number.isNaN(deadlineMs)) {
          const raw = Math.max(0, Math.ceil((deadlineMs - nowMs) / 1000));
          setRemainingSeconds(raw);
        }
      }
      // Start the tick loop only if not paused
      if (!paused) {
        startTickLoop();
      }
      return;
    }

    // No deadline information — clear the countdown and stop tick loop.
    setRemainingSeconds(null);
    if (tickRef.current != null) {
      clearInterval(tickRef.current);
      tickRef.current = null;
    }
  }, [
    deadlineAt,
    serverTime,
    paused,
    pausedSnapshot,
    startWhenReady,
  ]);

  // --- Start the 1-second tick loop ---
  function startTickLoop() {
    // Clean up any existing interval.
    if (tickRef.current != null) {
      clearInterval(tickRef.current);
      tickRef.current = null;
    }

    // Run a first synchronous update so the UI is immediate.
    if (latestDeadlineAtRef.current != null) {
      const deadlineMs = new Date(latestDeadlineAtRef.current).getTime();

      // Use adjusted client time when serverTime is available, otherwise raw Date.now().
      const nowMs = latestServerTimeRef.current != null
        ? Date.now() + (serverTimeMsRef.current != null
          ? serverTimeMsRef.current - initialNowRef.current!
          : 0)
        : Date.now();

      if (!Number.isNaN(deadlineMs)) {
        const raw = Math.max(0, Math.ceil((deadlineMs - nowMs) / 1000));
        setRemainingSeconds(raw);
      }
    }

    tickRef.current = setInterval(() => {
      if (latestDeadlineAtRef.current != null) {
        const deadlineMs = new Date(latestDeadlineAtRef.current).getTime();

        // Use adjusted client time when serverTime is available, otherwise raw Date.now().
        const nowMs = latestServerTimeRef.current != null
          ? Date.now() + (serverTimeMsRef.current != null
            ? serverTimeMsRef.current - initialNowRef.current!
            : 0)
          : Date.now();

        if (!Number.isNaN(deadlineMs)) {
          // Clock-based recalculation: every tick recomputes from the live
          // deadline and adjusted current time, so background-tab delays and client
          // clock drift are automatically corrected.
          const raw = Math.max(0, Math.ceil((deadlineMs - nowMs) / 1000));
          setRemainingSeconds(raw);
        } else {
          setRemainingSeconds(0);
        }
      } else {
        // No deadline — clamp at 0.
        setRemainingSeconds(0);
      }
    }, 1000);
  }

  // --- Cleanup on unmount / component re-run ---
  useEffect(() => {
    return () => {
      if (tickRef.current != null) {
        clearInterval(tickRef.current);
      }
    };
  }, []);

  return { remainingSeconds };
}

export type { UseCountdownOptions };