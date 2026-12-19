package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Property/metamorphic tests (testing layer 3 of docs/combat-odds/DESIGN.md) — invariants that
 * must hold for any battle, covering ground where no exact oracle exists.
 *
 * <p>Statistical tolerances are derived from binomial standard error at 5 sigma with fixed
 * seeds (deterministic suite, no retries):
 *
 * <ul>
 *   <li>Difference of two independent runs of n iterations: sd = sqrt(v1/n + v2/n) &lt;=
 *       sqrt(0.5/n) since each binomial variance v &lt;= 1/4, so tolerance = 5*sqrt(0.5/n).
 *   <li>Attacker-vs-defender win rates within one run are multinomial: Var(pA_hat - pD_hat) =
 *       (pA + pD - (pA - pD)^2)/n &lt;= 1/n, so tolerance = 5/sqrt(n).
 * </ul>
 */
class CombatSimulatorPropertyTest {

    private static final int ITERATIONS = 100_000;
    /** 5 sigma on the difference of two independent binomial estimates (variance bound 1/4 each). */
    private static final double INDEPENDENT_DIFF_TOLERANCE = 5.0 * Math.sqrt(0.5 / ITERATIONS);
    /** 5 sigma on the difference of two outcome shares within one multinomial run (variance bound 1/n). */
    private static final double WITHIN_RUN_DIFF_TOLERANCE = 5.0 / Math.sqrt(ITERATIONS);

    private static final SimUnit FIGHTER = new SimUnit(1, 9, false, 0.5);
    private static final SimUnit CRUISER = new SimUnit(1, 7, false, 2);
    private static final SimUnit DREADNOUGHT = new SimUnit(1, 5, true, 4);
    private static final SimUnit WAR_SUN = new SimUnit(3, 3, true, 12);
    /** A fighter with its target-class flags set, so opener volleys can actually target it. */
    private static final SimUnit TRUE_FIGHTER = new SimUnit(1, 9, false, false, true, true, 0.5);

    private static CombatSimResult run(List<SimUnit> attacker, List<SimUnit> defender, long seed) {
        return CombatSimulator.simulate(attacker, defender, ITERATIONS, new SplittableRandom(seed));
    }

    private static CombatSimResult runWithVolleys(
            List<SimUnit> attacker, List<SimUnit> defender, List<SimVolley> volleys, long seed) {
        return CombatSimulator.simulate(attacker, defender, volleys, ITERATIONS, new SplittableRandom(seed));
    }

