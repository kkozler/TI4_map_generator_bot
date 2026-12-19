package ti4.service.combat.sim;

/**
 * Bit flags for the {@link SimUnit#tags()} bitfield — per-unit metadata the sim-effect hooks key
 * on. Tags are set unconditionally by the state mapper (or directly by tests) and are inert
 * unless an effect or engine rule reads them; the exception is
 * {@link #WIPES_SIDES_ON_DEATH}, which is behavior by itself and therefore hook content on its
 * own (see the dispatch guarantee on {@link CombatSimulator}).
 */
public final class SimUnitTags {

    /** The unit cannot be destroyed by {@link SimEffect.DirectHit} (printed immunity, e.g. Spark). */
    public static final int DIRECT_HIT_IMMUNE = 1;

    /** The unit is a legal Devotion sacrifice (cruiser or destroyer). */
    public static final int DEVOTION_FODDER = 2;

    /** Any death of this unit destroys all remaining units on both sides (Yin flagship). */
    public static final int WIPES_SIDES_ON_DEATH = 4;

    /** The unit is a mech (trigger class for {@link SimEffect.SustainRetaliation}). */
    public static final int MECH = 8;

    /**
     * The unit is ground-combat structure fodder (a PDS mapped as a 0-dice participant): an
     * ordinary unit in every respect the mapper doesn't override, except that on
     * {@link SimCombatKind#GROUND} it absorbs kills in the third ground kill tier (after
     * infantry-class units and committed fighters, before mechs) and does NOT count toward
     * termination, victory or survivor histograms — a side whose remaining units are all fodder
     * has lost, without the opponent needing to kill it (see the ground-mode contract on
     * {@link CombatSimulator}). In {@link SimCombatKind#SPACE} battles the tag is completely
     * inert metadata, like the other non-{@link #WIPES_SIDES_ON_DEATH} tags: a fodder-tagged
     * unit behaves exactly as if untagged, and the tag never forces the hooked loop by itself.
     */
    public static final int STRUCTURE_FODDER = 16;

    private SimUnitTags() {}
}
