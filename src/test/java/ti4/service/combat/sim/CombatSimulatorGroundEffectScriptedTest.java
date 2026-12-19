package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 8 ground effect families:
 * {@link SimEffect.HitMultiplier} (post-multiply of realized totals, both scopes, the
 * bombardment-class phase predicate, multiplicative composition, ownership),
 * {@link SimEffect.VolleyHitCancel} (cancel before sustain/assignment, per-battle total budget,
 * exact-phase matching, its slot after the multiplier), the recurring
 * {@link SimPhase#END_OF_GROUND_ROUND} volleys (Harrow: fresh dice every round, current-round
 * sustain stamps feeding Duranium and SustainRetaliation, stopping with the battle), and
 * {@link SimEffect.SustainRetaliation}'s {@code triggersOnGroundVolleys} flag (round-0
 * GROUND_ALL sustains, with immediate post-volley delivery). Conventions follow
 * {@link CombatSimulatorGroundScriptedTest}: every test asserts exact end states and full
 * script consumption — which pins the RNG contract's dice positions, in particular the
 * END_OF_GROUND_ROUND re-roll at every round's end — and every battle runs through a public
 * {@code simulate} overload.
 */
class CombatSimulatorGroundEffectScriptedTest {

    private static SimUnit infantry(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, false, false, false, false, cost, 0);
    }

    /** A ground force that rolls no dice and can never hit — pure tier-1 hit fodder. */
    private static SimUnit passiveInfantry(double cost) {
        return new SimUnit(0, 11, 11, false, false, false, false, cost, 0);
    }

    /** A sustaining mech (tier 4, MECH-tagged). */
    private static SimUnit sustainMech(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, true, false, false, false, cost, SimUnitTags.MECH);
    }

    /**
     * A MECH-tagged shooter WITHOUT Sustain Damage: it dies last (tier 4) and rolls dice until
     * it does, so its dice pin exactly how many earlier units each hit total killed.
     */
    private static SimUnit shooterMech(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, hitsOn, false, false, false, false, cost, SimUnitTags.MECH);
    }

    private static SimVolley bombardment(int dice, int hitsOn) {
        return new SimVolley(
                SimPhase.BOMBARDMENT,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(dice, hitsOn, -1)));
    }

    private static SimVolley spaceCannonDefense(int dice, int hitsOn) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_DEFENSE,
                true,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(dice, hitsOn, -1)));
    }

    /** A Harrow volley: attacker-shot, unbound, re-rolled at the end of every ground round. */
    private static SimVolley harrow(int dice, int hitsOn) {
        return new SimVolley(
                SimPhase.END_OF_GROUND_ROUND,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(dice, hitsOn, -1)));
    }

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static CombatSimResult runGround(
            List<SimUnit> attacker,
            List<SimUnit> defender,
            List<SimVolley> volleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            ScriptedRandomGenerator rng) {
        return CombatSimulator.simulate(
                SimCombatKind.GROUND, attacker, defender, volleys, attackerEffects, defenderEffects, 1, rng);
    }

    // ------------------------------------------------------------------
    // HitMultiplier: combat-round scope
    // ------------------------------------------------------------------

    @Test
    void multiplierDoublesTheRealizedRoundTotalIncludingSelfRerollAdditions() {
        // Round 1: primary [hit, miss], self-reroll turns the miss into a hit — raw total 2 —
        // and the GROUND_COMBAT_ROUNDS multiplier doubles the REALIZED total to 4, wiping all
        // four defenders in one round. Doubling only the primary roll (2*1+1=3) or not doubling
        // at all (2) would leave the tier-4 shooter mech alive to roll in round 2, desyncing
        // the script.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender =
                List.of(passiveInfantry(0.5), passiveInfantry(0.5), passiveInfantry(0.5), shooterMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, 1, // round 1 attacker primary: 1 hit, 1 miss
                1, // round 1 defender: the shooter mech misses
                8); // attacker self-reroll: the miss becomes a hit -> raw 2, realized 4

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(),
                effects(
                        new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS),
                        new SimEffect.SelfReroll(1)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void reprisalHitsAreAddedAfterTheMultiplierAndNeverMultiplied() {
        // The attacker holds the round multiplier AND Valkyrie-style HitReprisal(1). Round 1:
        // raw 1, realized 2, then the reprisal rides on top for exactly 3 — killing the three
        // tier-1 defenders and leaving the shooter mech for round 2. Reprisal-inside-the-
        // multiplier ((1+1)*2 = 4) would wipe the defender in round 1 and leave the round-2
        // dice unconsumed; no multiplier (1+1 = 2) would leave a tier-1 unit to absorb round
        // 2's hit and force a round 3.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender =
                List.of(passiveInfantry(0.5), passiveInfantry(0.5), passiveInfantry(0.5), shooterMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, 1, // round 1 attacker primary: 1 hit (raw 1, realized 2)
                8, // round 1 defender: the mech hits -> triggers the attacker's reprisal
                8, // round 2 attacker survivor: hit -> realized 2, kills the mech
                1); // round 2 defender: the mech misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(),
                effects(
                        new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS),
                        new SimEffect.HitReprisal(1)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void twoMultipliersComposeMultiplicatively() {
        // Two HitMultiplier(2) effects compose to x4: round 1's single raw hit kills all four
        // tier-1 defenders at once, and round 2's kills the mech. At x2 the battle would need
        // more rounds than the script has dice for.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(
                passiveInfantry(0.5),
                passiveInfantry(0.5),
                passiveInfantry(0.5),
                passiveInfantry(0.5),
                shooterMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // round 1 attacker: 1 raw hit -> x4 = 4 kills (all tier-1 units)
                1, // round 1 defender: the mech misses
                8, // round 2 attacker: 1 raw hit -> x4, kills the mech (excess discarded)
                1); // round 2 defender: the mech misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(),
                effects(
                        new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS),
                        new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // HitMultiplier: bombardment-class volley scope
    // ------------------------------------------------------------------

    @Test
    void bombardmentScopedMultiplierDoublesTheVolleyButNotTheCombatRounds() {
        // Scope separation: the BOMBARDMENT-scoped multiplier doubles the bombardment volley's
        // single rolled hit to 2 kills, but the attacker's combat-round hits stay unmultiplied
        // (the GROUND_COMBAT_ROUNDS bit is absent) — rounds 1 and 2 kill exactly one defender
        // each. A leaked round doubling would wipe the defender in round 1 and strand the
        // round-2 dice; an unmultiplied volley would leave three defenders rolling three dice
        // in round 1.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender =
                List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5), infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // bombardment: 1 rolled hit -> x2 = 2 kills
                8, // round 1 attacker: 1 hit, NOT doubled -> kills one
                1, 1, // round 1 defender: the two survivors miss
                8, // round 2 attacker: 1 hit -> kills the last defender
                1); // round 2 defender: the survivor misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(2, 5)),
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void spaceCannonDefenseVolleyIsNeverInTheBombardmentClass() {
        // The defender owns a BOMBARDMENT-scoped multiplier and shoots the Space Cannon Defense
        // volley — which is NOT bombardment-class, so its hit is not doubled: exactly one
        // landing infantry dies, and the two survivors roll two round-1 dice. A doubled SCD
        // volley would leave only one.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon Defense: 1 hit, NOT doubled -> kills one landing infantry
                8, 1, // round 1 attacker: the two survivors score 1 hit -> kills the defender
                1); // round 1 defender: the infantry misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(spaceCannonDefense(1, 6)),
                SimSideEffects.NONE,
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void multiplierAppliesOnlyToVolleysShotByItsOwner() {
        // Ownership: the DEFENDER holds the BOMBARDMENT-scoped multiplier, so the ATTACKER's
        // bombardment volley is untouched — one rolled hit kills exactly one defender, and the
        // survivor rolls its round-1 die. A cross-applied doubling would wipe the defender
        // before round 1 and strand the combat dice.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: 1 hit, not doubled by the DEFENDER's multiplier
                8, // round 1 attacker: hit -> kills the surviving defender
                1); // round 1 defender: the survivor misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // VolleyHitCancel
    // ------------------------------------------------------------------

    @Test
    void volleyCancelSpendsBeforeSustainSoATwoHitBombardmentCostsOneSustain() {
        // A 2-hit bombardment against two sustain mechs with VolleyHitCancel(1, BOMBARDMENT):
        // the cancel spends BEFORE assignment, so only one hit reaches the sustain machinery —
        // the high-cost mech sustains it and the cheap mech stays FRESH, sustaining round 1's
        // hit and dying only in round 2, with the high mech falling in round 3. Cancelling
        // after the sustain spend (or not at all) would damage both mechs in the volley and end
        // the battle a round earlier, stranding scripted dice.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(sustainMech(1, 8, 4), sustainMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // bombardment: 2 hits -> cancel 1, the high mech sustains the other
                8, 1, 1, // round 1: attacker hit -> the FRESH cheap mech sustains; mechs miss
                8, 1, 1, // round 2: attacker hit -> no fresh sustainer, the cheap mech dies
                8, 1); // round 3: attacker hit -> the high mech dies

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(2, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void volleyCancelBudgetIsOncePerBattleAcrossVolleysAndResetsPerIteration() {
        // Two 1-hit bombardment volleys against VolleyHitCancel(1, BOMBARDMENT): the budget is
        // a per-battle TOTAL spent greedy-earliest — the first volley drains it, the second's
        // hit lands. Run twice with an identical script: the budget must reset between
        // iterations (both iterations play out identically), but never within one battle.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 8, 1, // iteration 1: volley 1 canceled, volley 2 kills; round 1 finishes
                10, 10, 8, 1); // iteration 2: the exact same battle — the budget was reset

        CombatSimResult result = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                attacker,
                defender,
                List.of(bombardment(1, 5), bombardment(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)),
                2,
                rng);

        assertEquals(2, result.attackerWins());
        assertArrayEquals(new int[] {0, 2}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {2, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void volleyCancelMatchesItsPhaseExactly() {
        // The attacker holds VolleyHitCancel(1, BOMBARDMENT), but the incoming volley is Space
        // Cannon Defense: phase matching is EXACT, so nothing is canceled and one landing
        // infantry dies. A phase-class (or any-phase) match would keep both attackers alive
        // and desync round 1's dice.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // Space Cannon Defense: 1 hit -> NOT canceled by the BOMBARDMENT cancel
                8, // round 1 attacker: the survivor hits -> kills the defender
                1); // round 1 defender: the infantry misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(spaceCannonDefense(1, 6)),
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void multiplierAppliesBeforeVolleyCancel() {
        // Slot order within one volley: the shooter's multiplier doubles the rolled hit to 2
        // BEFORE the target's cancel spends, so one hit still lands and kills a defender.
        // Cancel-before-multiplier would compute (1 - 1) * 2 = 0, keep both defenders alive,
        // and desync round 1.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: 1 rolled hit -> x2 = 2 -> cancel 1 -> 1 kill
                8, // round 1 attacker: hit -> kills the surviving defender
                1); // round 1 defender: the survivor misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(1, 5)),
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // END_OF_GROUND_ROUND (Harrow)
    // ------------------------------------------------------------------

    @Test
    void endOfRoundVolleyRollsFreshDiceEveryRoundAndStopsWhenCombatEnds() {
        // The 2-die Harrow volley re-rolls its FULL dice at the end of every round: round 1's
        // pass scores 1 hit, round 2's pass rolls both dice again and scores 2, wiping the
        // defender — after which no further Harrow dice are consumed (full script consumption
        // pins both the per-round re-roll and the stop).
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // round 1 attacker: miss
                1, 1, 1, // round 1 defender: all miss
                10, 1, // Harrow, round 1 end: 1 hit -> kills one defender
                1, // round 2 attacker: miss
                1, 1, // round 2 defender: the survivors miss
                10, 10); // Harrow, round 2 end: both dice hit -> the defender is wiped

        CombatSimResult result =
                runGround(attacker, defender, List.of(harrow(2, 5)), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void harrowSustainBlocksDuraniumThatRoundAndTriggersMechRetaliation() {
        // The Harrow pass assigns with the CURRENT round number: the defending mech's sustain
        // is stamped round 1, so (a) the Sardakk-style SustainRetaliation(1, MAX, MECH) fires —
        // its hit is delivered immediately and kills an attacker infantry before round 1's
        // repairs — and (b) the defender's Duranium Armor may NOT repair the mech at that same
        // round's end (it just sustained). The still-damaged mech then dies to round 2's single
        // hit. A round-0 Harrow stamp would both silence the retaliation and un-block Duranium,
        // desyncing the script twice over.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(sustainMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1 attacker: both miss
                1, // round 1 defender: the mech misses
                10, // Harrow, round 1 end: hit -> the mech sustains, retaliation kills an infantry
                8, // round 2 attacker: the survivor hits -> the unrepaired mech dies
                1); // round 2 defender: the mech misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(harrow(1, 5)),
                SimSideEffects.NONE,
                effects(
                        new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH),
                        new SimEffect.DuraniumArmor()),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void bombardmentScopedMultiplierDoublesHarrowVolleys() {
        // The bombardment-class predicate: a Harrow volley IS a bombardment roll, so the
        // owner's BOMBARDMENT-scoped multiplier doubles it — each round-end pass kills two
        // defenders off one rolled hit, ending the battle after round 2. Unmultiplied Harrow
        // would need a third round the script has no dice for.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(passiveInfantry(0.5), passiveInfantry(0.5), passiveInfantry(0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // round 1 attacker: miss
                10, // Harrow, round 1 end: 1 rolled hit -> x2 = 2 kills
                1, // round 2 attacker: miss
                10); // Harrow, round 2 end: 1 rolled hit -> x2, kills the last defender

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(harrow(1, 5)),
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void endOfRoundCancelBudgetSpansRoundsWithoutRefreshing() {
        // VolleyHitCancel(1, END_OF_GROUND_ROUND) cancels round 1's Harrow hit — and is then
        // spent for the whole battle: round 2's Harrow hit lands. A per-round refresh would
        // cancel round 2's hit too and leave the battle (and the script) running longer.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(passiveInfantry(0.5), passiveInfantry(0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // round 1 attacker: miss
                10, // Harrow, round 1 end: hit -> canceled (budget spent)
                1, // round 2 attacker: miss
                10, // Harrow, round 2 end: hit -> lands, kills one defender
                8); // round 3 attacker: hit -> kills the last defender; no further Harrow roll

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(harrow(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.END_OF_GROUND_ROUND)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void bombardmentCancelNeverTouchesHarrowVolleys() {
        // The exact-phase caveat from the other side: a BOMBARDMENT-phase cancel does NOT
        // cancel END_OF_GROUND_ROUND (Harrow) volleys — a card covering both windows must
        // register one effect per phase. Round 1's Harrow hit lands untouched.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(passiveInfantry(0.5), passiveInfantry(0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // round 1 attacker: miss
                10, // Harrow, round 1 end: hit -> NOT canceled, kills one defender
                8); // round 2 attacker: hit -> kills the last defender; no further Harrow roll

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(harrow(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // SustainRetaliation.triggersOnGroundVolleys
    // ------------------------------------------------------------------

    @Test
    void openerGroundVolleySustainsStaySilentWithoutTheFlag() {
        // The milestone-7 compat form (triggersOnGroundVolleys = false): a bombardment sustain
        // at round 0 queues NOTHING — the attacker keeps its infantry, kills the damaged mech
        // in round 1, and the retaliation budget was not burned either.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(sustainMech(1, 8, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: hit -> the mech sustains at round 0, silently
                8, // round 1 attacker: hit -> the damaged mech dies
                1); // round 1 defender: the mech misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                List.of(bombardment(1, 5)),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void flaggedRetaliationFiresOffABombardmentSustainBeforeTheNextPhaseRolls() {
        // triggersOnGroundVolleys = true, with the delivery timing pinned: the bombardment
        // sustain's retaliation hit is assigned immediately after THAT volley's assignment —
        // through the ground tiers — killing the attacker's cheap infantry BEFORE the
        // start-of-combat phase rolls, so the 3-die START_OF_COMBAT volley bound to that
        // infantry is silenced and consumes no dice. A delivery deferred to round 1 would let
        // the bound volley roll and desync the script.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(sustainMech(1, 8, 2));
        List<SimVolley> volleys = List.of(
                bombardment(1, 5),
                new SimVolley(
                        SimPhase.START_OF_COMBAT,
                        false,
                        SimAssignmentPolicy.COMBAT_ALL,
                        List.of(new SimVolleyUnit(3, 6, 0))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // bombardment: hit -> the mech sustains -> retaliation kills infantry 0
                // START_OF_COMBAT: its shooter is bound to the dead infantry — no dice at all
                8, // round 1 attacker: the survivor hits -> the damaged mech dies
                1); // round 1 defender: the mech misses before dying

        CombatSimResult result = runGround(
                attacker,
                defender,
                volleys,
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(1, Integer.MAX_VALUE, SimUnitTags.MECH, true)),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Dispatch: the END_OF_GROUND_ROUND phase term in isolation
    // ------------------------------------------------------------------

    @Test
    void endOfGroundRoundPhaseVolleyAloneForcesTheHookedLoop() {
        // Mirrors the stage-2 phase-term pins: a SPACE battle (kind-less overload), no effects,
        // and a legacy-mappable policy (SPACE_CANNON_SHIPS) — the END_OF_GROUND_ROUND phase is
        // the only hook content, and the legacy loop would silently drop the volley. The hooked
        // round loop instead resolves it at round 1's end, killing the destroyer (the phase
        // machinery resolves deterministically regardless of the declared kind).
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 1));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.END_OF_GROUND_ROUND,
                false,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, // round 1 attacker: miss
                1, 1, // round 1 defender: both ships miss
                10, // end-of-round volley: hit -> kills the destroyer (cheapest ship)
                10, // round 2 attacker: hit -> kills the cruiser
                1); // round 2 defender: the cruiser misses before dying

        CombatSimResult result =
                CombatSimulator.simulate(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, 1, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }
}
