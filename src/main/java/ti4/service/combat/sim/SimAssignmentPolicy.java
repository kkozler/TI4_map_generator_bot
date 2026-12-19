package ti4.service.combat.sim;

/**
 * How a volley's hits are assigned to its target side, encoding each opener's legal target class
 * (see {@code CombatSimulator.SideState#assignVolleyHits}). Excess hits are always discarded.
 */
public enum SimAssignmentPolicy {
    /**
     * Anti-Fighter Barrage: hits destroy fighters only, cheapest first, with no Sustain Damage —
     * a damaged-or-not sustaining fighter dies outright to one hit. Hits beyond the fighter count
     * are discarded.
     */
    AFB_FIGHTERS_ONLY,
    /**
     * Space Cannon: hits land on ships only — Sustain Damage on the highest-cost ship sustainers
     * first, then destroy the cheapest ships first. Non-ships (mechs, boarded ground forces)
     * neither sustain nor die to Space Cannon fire.
     */
    SPACE_CANNON_SHIPS,
    /**
     * {@link #SPACE_CANNON_SHIPS} with the Graviton Laser System reorder: non-fighter ships are
     * destroyed (cheapest first) before any fighter. Sustain behavior is unchanged.
     */
    SPACE_CANNON_SHIPS_FIGHTERS_LAST,
    /**
     * Start-of-combat volley hits (e.g. Mentak Ambush) land like combat-round hits: Sustain
     * Damage on the highest-cost sustainers first (Non-Euclidean Shielding and the Direct Hit
     * machinery fully live), then destroy the cheapest units first — the main combat orders, all
     * participants. Hit-cancellation plays (Shields Holding / HitCancel) are combat-round cards
     * and are NOT spent on these hits. Hook content by itself: the legacy loop cannot assign it,
     * so a volley carrying this policy always forces the hooked loop.
     */
    COMBAT_ALL,
    /**
     * Ground-combat hit assignment (Bombardment and Space Cannon Defense volleys; also the
     * order the ground round loop itself assigns by — mirroring the real bot reusing
     * {@code autoAssignGroundCombatHits} for all three): sustain everything first through the
     * full hooked sustain machinery (mech Sustain Damage on the highest-cost sustainers first,
     * Non-Euclidean ceil semantics, sustains stamped for the Direct Hit and repair families),
     * then destroy in the bot's ground kill tiers — everything else (the infantry class) first,
     * then committed fighters, then {@link SimUnitTags#STRUCTURE_FODDER}-tagged units, then
     * {@link SimUnitTags#MECH}-tagged units last — cheapest first (input-order ties) within each
     * tier. Hit-cancellation plays are combat-round cards and are NOT spent on volley hits. Hook
     * content by itself: the legacy loop cannot assign it, so a volley carrying this policy
     * always forces the hooked loop.
     */
    GROUND_ALL
}
