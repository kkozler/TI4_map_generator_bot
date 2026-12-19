package ti4.service.combat.sim;

/**
 * Which combat arena a simulation request models — Milestone 8's engine ground mode.
 *
 * <p>{@link #SPACE} is the Milestones 1–7 engine exactly: every pre-existing {@code simulate}
 * overload delegates with it, so all existing call sites are signature- and behavior-stable.
 * {@link #GROUND} is hook content by itself — a named term of the dispatch predicate (see the
 * dispatch guarantee on {@link CombatSimulator}), so a ground battle always runs the hooked
 * loop, where the kind keys the ground-specific machinery: combat-round hit assignment in the
 * ground kill-tier order, and termination, victory and survivor counting over
 * non-{@link SimUnitTags#STRUCTURE_FODDER} units only (see the ground-mode contract on
 * {@link CombatSimulator}).
 */
public enum SimCombatKind {
    SPACE,
    GROUND
}
