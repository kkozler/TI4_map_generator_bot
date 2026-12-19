package ti4.service.combat.sim;

/**
 * Pre-combat opener phases the simulator resolves before the first combat round, in declaration
 * order, mirroring real-bot/rules resolution order: Space Cannon Offense, then Anti-Fighter
 * Barrage (space, {@code StartCombatService.combatCheck}), then Bombardment, then Space Cannon
 * Defense (the invasion steps, in printed-rules order — the live bot leaves their ordering
 * social), then start-of-combat abilities. Volleys within one phase roll simultaneously from the
 * same state; a later phase sees the earlier phase's casualties (a destroyer killed by Space
 * Cannon fires no AFB dice; a mech killed by Bombardment rolls no Space Cannon Defense dice
 * bound to it). The legacy loop only ever resolves the first two phases; the invasion phases,
 * the start-of-combat phase and the recurring end-of-round phase are hook content (see the
 * dispatch guarantee on {@link CombatSimulator}). A mapped battle never mixes space and ground
 * phases — but the resolution order here is deterministic regardless of what a request declares.
 */
public enum SimPhase {
    SPACE_CANNON_OFFENSE,
    ANTI_FIGHTER_BARRAGE,
    /**
     * Bombardment (invasion step 1): the attacker's bombardment volleys against the defender's
     * ground forces, resolved by the hooked opener loop after Anti-Fighter Barrage and before
     * Space Cannon Defense. Shooters are typically unbound (the bombarding ships are not ground
     * combat participants — the third-party Space Cannon precedent). Hook content by itself: the
     * legacy opener loop never resolves this phase, so a volley here always forces the hooked
     * loop (see the dispatch guarantee on {@link CombatSimulator}).
     */
    BOMBARDMENT,
    /**
     * Space Cannon Defense (invasion step 2): the defender's planet-side space cannon volleys
     * against the landing ground forces, resolved by the hooked opener loop after Bombardment —
     * so a Space Cannon Defense shooter bound to a defender unit that Bombardment killed (the
     * Xxcha mech) rolls nothing. Hook content by itself, exactly like {@link #BOMBARDMENT}.
     */
    SPACE_CANNON_DEFENSE,
    /**
     * Start-of-combat volleys (e.g. Mentak Ambush), resolved as the last step of the hooked
     * loop's start-of-combat block — after every opener phase's casualties (a bound shooter
     * killed by them rolls nothing) and after the start-of-combat effects (Assault Cannon,
     * Impulse Core, injected hits). Hook content by itself: a volley in this phase always forces
     * the hooked loop, since the legacy loop knows nothing of the start-of-combat block (see the
     * dispatch guarantee on {@link CombatSimulator}).
     */
    START_OF_COMBAT,
    /**
     * Recurring end-of-ground-round volleys (Harrow: the L1Z1X re-make their bombardment rolls
     * at the end of every ground combat round). Unlike every other phase this one is not a
     * pre-combat window at all: the hooked opener loop never resolves it, and the hooked round
     * loop instead re-rolls its volleys at the end of EVERY combat round — after the round's
     * assignment, trigger drains and Devotion, before the round's repairs — for as long as both
     * sides stand, assigning under the volley's policy with the CURRENT round number (so its
     * sustains stamp the round for the Duranium and retaliation machinery, unlike round-0
     * opener sustains). Attacker-shot volleys of this phase resolve before defender-shot ones,
     * in input-list order within each side. Bombardment-class for
     * {@link SimEffect.HitMultiplier}'s {@code BOMBARDMENT} scope. Hook content by itself: the
     * legacy loop knows nothing of end-of-round volleys, so a volley here always forces the
     * hooked loop (see the dispatch guarantee and the ground effect families contract on
     * {@link CombatSimulator}).
     */
    END_OF_GROUND_ROUND
}
