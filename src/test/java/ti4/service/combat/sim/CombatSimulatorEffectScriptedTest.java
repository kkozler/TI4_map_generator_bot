package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 7 sim-effect hook families (docs/combat-odds/DESIGN.md).
 * Like {@link CombatSimulatorScriptedTest}, every test asserts exact end states and that the dice
 * script was fully consumed — which additionally pins the hook-family RNG contract: declared
 * effects and tags consume zero extra dice, so a script sized for the surviving units' combat and
 * volley dice alone must come out even.
 *
 * <p>All battles run through the public {@code simulate} overload, so these tests also exercise
 * the {@code hasHookContent} dispatch: each battle's effects or tags must force the hooked loop,
 * or the asserted hook behavior cannot occur.
 */
class CombatSimulatorEffectScriptedTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    private static SimUnit taggedShip(int dice, int hitsOn, boolean sustain, double cost, int tags) {
        return new SimUnit(dice, hitsOn, hitsOn, sustain, false, false, true, cost, tags);
    }

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
    }

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static SimSideEffects avoiding(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.AVOID_DIRECT_HIT);
    }

    private static SimVolley scoAtDefender(SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE, false, SimAssignmentPolicy.SPACE_CANNON_SHIPS, List.of(shooters));
    }

    private static CombatSimResult run(
            List<SimUnit> attacker,
            List<SimUnit> defender,
            List<SimVolley> volleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            ScriptedRandomGenerator rng) {
        return CombatSimulator.simulate(attacker, defender, volleys, attackerEffects, defenderEffects, 1, rng);
    }

    // ------------------------------------------------------------------
    // WIPES_SIDES_ON_DEATH (Yin flagship wipe)
    // ------------------------------------------------------------------

    @Test
    void wipeTaggedUnitDyingMidRoundKillsBothSides() {
        // The wipe-tagged unit is the attacker's cheapest, so the defender's single hit kills it
        // through the death funnel — which must immediately empty BOTH sides: the surviving
        // attacker cruiser and both untouched defender cruisers all die, and the battle scores as
        // the existing both-empty draw. The tag alone (no effects) must force the hooked loop.
        List<SimUnit> attacker =
                List.of(taggedShip(1, 8, false, 1, SimUnitTags.WIPES_SIDES_ON_DEATH), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                1, 1, // round 1 attacker: both miss
                10, 1); // round 1 defender: one hit -> kills the wipe unit -> wipe

        CombatSimResult result = run(attacker, defender, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertEquals(0, result.attackerWins());
        assertEquals(0, result.defenderWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining()); // no round 2: the wipe ended the battle
    }

    @Test
    void wipeTaggedUnitDyingToOpenerVolleyKillsBothSides() {
        // A Space Cannon volley kills the defender's wipe-tagged ship before round 1. Opener
        // deaths funnel through killUnit on the hooked path too, so the wipe fires immediately:
        // the attacker dies with it and not a single combat die is rolled.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(taggedShip(1, 8, false, 1, SimUnitTags.WIPES_SIDES_ON_DEATH));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                false,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(1, 6, -1))));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10); // the volley hits

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining()); // no combat round was rolled
    }

    // ------------------------------------------------------------------
    // Non-Euclidean Shielding
    // ------------------------------------------------------------------

    @Test
    void nonEuclideanSpendsOneSustainPerTwoHits() {
        // 3 hits against 2 fresh sustainers: ceil semantics spend exactly 2 sustains
        // (min(sustains, (hits + 1) / 2)) and nothing leaks through — both dreadnoughts enter
        // round 2 damaged but alive, proven by the defender's 2 dice in round 2.
        List<SimUnit> attacker = List.of(ship(3, 3, false, 12));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 10, // round 1 attacker: 3 hits
                1, 1, // round 1 defender: both dreads miss; both sustain (2 sustains eat 3 hits)
                10, 10, 10, // round 2 attacker: 3 hits -> kills both damaged dreads, 1 discarded
                1, 1); // round 2 defender: both dreads still alive, both miss

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void nonEuclideanLeaksHitsBeyondItsSustains() {
        // 3 hits against 1 fresh sustainer: 1 sustain is spent (cancelling 2 hits) and 1 hit
        // leaks through, killing the cheapest unit — the fighter.
        List<SimUnit> attacker = List.of(ship(3, 3, false, 12));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5), ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 10, // round 1 attacker: 3 hits -> dread sustains (eats 2), fighter dies
                1, 1, // round 1 defender: fighter and dread miss
                10, 1, 1, // round 2 attacker: 1 hit -> kills the damaged dread
                1); // round 2 defender: only the dread is left

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void nonEuclideanAppliesToSpaceCannonAssignment() {
        // 2 Space Cannon hits against one fresh NES sustainer: a single sustain cancels both, so
        // the dreadnought enters round 1 damaged but alive. Without NES it would die during the
        // opener (sustain one hit, die to the other) and no combat dice would ever be rolled.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(scoAtDefender(new SimVolleyUnit(2, 6, -1)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // SCO: 2 hits -> one NES sustain cancels both
                10, // round 1 attacker: hit -> kills the damaged dread
                1); // round 1 defender: the dread is alive to miss

        CombatSimResult result =
                run(attacker, defender, volleys, SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Shields Holding / HitCancel (pre-sustain hit cancellation)
    // ------------------------------------------------------------------

    @Test
    void shieldsHoldingCancelsBeforeAnySustain() {
        // Round 1's 2 incoming hits are fully cancelled by the single Shields Holding copy with
        // ZERO sustains spent: the dreadnought still sustains in round 2 and dies only in round
        // 3. A cancel-after-sustain engine would end the battle in round 2 and leave dice.
        List<SimUnit> attacker = List.of(ship(2, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 1, // round 1: 2 attacker hits, both cancelled; defender misses
                10, 1, 1, // round 2: 1 hit -> the still-fresh dread sustains it
                10, 1, 1); // round 3: 1 hit -> the damaged dread dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.ShieldsHolding(1)), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void shieldsHoldingCopyWaitsWhenNoHitsRemain() {
        // Copy semantics: each copy is one play of capacity 2, spent in the first pass with a
        // hit still incoming. Round 1's single hit spends copy 1 (its second cancel is wasted);
        // copy 2 waits. Round 2's 3 hits spend copy 2 for 2 cancels and 1 hit leaks into a
        // sustain. A capacity-pooling engine would cancel all 3 in round 2 and desync the script.
        List<SimUnit> attacker = List.of(ship(3, 7, false, 3));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, 1, // round 1: 1 hit, cancelled by copy 1; defender misses
                10, 10, 10, 1, // round 2: 3 hits -> copy 2 cancels 2, the dread sustains 1
                10, 1, 1, 1); // round 3: 1 hit -> the damaged dread dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.ShieldsHolding(2)), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void hitCancelPlayCancelsItsBudgetBeforeSustain() {
        // HitCancel(1) — the Titans agent: exactly 1 of round 1's 2 hits is cancelled before
        // sustain, so the dreadnought sustains the other and dies to round 2's hit.
        List<SimUnit> attacker = List.of(ship(2, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, 1, // round 1: 2 hits -> 1 cancelled, 1 sustained
                10, 1, 1); // round 2: 1 hit -> the damaged dread dies

        CombatSimResult result =
                run(attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.HitCancel(1)), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void hitCancellationIsNeverSpentOnOpenerVolleys() {
        // Shields Holding is a combat-round card: the Space Cannon volley's 2 hits must reach
        // the dreadnought (sustain one, die to the other) with the copy unspent, ending the
        // battle before a single combat die. An engine that spent the copy on the volley would
        // keep the dread alive and run out of script in round 1.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(scoAtDefender(new SimVolleyUnit(2, 6, -1)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10); // SCO: 2 hits

        CombatSimResult result =
                run(attacker, defender, volleys, SimSideEffects.NONE, effects(new SimEffect.ShieldsHolding(1)), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining()); // no combat round was rolled
    }

    // ------------------------------------------------------------------
    // Direct Hit
    // ------------------------------------------------------------------

    @Test
    void directHitDestroysTheSustainerAfterItSustains() {
        // The dreadnought sustains round 1's hit and is then destroyed by the Direct Hit charge:
        // the battle ends in round 1. Without Direct Hit it would survive damaged and the script
        // would desync.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 1); // attacker hits, dread misses

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitTargetsTheHighestCostSustainedUnit() {
        // Both defenders sustain in round 1; the single charge must destroy the flagship (cost
        // 8), not the dreadnought (cost 4) — proven by the defender rolling only the
        // dreadnought's 1 die in round 2 instead of the flagship's 2.
        List<SimUnit> attacker = List.of(ship(2, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(2, 7, true, 8));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 10, // round 1 attacker: 2 hits -> flagship and dread both sustain
                1, 1, 1, // round 1 defender: dread die, flagship dice; Direct Hit then kills the flagship
                10, 1, // round 2 attacker: 1 hit -> kills the damaged dread
                1); // round 2 defender: only the dread's single die remains

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitImmuneUnitSustainsAndSurvives() {
        // The DIRECT_HIT_IMMUNE dreadnought sustains round 1's hit and cannot be destroyed by
        // the charge: it lives to roll (and die normally) in round 2.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(taggedShip(1, 5, true, 4, SimUnitTags.DIRECT_HIT_IMMUNE));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1: hit sustained; Direct Hit finds no vulnerable target
                10, 1); // round 2: hit kills the damaged dread, which was alive to miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitChargesExhaust() {
        // Round 1: the first dread sustains and the single charge destroys it. Round 2: with no
        // charges left, the second dread sustains and SURVIVES — charge exhaustion is what lets
        // it live into round 3.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, // round 1: hit -> first dread sustains, Direct Hit destroys it
                10, 1, // round 2: hit -> second dread sustains, no charge remains
                10, 1); // round 3: hit -> the damaged second dread dies

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitChainsIntoTheWipe() {
        // The Yin flagship sustains and is destroyed by Direct Hit — a death through the funnel,
        // so the wipe fires: the defender's escort AND the attacker die with it. Draw.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender =
                List.of(taggedShip(2, 9, true, 8, SimUnitTags.WIPES_SIDES_ON_DEATH), ship(1, 7, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, // round 1 attacker: hit -> the flagship sustains, Direct Hit destroys it
                1, 1, 1); // round 1 defender: flagship and escort miss

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void directHitAppliesToSpaceCannonSustains() {
        // A ship sustaining Space Cannon fire can be Direct Hit: the dreadnought sustains the
        // opener hit and the charge destroys it before round 1 — no combat dice at all.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        List<SimVolley> volleys = List.of(scoAtDefender(new SimVolleyUnit(1, 6, -1)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10); // SCO hit -> sustain -> Direct Hit

        CombatSimResult result =
                run(attacker, defender, volleys, effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining()); // no combat round was rolled
    }

    // ------------------------------------------------------------------
    // Sustain policies under Direct Hit
    // ------------------------------------------------------------------

    @Test
    void avoidPolicySkipsVulnerableSustainsWhileChargesRemain() {
        // AVOID_DIRECT_HIT with an opposing charge outstanding: the vulnerable dreadnought does
        // not sustain, so round 1's single hit kills it outright (and the charge is never fed).
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 1); // hit; the dread dies unsustained

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), avoiding(), rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining()); // the battle ended in round 1
    }

    @Test
    void avoidPolicySustainsNormallyWithoutOpposingCharges() {
        // The policy is conditional, not a flat never-sustain: with no opposing Direct Hit in
        // the model (charges zero from the start — the same state charge exhaustion reaches),
        // AVOID_DIRECT_HIT sustains exactly like the default policy.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, // round 1: hit -> the dread sustains as normal
                10, 1); // round 2: hit -> the damaged dread dies

        CombatSimResult result = run(attacker, defender, List.of(), SimSideEffects.NONE, avoiding(), rng);

        assertEquals(1, result.attackerWins());
        assertEquals(0, rng.remaining());
    }

    @Test
    void riskPolicySpendsImmuneSustainersFirstUnderCharges() {
        // While a charge is outstanding, the immune dreadnought (cost 4) sustains BEFORE the
        // vulnerable flagship (cost 8), despite the plain order being highest-cost-first — so
        // round 1 feeds the charge nothing. In round 2 the flagship must sustain and is Direct
        // Hit. Round 3's single defender die pins the whole sequence.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(2, 7, true, 8), taggedShip(1, 5, true, 4, SimUnitTags.DIRECT_HIT_IMMUNE));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                10, 1, 1, 1, // round 1: hit -> the immune dread sustains it; charge unspent
                10, 1, 1, 1, // round 2: hit -> the flagship sustains and is Direct Hit
                10, 1); // round 3: hit kills the damaged dread (the only defender left)

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }
}
