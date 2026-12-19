package ti4.service.combat.odds;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Per-user rate limit on Simulate presses: one sim per user per {@link #COOLDOWN}, across all
 * planner cards and games. Fleet-editing presses are free — only the sim itself is gated.
 *
 * <p>State is a static in-memory map (the {@code ThreadCreateListener} cooldown pattern):
 * intentionally loss-tolerant, since a bot restart or active/passive lease handoff merely
 * forgives at most one cooldown per user. Never persisted — the odds feature leaves no footprint
 * on game state.
 */
public final class CombatOddsCooldown {

    /** Minimum time between two granted Simulate presses by the same user. */
    public static final Duration COOLDOWN = Duration.ofSeconds(5);

    private static final Map<String, Instant> userToLastSimulate = new ConcurrentHashMap<>();

    private CombatOddsCooldown() {}

    /**
     * Attempts to start a simulation for {@code userId} now: returns {@code true} and records
     * the press if the user is off cooldown, {@code false} (recording nothing, so a denied spam
     * press never extends the wait) otherwise.
     */
    public static boolean tryAcquire(String userId) {
        return tryAcquire(userId, Instant.now());
    }

    /**
     * How much longer {@code userId} must wait before {@link #tryAcquire(String)} would grant a
     * press: {@link Duration#ZERO} for a user who is off cooldown (or has never simulated),
     * otherwise the positive time left. Read-only — never records anything, so surfaces may call
     * it freely to render a "wait N more seconds" notice after a denied press.
     */
    public static Duration remaining(String userId) {
        return remaining(userId, Instant.now());
    }

    /** Clock-injected variant of {@link #remaining(String)} for deterministic tests. */
    public static Duration remaining(String userId, Instant now) {
        Instant lastGranted = userToLastSimulate.get(userId);
        if (lastGranted == null) {
            return Duration.ZERO;
        }
        Duration left = Duration.between(now, lastGranted.plus(COOLDOWN));
        return left.isNegative() ? Duration.ZERO : left;
    }

    /**
     * Clock-injected variant of {@link #tryAcquire(String)} for deterministic tests. A press at
     * exactly {@code lastGranted + COOLDOWN} is allowed. Atomic per user via
     * {@link ConcurrentHashMap#compute}.
     */
    static boolean tryAcquire(String userId, Instant now) {
        AtomicBoolean acquired = new AtomicBoolean(false);
        userToLastSimulate.compute(userId, (_, lastGranted) -> {
            if (lastGranted == null || !lastGranted.plus(COOLDOWN).isAfter(now)) {
                acquired.set(true);
                return now;
            }
            return lastGranted;
        });
        return acquired.get();
    }
}
