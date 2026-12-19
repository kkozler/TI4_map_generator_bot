package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

public record SimVolley(
        SimPhase phase,
        boolean targetsAttacker,
        SimAssignmentPolicy policy,
        List<SimVolleyUnit> shooters,
        boolean rerollMisses) {
    public SimVolley {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(shooters, "shooters");
        shooters = List.copyOf(shooters);
    }

    public SimVolley(
            SimPhase phase, boolean targetsAttacker, SimAssignmentPolicy policy, List<SimVolleyUnit> shooters) {
        this(phase, targetsAttacker, policy, shooters, false);
    }
}