    /** A SPACE CANNON volley of {@code dice} unbound dice hitting on 6. */
    private static SimVolley unboundSco(boolean targetsAttacker, int dice) {
        List<SimVolleyUnit> shooters = new ArrayList<>();
        for (int i = 0; i < dice; i++) {
            shooters.add(new SimVolleyUnit(1, 6, -1));
        }
        return new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE, targetsAttacker, SimAssignmentPolicy.SPACE_CANNON_SHIPS, shooters);
    }

    @Test
    void addingAUnitNeverLowersThatSidesWinProbability() {
        List<SimUnit> baseAttacker = List.of(CRUISER, CRUISER);
        List<SimUnit> defender = List.of(DREADNOUGHT, FIGHTER);
        double baseWin = run(baseAttacker, defender, 11L).attackerWinProbability();

        for (SimUnit extra : List.of(FIGHTER, CRUISER, DREADNOUGHT, WAR_SUN)) {
            List<SimUnit> biggerAttacker = new ArrayList<>(baseAttacker);
            biggerAttacker.add(extra);
            double biggerWin = run(biggerAttacker, defender, 12L).attackerWinProbability();
            assertTrue(
                    biggerWin >= baseWin - INDEPENDENT_DIFF_TOLERANCE,
                    "adding " + extra + " lowered attacker win rate: " + baseWin + " -> " + biggerWin);
        }

        // Same property for the defender's side.
        double baseDefenderWin = run(baseAttacker, defender, 13L).defenderWinProbability();
        List<SimUnit> biggerDefender = new ArrayList<>(defender);
        biggerDefender.add(CRUISER);
        double biggerDefenderWin = run(baseAttacker, biggerDefender, 14L).defenderWinProbability();
        assertTrue(
                biggerDefenderWin >= baseDefenderWin - INDEPENDENT_DIFF_TOLERANCE,
                "adding a cruiser lowered defender win rate: " + baseDefenderWin + " -> " + biggerDefenderWin);
    }

    @Test
    void improvingAHitValueNeverLowersThatSidesWinProbability() {
        List<SimUnit> defender = List.of(DREADNOUGHT, FIGHTER);
        double previousWin = -1;
        for (int hitsOn = 9; hitsOn >= 3; hitsOn -= 2) {
            List<SimUnit> attacker = List.of(new SimUnit(1, hitsOn, false, 2), CRUISER);
            double win = run(attacker, defender, 20L + hitsOn).attackerWinProbability();
            assertTrue(
                    win >= previousWin - INDEPENDENT_DIFF_TOLERANCE,
                    "improving hitsOn to " + hitsOn + " lowered attacker win rate: " + previousWin + " -> " + win);
            previousWin = win;
        }
    }

    @Test
    void roundOneBonusNeverLowersThatSidesWinProbability() {
        // A declared ONE_ROUND +1 (first-round threshold one better, steady unchanged) can only
        // help the side rolling it.
        List<SimUnit> defender = List.of(DREADNOUGHT, FIGHTER);
        List<SimUnit> plainAttacker = List.of(CRUISER, CRUISER);
        List<SimUnit> boostedAttacker = List.of(
                new SimUnit(1, 7, 6, false, false, false, true, 2), new SimUnit(1, 7, 6, false, false, false, true, 2));

        double plainWin = run(plainAttacker, defender, 111L).attackerWinProbability();
        double boostedWin = run(boostedAttacker, defender, 112L).attackerWinProbability();
        assertTrue(
                boostedWin >= plainWin - INDEPENDENT_DIFF_TOLERANCE,
                "a round-1 +1 lowered attacker win rate: " + plainWin + " -> " + boostedWin);
    }

    @Test
    void roundOneModifierIsSandwichedBetweenNoModifierAndAllRoundsModifier() {
        // Flake-free sandwich via the exact solver: a modifier applied only in round 1 must be
        // worth at least nothing and at most the same modifier applied in every round.
        List<SimUnit> defender = List.of(new SimUnit(2, 7, true, 8), new SimUnit(1, 9, false, 0.5));
        List<SimUnit> plain = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2));
        List<SimUnit> roundOneBoosted = List.of(
                new SimUnit(1, 5, 4, true, false, false, true, 4), new SimUnit(1, 7, 6, false, false, false, true, 2));
        List<SimUnit> alwaysBoosted = List.of(new SimUnit(1, 4, true, 4), new SimUnit(1, 6, false, 2));

        double plainWin = ExactCombatSolver.solve(plain, defender).attackerWinProbability();
        double roundOneWin = ExactCombatSolver.solve(roundOneBoosted, defender).attackerWinProbability();
        double alwaysWin = ExactCombatSolver.solve(alwaysBoosted, defender).attackerWinProbability();

        assertTrue(
                plainWin <= roundOneWin + 1e-12,
                "round-1 boost worth less than nothing: " + plainWin + " vs " + roundOneWin);
        assertTrue(
                roundOneWin <= alwaysWin + 1e-12,
                "round-1 boost worth more than the all-rounds boost: " + roundOneWin + " vs " + alwaysWin);
        // And it is strictly inside the sandwich for this battle (the modifier matters).
        assertTrue(
                plainWin < roundOneWin && roundOneWin < alwaysWin,
                "expected a strict sandwich, got " + plainWin + " <= " + roundOneWin + " <= " + alwaysWin);
    }

    @Test
    void mirrorFleetsHaveEqualWinRates() {
        List<List<SimUnit>> mirrors = List.of(
                List.of(DREADNOUGHT, CRUISER, FIGHTER, FIGHTER), List.of(WAR_SUN, FIGHTER), List.of(FIGHTER, FIGHTER));
        long seed = 31L;
        for (List<SimUnit> fleet : mirrors) {
            CombatSimResult result = run(fleet, fleet, seed++);
            assertEquals(
                    result.attackerWinProbability(),
                    result.defenderWinProbability(),
                    WITHIN_RUN_DIFF_TOLERANCE,
                    "mirror battle should be fair for fleet " + fleet);
        }
    }

    @Test
    void outcomeProbabilitiesSumToOne() {
        CombatSimResult result = run(List.of(DREADNOUGHT, FIGHTER), List.of(CRUISER, CRUISER), 41L);

        // Counts conserve iterations exactly...
        assertEquals(ITERATIONS, result.attackerWins() + result.defenderWins() + result.draws());
        // ...and the derived probabilities sum to 1 (up to double rounding of the three divisions).
        double sum = result.attackerWinProbability() + result.defenderWinProbability() + result.drawProbability();
        assertEquals(1.0, sum, 1e-12);
    }

    @Test
    void survivorDistributionsAreConsistentWithWinCounts() {
        List<SimUnit> attacker = List.of(DREADNOUGHT, CRUISER, FIGHTER);
        List<SimUnit> defender = List.of(WAR_SUN, FIGHTER);
        CombatSimResult result = run(attacker, defender, 51L);

        int[] atkSurvivors = result.attackerSurvivorCounts();
        int[] defSurvivors = result.defenderSurvivorCounts();
        assertEquals(attacker.size() + 1, atkSurvivors.length);
        assertEquals(defender.size() + 1, defSurvivors.length);

        // Every unit here can hit, so no stalemates: a side has survivors iff it won.
        assertEquals(result.attackerWins(), sumFromOne(atkSurvivors), "attacker survives iff attacker wins");
        assertEquals(result.defenderWins() + result.draws(), atkSurvivors[0]);
        assertEquals(result.defenderWins(), sumFromOne(defSurvivors), "defender survives iff defender wins");
        assertEquals(result.attackerWins() + result.draws(), defSurvivors[0]);
        assertEquals(ITERATIONS, sumFromOne(atkSurvivors) + atkSurvivors[0]);
        assertEquals(ITERATIONS, sumFromOne(defSurvivors) + defSurvivors[0]);
    }

    @Test
    void addingDefenderScoDiceNeverRaisesAttackerWinProbability() {
        List<SimUnit> attacker = List.of(CRUISER, CRUISER, DREADNOUGHT);
        List<SimUnit> defender = List.of(DREADNOUGHT, TRUE_FIGHTER);

        double previousWin = Double.MAX_VALUE;
        for (int scoDice : new int[] {0, 2, 4}) {
            List<SimVolley> volleys = scoDice == 0 ? List.of() : List.of(unboundSco(true, scoDice));
            double win =
                    runWithVolleys(attacker, defender, volleys, 61L + scoDice).attackerWinProbability();
            assertTrue(
                    win <= previousWin + INDEPENDENT_DIFF_TOLERANCE,
                    scoDice + " defender SPACE CANNON dice raised attacker win rate: " + previousWin + " -> " + win);
            previousWin = win;
        }
    }

    @Test
    void thirdPartyPdsVolleyNeverRaisesAttackerWinProbability() {
        List<SimUnit> attacker = List.of(CRUISER, DREADNOUGHT, TRUE_FIGHTER);
        List<SimUnit> defender = List.of(DREADNOUGHT, CRUISER);
        List<SimVolley> withoutThirdParty = List.of(unboundSco(true, 2));
        List<SimVolley> withThirdParty = List.of(unboundSco(true, 2), unboundSco(true, 2));

        double withoutWin =
                runWithVolleys(attacker, defender, withoutThirdParty, 71L).attackerWinProbability();
        double withWin = runWithVolleys(attacker, defender, withThirdParty, 72L).attackerWinProbability();
        assertTrue(
                withWin <= withoutWin + INDEPENDENT_DIFF_TOLERANCE,
                "a third-party PDS volley raised attacker win rate: " + withoutWin + " -> " + withWin);
    }

    @Test
    void afbAgainstAFighterlessFleetIsAnExactNoOp() {
        List<SimUnit> attacker = List.of(CRUISER, DREADNOUGHT);
        // Default-flag units are fighter=false, so this fleet offers AFB no legal target.
        List<SimUnit> defender = List.of(CRUISER, CRUISER);
        SimVolley afb = new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE,
                false,
                SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                List.of(new SimVolleyUnit(2, 6, -1), new SimVolleyUnit(2, 6, 0)));

        ExactCombatSolver.ExactResult withAfb = ExactOpenerSolver.solve(attacker, defender, List.of(afb));
        ExactCombatSolver.ExactResult plain = ExactCombatSolver.solve(attacker, defender);

        assertEquals(plain.attackerWinProbability(), withAfb.attackerWinProbability(), 1e-12);
        assertEquals(plain.defenderWinProbability(), withAfb.defenderWinProbability(), 1e-12);
        assertEquals(plain.drawProbability(), withAfb.drawProbability(), 1e-12);
        double[] plainAtk = plain.attackerSurvivorDistribution();
        double[] afbAtk = withAfb.attackerSurvivorDistribution();
        double[] plainDef = plain.defenderSurvivorDistribution();
        double[] afbDef = withAfb.defenderSurvivorDistribution();
        for (int k = 0; k < plainAtk.length; k++) {
            assertEquals(plainAtk[k], afbAtk[k], 1e-12, "attacker survivors=" + k);
        }
        for (int k = 0; k < plainDef.length; k++) {
            assertEquals(plainDef[k], afbDef[k], 1e-12, "defender survivors=" + k);
        }
    }

    @Test
    void mirroredFleetsWithMirroredVolleysHaveSymmetricWinRates() {
        List<SimUnit> fleet = List.of(DREADNOUGHT, CRUISER, TRUE_FIGHTER, TRUE_FIGHTER);
        // Every volley targeting one side has an identical twin targeting the other; the bound
        // AFB shooters point at the same unit index (the cruiser) on either side.
        List<SimVolley> volleys = List.of(
                unboundSco(true, 2),
                unboundSco(false, 2),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        true,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 6, 1))),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 6, 1))));

        CombatSimResult result = runWithVolleys(fleet, fleet, volleys, 81L);
        assertEquals(
                result.attackerWinProbability(),
                result.defenderWinProbability(),
                WITHIN_RUN_DIFF_TOLERANCE,
                "a fully mirrored battle with mirrored volleys should be fair");
    }

    @Test
    void outcomeAndSurvivorInvariantsHoldWithVolleys() {
        List<SimUnit> attacker = List.of(DREADNOUGHT, CRUISER, TRUE_FIGHTER);
        List<SimUnit> defender = List.of(WAR_SUN, TRUE_FIGHTER);
        List<SimVolley> volleys = List.of(
                unboundSco(true, 3),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 6, -1))));
        CombatSimResult result = runWithVolleys(attacker, defender, volleys, 91L);

        assertEquals(ITERATIONS, result.attackerWins() + result.defenderWins() + result.draws());
        double sum = result.attackerWinProbability() + result.defenderWinProbability() + result.drawProbability();
        assertEquals(1.0, sum, 1e-12);

        // Every unit can hit, so no stalemates: a side has survivors iff it won — including
        // iterations decided by the openers alone (a mutual opener wipe is a 0-survivor draw).
        int[] atkSurvivors = result.attackerSurvivorCounts();
        int[] defSurvivors = result.defenderSurvivorCounts();
        assertEquals(attacker.size() + 1, atkSurvivors.length);
        assertEquals(defender.size() + 1, defSurvivors.length);
        assertEquals(result.attackerWins(), sumFromOne(atkSurvivors), "attacker survives iff attacker wins");
        assertEquals(result.defenderWins() + result.draws(), atkSurvivors[0]);
        assertEquals(result.defenderWins(), sumFromOne(defSurvivors), "defender survives iff defender wins");
        assertEquals(result.attackerWins() + result.draws(), defSurvivors[0]);
    }

    @Test
    void targetClassFlagsDoNotChangePlainCombatResults() {
        // fighter/ship flags only steer opener-volley hit assignment; a no-volley battle with the
        // same seed must be bit-identical across all legal flag permutations.
        boolean[][] flagPermutations = {
            {false, true}, // compat default: non-fighter ship
            {true, true}, // real fighter
            {false, false} // neither (e.g. ground forces pulled into space combat)
        };
        CombatSimResult baseline = null;
        for (boolean[] flags : flagPermutations) {
            List<SimUnit> attacker = List.of(
                    new SimUnit(1, 9, false, false, flags[0], flags[1], 0.5),
                    new SimUnit(1, 7, false, false, flags[0], flags[1], 2),
                    new SimUnit(1, 5, true, false, flags[0], flags[1], 4));
            List<SimUnit> defender = List.of(
                    new SimUnit(3, 3, true, false, flags[0], flags[1], 12),
                    new SimUnit(1, 9, false, false, flags[0], flags[1], 0.5));
            CombatSimResult result = run(attacker, defender, 101L);
            if (baseline == null) {
                baseline = result;
                continue;
            }
            assertEquals(baseline.attackerWins(), result.attackerWins());
            assertEquals(baseline.defenderWins(), result.defenderWins());
            assertEquals(baseline.draws(), result.draws());
            assertArrayEquals(baseline.attackerSurvivorCounts(), result.attackerSurvivorCounts());
            assertArrayEquals(baseline.defenderSurvivorCounts(), result.defenderSurvivorCounts());
        }
    }

    private static int sumFromOne(int[] survivorCounts) {
        int total = 0;
        for (int k = 1; k < survivorCounts.length; k++) {
            total += survivorCounts[k];
        }
        return total;
    }
}
