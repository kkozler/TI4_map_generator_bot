package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

/**
 * One opener volley: a group of shooters that roll together in {@link #phase} and whose hits are
 * assigned to one side of the battle under {@link #policy}. The state mapper builds one volley
 * per (shooting player, phase, target); the engine rolls all volleys of a phase from the same
 * state before assigning any of that phase's hits (see the dice-order contract on
 * {@link CombatSimulator}).
 *
 * @param phase when the volley fires, relative to other volleys and the combat rounds
 * @param targetsAttacker whether hits are assigned to the attacker's side ({@code false}: the
 *     defender's); shooter bindings ({@link SimVolleyUnit#boundUnitIndex()}) index the opposing
 *     side's unit list
 * @param policy how hits map onto the target's units
 * @param shooters the volley's shooters, rolled in list order (defensively copied)
 * @param rerollMisses whether each shooter rerolls its missed dice once — one die per miss,
 *     consumed inline immediately after that shooter's primary dice, at the shooter's own
 *     threshold (the Jol-Nar commander family; mirrors the real roll path's per-unit-group
 *     inline reroll). A shooter bound to a dead unit still rolls nothing at all. Hook content:
 *     a volley with this flag always dispatches to the hooked loop
 */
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

    /** Volley without miss-rerolls ({@code rerollMisses = false}); see the canonical constructor. */
    public SimVolley(
            SimPhase phase, boolean targetsAttacker, SimAssignmentPolicy policy, List<SimVolleyUnit> shooters) {
        this(phase, targetsAttacker, policy, shooters, false);
    }
}
