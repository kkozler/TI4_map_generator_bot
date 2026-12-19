package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

public record SimVolleySpec(
        SimPhase phase,
        boolean targetsAttacker,
        SimAssignmentPolicy policy,
        List<SimVolleyGroup> groups,
        boolean rerollMisses) {
    public SimVolleySpec {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(groups, "groups");
        groups = List.copyOf(groups);
    }

    public SimVolleySpec(
            SimPhase phase, boolean targetsAttacker, SimAssignmentPolicy policy, List<SimVolleyGroup> groups) {
        this(phase, targetsAttacker, policy, groups, false);
    }
}
