package ti4.service.combat.odds.whatif;

import java.util.Objects;
import ti4.game.Planet;
import ti4.service.combat.sim.SimCombatKind;

/**
 * Which combat a what-if enumeration is scoped to — milestone 8's combat-type awareness for the
 * toggle layer (plan decision 14). {@link WhatIfToggles} and {@link OpponentAssumptions} take one
 * of these to decide which modifier scopes and bespoke providers are in play; every pre-milestone-8
 * caller's boolean {@code openersIncluded} maps to {@link #space(boolean)}, keeping the space
 * enumeration byte-identical by construction.
 *
 * <p>{@code openersIncluded} says whether the surface simulates the pre-combat volleys: for SPACE
 * that is Space Cannon Offense + Anti-Fighter Barrage (planner and movement surfaces {@code true},
 * combat-start {@code false}); for GROUND it is Bombardment + Space Cannon Defense
 * (planner-invasion and landing-preview {@code true}, ground-combat-start {@code false}).
 *
 * <p>{@code requesterAttacks} and {@code planet} exist for the GROUND gates only. Several ground
 * options are side-bound where space options never were — Blitz, Disable, and Maneuvering Jets
 * belong to the invader, Proxima Targeting VI to the planet's defender — and Proxima's cancel
 * budget is derived from galvanized units standing on the invaded planet. For SPACE the factory
 * pins {@code requesterAttacks} to {@code true} and {@code planet} to {@code null}; no space gate
 * reads either.
 *
 * @param kind the engine arena the surface simulates ({@link SimCombatKind})
 * @param openersIncluded whether the surface simulates the pre-combat opener volleys (see above)
 * @param requesterAttacks whether the requester is the invading side of a GROUND combat
 *     (meaningless for SPACE — the space enumeration is side-agnostic)
 * @param planet the invaded planet of a GROUND combat; always {@code null} for SPACE
 */
public record CombatScope(SimCombatKind kind, boolean openersIncluded, boolean requesterAttacks, Planet planet) {

    public CombatScope {
        Objects.requireNonNull(kind, "kind");
        if (kind == SimCombatKind.GROUND && planet == null) {
            throw new IllegalArgumentException("a GROUND scope needs its invaded planet");
        }
        if (kind == SimCombatKind.SPACE && planet != null) {
            throw new IllegalArgumentException("a SPACE scope carries no planet");
        }
    }

    /** The space-combat scope every pre-milestone-8 call site maps to. */
    public static CombatScope space(boolean openersIncluded) {
        return new CombatScope(SimCombatKind.SPACE, openersIncluded, true, null);
    }

    /** A ground combat on {@code planet} with the requester as the invading side. */
    public static CombatScope groundAttacker(boolean openersIncluded, Planet planet) {
        return new CombatScope(SimCombatKind.GROUND, openersIncluded, true, planet);
    }

    /** A ground combat on {@code planet} with the requester defending it. */
    public static CombatScope groundDefender(boolean openersIncluded, Planet planet) {
        return new CombatScope(SimCombatKind.GROUND, openersIncluded, false, planet);
    }

    public boolean isGround() {
        return kind == SimCombatKind.GROUND;
    }
}
