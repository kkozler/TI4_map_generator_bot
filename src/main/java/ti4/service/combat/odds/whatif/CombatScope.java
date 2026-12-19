package ti4.service.combat.odds.whatif;

import java.util.Objects;
import ti4.game.Planet;
import ti4.service.combat.sim.SimCombatKind;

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

    public static CombatScope space(boolean openersIncluded) {
        return new CombatScope(SimCombatKind.SPACE, openersIncluded, true, null);
    }

    public static CombatScope groundAttacker(boolean openersIncluded, Planet planet) {
        return new CombatScope(SimCombatKind.GROUND, openersIncluded, true, planet);
    }

    public static CombatScope groundDefender(boolean openersIncluded, Planet planet) {
        return new CombatScope(SimCombatKind.GROUND, openersIncluded, false, planet);
    }

    public boolean isGround() {
        return kind == SimCombatKind.GROUND;
    }
}
