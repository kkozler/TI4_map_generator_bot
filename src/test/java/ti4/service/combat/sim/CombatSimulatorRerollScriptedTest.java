package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Scripted-dice tests for the Milestone 7 reroll family: {@link SimEffect.SelfReroll} (Munitions
 * Reserves, Fire Team), {@link SimEffect.WarFunding}, and miss-rerolling volleys
 * ({@link SimVolley#rerollMisses()}, the Jol-Nar commander family). Conventions follow
 * {@link CombatSimulatorRoundFlowScriptedTest}: every test asserts exact end states and full
 * script consumption, which pins the RNG contract — the round micro-order (attacker primary,
 * defender primary, attacker War Funding forced re-pass, defender War Funding, attacker
 * self-miss-rerolls, defender self-miss-rerolls), the strict War Funding decision rule, the
 * per-die once-per-round reroll cap, and the inline per-shooter volley reroll consumption — and
 * every battle runs through the public {@code simulate} overload, exercising the
 * {@code hasHookContent} dispatch (including the new volley term: a plain-phase volley with
 * {@code rerollMisses} and no other hook content must force the hooked loop by itself).
 */
class CombatSimulatorRerollScriptedTest {

    private static SimUnit ship(int dice, int hitsOn, boolean sustain, double cost) {
        return new SimUnit(dice, hitsOn, sustain, cost);
    }

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
    }

    private static SimUnit infantry(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, false, false, cost);
    }

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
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
    // Round micro-order: primary A -> primary D -> WF forced re-pass -> self-rerolls A -> D
    // ------------------------------------------------------------------

    @Test
    void rerollMicroOrderWithWarFundingRepassAndBothRerollPasses() {
        // Attacker (War Funding): cruiser (1 die on 7) + destroyer (2 dice on 9).
        // Defender (SelfReroll(1)): three destroyers (1 die on 9 each; pool expectation x10 = 6).
        // The scripted stream pins the full micro-order — each block's faces only make sense at
        // its thresholds, so any reordering, a misses-only re-pass, or an added (rather than
        // replaced) re-pass total desyncs the script or flips the outcome.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(2, 9, false, 1));
        List<SimUnit> defender = List.of(ship(1, 9, false, 1), ship(1, 9, false, 1), ship(1, 9, false, 1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                6, 9, 3, // A primary: cruiser misses; destroyer hits once, misses once -> 1 hit
                9, 2, 2, // D primary: 1 hit -> 10*1 > 6, realized strictly beat expectation
                9, 1, 1, // WF forced re-pass, ALL 3 defender dice: replaces the total with 1 hit
                7, 9, // A self slot (WF own misses): cruiser reroll hits, destroyer reroll hits -> 3
                2, 2); // D self slot (SelfReroll): the re-pass's 2 fresh misses reroll, both miss
        // Assignment: 1 hit at the attacker kills the destroyer (cheapest); 3 hits wipe the
        // defender. An added-not-replaced re-pass would deal 2 hits and wipe the attacker too.

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.WarFunding()),
                new SimSideEffects(List.of(new SimEffect.SelfReroll(1)), SustainPolicy.RISK_DIRECT_HIT),
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void selfRerollPassRunsInInputOrderOnePerCurrentMiss() {
        // Two attacker units at very different thresholds (hits on 3 vs hits on 9), both able to
        // hit only in round 1, so the battle is exactly one round and the defender's survivor
        // count reads off the attacker's hit total. Reroll faces [9, 3] in input order give
        // hit + miss (1 hit); a reversed pass would give hit + hit and wipe the defender.
        List<SimUnit> attacker = List.of(
                new SimUnit(1, 11, 3, false, false, false, true, 1),
                new SimUnit(1, 11, 9, false, false, false, true, 1));
        List<SimUnit> defender = List.of(new SimUnit(0, 11, false, 1), new SimUnit(0, 11, false, 1));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                2, 2, // round 1 attacker primary: both units miss
                9, 3); // self-reroll pass, input order: unit 0 hits (9 >= 3), unit 1 misses (3 < 9)

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                new SimSideEffects(List.of(new SimEffect.SelfReroll(1)), SustainPolicy.RISK_DIRECT_HIT),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.draws(), "one-round battle ends as the stalemate draw");
        assertArrayEquals(new int[] {0, 1, 0}, result.defenderSurvivorCounts());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // War Funding decision boundary (strict inequality)
    // ------------------------------------------------------------------

    @Test
    void warFundingDoesNotRepassWhenRealizedHitsEqualExpectationButStillRerollsOwnMisses() {
        // Defender pool: 2 dice hitting on 6 -> expectation x10 = 10. One realized hit gives
        // 10*1 = 10, NOT strictly above, so no forced re-pass — a non-strict comparison would
        // consume 2 extra dice and exhaust the script. The attacker's own-miss reroll fires
        // regardless of the re-pass decision.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(2, 6, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                7, 3, // A primary: hit, miss
                6, 5, // D primary: hit, miss -> exactly expectation -> no re-pass
                7); // A own-miss reroll fires anyway: the miss rerolls and hits -> 2 total

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.WarFunding()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void warFundingRepassesWhenRealizedHitsAreOneAboveExpectation() {
        // Same pools; two realized defender hits give 10*2 = 20 > 10 -> the full 2-die pool is
        // re-passed and its total REPLACES the realized 2 (here with 0), so the attacker takes
        // no hits at all.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(2, 6, false, 2));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                7, 3, // A primary: hit, miss
                6, 6, // D primary: 2 hits -> strictly above expectation
                1, 1, // WF forced re-pass: both dice miss -> defender total replaced with 0
                3); // A own-miss reroll: misses -> attacker total stays 1

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.WarFunding()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void warFundingExpectationUsesTheFirstRoundThresholds() {
        // Morale-Boost-style defender: 2 dice on 9 steady but on 6 in round 1. The round-1
        // expectation x10 is 10 (not the steady 4), so one realized hit is NOT strictly above
        // and no re-pass happens — an implementation summing steady thresholds would re-pass
        // (10 > 4) and desync the script.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(2, 9, 6, false, false, false, true, 3));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, 3, // A primary: both miss
                7, 2, // D primary at the round-1 threshold: hit (7 >= 6), miss -> 1 hit
                7, 3); // A own-miss rerolls: hit, miss -> 1 hit

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.WarFunding()), SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void warFundingForcedRepassRollsAtTheFirstRoundThresholds() {
        // Same Morale-Boost-style defender, now realizing 2 hits (20 > 10 -> re-pass). The
        // re-pass rolls at the round's ACTIVE thresholds: its face 7 hits at the round-1
        // threshold of 6 (it would miss at the steady 9), killing one cruiser, and the battle
        // ends as a mutual-kill draw in round 2 — a steady-threshold re-pass would score 0 and
        // produce an attacker win instead. War Funding stays silent in round 2 (round 1 only).
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(2, 9, 6, false, false, false, true, 3));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, 3, // round 1 A primary: both miss
                7, 7, // round 1 D primary: 2 hits -> strictly above expectation
                7, 1, // WF forced re-pass at round-1 thresholds: hit, miss -> replaced with 1
                3, 3, // A own-miss rerolls: both miss -> 0 hits; one cruiser dies
                7, // round 2 A: the surviving cruiser hits
                9, 1); // round 2 D at steady thresholds: hit (9 >= 9), miss -> mutual kill

        CombatSimResult result =
                run(attacker, defender, List.of(), effects(new SimEffect.WarFunding()), SimSideEffects.NONE, rng);

        assertEquals(1, result.draws());
        assertArrayEquals(new int[] {1, 0, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // War Funding + SelfReroll dedupe, SelfReroll budget
    // ------------------------------------------------------------------

    @Test
    void warFundingAndSelfRerollTogetherRerollRoundOneMissesExactlyOnce() {
        // The attacker holds both War Funding and SelfReroll(2): its round-1 misses reroll in
        // ONE pass (a second pass would consume extra dice and desync), and SelfReroll's
        // round 2 still rerolls.
        List<SimUnit> attacker = List.of(ship(2, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 7, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, 3, // round 1 A primary: both miss
                1, // round 1 D primary: miss (0 hits -> WF never re-passes)
                7, 1, // round 1: the single combined reroll pass -> 1 hit, defender sustains
                3, 1, // round 2 A primary: both miss
                1, // round 2 D primary: miss
                7, 3); // round 2 SelfReroll pass: 1 hit -> the damaged defender dies

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                new SimSideEffects(
                        List.of(new SimEffect.WarFunding(), new SimEffect.SelfReroll(2)),
                        SustainPolicy.RISK_DIRECT_HIT),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void selfRerollBudgetCoversRoundsOneThroughNAndStopsAfter() {
        // SelfReroll(1): round 1 rerolls the attacker's miss, round 2 does not — a leaked
        // round-2 reroll would consume an extra die and exhaust the script.
        List<SimUnit> attacker = List.of(ship(2, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 9, true, 4));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, 7, // round 1 A primary: miss, hit
                1, // round 1 D primary: miss
                3, // round 1 SelfReroll pass: the one miss rerolls and misses; defender sustains
                7, 3, // round 2 A primary: hit, miss -> NO reroll pass; the damaged defender dies
                1); // round 2 D primary: miss

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                new SimSideEffects(List.of(new SimEffect.SelfReroll(1)), SustainPolicy.RISK_DIRECT_HIT),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void fireTeamGroundCombatMachineryIsSelfRerollOfOneRound() {
        // Fire Team's engine machinery is SelfReroll(1) over ground units (non-ships): the
        // attacker's infantry misses reroll in round 1 exactly like ships' would.
        List<SimUnit> attacker = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        List<SimUnit> defender = List.of(infantry(1, 8, 0.5), infantry(1, 8, 0.5));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, 8, // round 1 A primary: miss, hit
                2, 2, // round 1 D primary: both miss
                8); // A SelfReroll pass: the miss rerolls and hits -> 2 hits wipe the defender

        CombatSimResult result = run(
                attacker,
                defender,
                List.of(),
                new SimSideEffects(List.of(new SimEffect.SelfReroll(1)), SustainPolicy.RISK_DIRECT_HIT),
                SimSideEffects.NONE,
                rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    // ------------------------------------------------------------------
    // Miss-rerolling volleys (Jol-Nar commander family)
    // ------------------------------------------------------------------

    @Test
    void volleyMissRerollsAreConsumedInlinePerShooter() {
        // AFB volley with two bound shooters at different thresholds (on 9 and on 6),
        // rerollMisses set and no declared effects — the volley flag alone must force the
        // hooked loop. Shooter 0's miss rerolls BEFORE shooter 1's primary die: with this
        // script the inline order scores 2 volley hits, while a batched
        // all-primaries-then-all-rerolls order would land face 6 on shooter 1's threshold for
        // 3 hits, wipe the fighters early, and leave dice unconsumed.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 9, false, 1));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5), fighter(1, 9, 0.5), fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE,
                false,
                SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                List.of(new SimVolleyUnit(2, 9, 0), new SimVolleyUnit(1, 6, 1)),
                true));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                9, 3, // AFB shooter 0 primary: hit, miss
                6, // shooter 0's inline miss reroll: 6 < 9 -> miss
                9, // AFB shooter 1 primary: hit (no miss, no reroll) -> 2 hits, 2 fighters die
                9, 1, // round 1 A: hit, miss -> the last fighter dies
                5); // round 1 D: the surviving fighter misses

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void volleyShooterBoundToADeadUnitRollsNoPrimaryDiceAndNoRerolls() {
        // Space Cannon kills the attacker's destroyer before Anti-Fighter Barrage; the AFB
        // shooter bound to it is silenced entirely — neither its 2 primary dice nor any
        // rerolls are consumed.
        List<SimUnit> attacker = List.of(ship(1, 9, false, 1), ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        true,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyUnit(1, 6, -1))),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 9, 0)),
                        true));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                8, // SCO: hit -> the destroyer (cheapest attacker ship) dies; AFB rolls nothing
                7, // round 1 A: the cruiser hits -> the fighter dies
                1); // round 1 D: the fighter misses

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1, 0}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }

    @Test
    void startOfCombatVolleyWithMissRerollsConsumesInlineInTheBlock() {
        // A START_OF_COMBAT volley (COMBAT_ALL assignment) with rerollMisses: shooter 0's miss
        // rerolls inline inside the start-of-combat block, before shooter 1 rolls; the volley's
        // 2 hits then run the standard sustain-capable assignment (dreadnought sustains, the
        // fighter dies) before round 1.
        List<SimUnit> attacker = List.of(ship(1, 7, false, 2));
        List<SimUnit> defender = List.of(ship(1, 5, true, 4), fighter(1, 9, 0.5));
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.START_OF_COMBAT,
                false,
                SimAssignmentPolicy.COMBAT_ALL,
                List.of(new SimVolleyUnit(1, 7, -1), new SimVolleyUnit(1, 9, -1)),
                true));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(
                3, // SOC shooter 0 primary: miss
                7, // shooter 0's inline reroll: hit
                9, // SOC shooter 1 primary: hit -> 2 hits: dreadnought sustains, fighter dies
                7, // round 1 A: hit -> the damaged dreadnought dies
                1); // round 1 D: the dreadnought misses

        CombatSimResult result = run(attacker, defender, volleys, SimSideEffects.NONE, SimSideEffects.NONE, rng);

        assertEquals(1, result.attackerWins());
        assertArrayEquals(new int[] {0, 1}, result.attackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0, 0}, result.defenderSurvivorCounts());
        assertEquals(0, rng.remaining());
    }
}
