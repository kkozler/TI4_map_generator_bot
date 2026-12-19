package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

/**
 * One opener volley at the group-spec level: all of one player's shooters for one phase against
 * one target side, before expansion into per-shooter engine units. The state mapper builds one
 * spec per (shooting player, phase, target) with a non-empty shooter collection;
 * {@code CombatSimStateMapper.SimBattleSpec#volleys()} expands specs into engine
 * {@link SimVolley}s, resolving bound groups against the shooting side's combat groups.
 *
 * @param phase when the volley fires relative to other volleys and the combat rounds
 * @param targetsAttacker whether hits are assigned to the attacker's side ({@code false}: the
 *     defender's); bound groups belong to the opposing-of-target side
 * @param policy how hits map onto the target's units (already merged per target: if Graviton
 *     Laser System applies against the target, every Space Cannon spec targeting it carries the
 *     fighters-last policy)
 * @param groups the volley's shooter groups, ordered cost ascending then unit id (defensively
 *     copied)
 * @param rerollMisses whether every shooter rerolls its missed dice once (the Jol-Nar commander
 *     family; see {@link SimVolley#rerollMisses()}); applied per volley uniformly — the state
 *     mapper sets it from the shooting player's gate ({@code SimEffectDetector})
 */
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

    /** Volley spec without miss-rerolls ({@code rerollMisses = false}); see the canonical constructor. */
    public SimVolleySpec(
            SimPhase phase, boolean targetsAttacker, SimAssignmentPolicy policy, List<SimVolleyGroup> groups) {
        this(phase, targetsAttacker, policy, groups, false);
    }
}
