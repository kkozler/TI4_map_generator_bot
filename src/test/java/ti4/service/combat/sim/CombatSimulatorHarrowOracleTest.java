package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Closed-form oracle for the recurring {@link SimPhase#END_OF_GROUND_ROUND} volley (Harrow): the
 * per-round transition of a Harrow battle is not an opener composition — the volley re-rolls at
 * the end of EVERY round, after the round's assignment and before repairs, only while both sides
 * still stand — so {@link ExactOpenerSolver} deliberately rejects the phase and this suite
 * derives the exact outcome distribution independently as a small absorbing Markov chain
 * (chosen over scripted-dice exactness because it validates the STATIONARY recurrence — that the
 * same volley distribution really applies at every round's end — not just one scripted
 * trajectory; the per-round dice positions are already pinned by the milestone-8 scripted
 * suites).
 *
 * <p>Model, mirroring the engine contract exactly: each round both sides roll simultaneously and
 * hits are assigned (no sustain in these duels — every unit is plain infantry); if afterwards
 * both sides still stand, the Harrow volley rolls once and its hits kill defenders under
 * GROUND_ALL; the battle ends the moment a side is empty, both sides emptied by the same
 * assignment being a draw. The absorbing probabilities follow by iterating the transition to
 * numerical extinction (geometric convergence; the residual is asserted below 1e-12), and the
 * Monte Carlo run must match every outcome and survivor bin within the Bernstein 5-sigma
 * tolerance of {@link CombatSimulatorExactAgreementTest}.
 */
class CombatSimulatorHarrowOracleTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED = 0x4A_2205_11L;
    private static final int DP_ROUNDS = 4000;

    private static final double P_ATTACKER = 0.3; // infantry hitting on 8
    private static final double P_DEFENDER = 0.3; // infantry hitting on 8
    private static final double P_HARROW = 0.6; // one Harrow die hitting on 5

    private static SimUnit infantry() {
        return new SimUnit(1, 8, 8, false, false, false, false, 0.5, 0);
    }

    private static SimVolley harrowVolley() {
        return new SimVolley(
                SimPhase.END_OF_GROUND_ROUND,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyUnit(1, 5, -1)));
    }

    /**
     * 1v1 duel: renewal process with per-round outcomes draw = pa*pd, attacker win =
     * pa*(1-pd) + (1-pa)*(1-pd)*ph (a primary kill, or a both-miss round closed by Harrow),
     * defender win = (1-pa)*pd, continue = (1-pa)*(1-pd)*(1-ph); absorbing probabilities are
     * each divided by (1 - continue).
     */
    @Test
    void oneOnOneHarrowDuelMatchesTheClosedForm() {
        double pRoundDraw = P_ATTACKER * P_DEFENDER;
        double pRoundAttackerWin = P_ATTACKER * (1 - P_DEFENDER) + (1 - P_ATTACKER) * (1 - P_DEFENDER) * P_HARROW;
        double pRoundDefenderWin = (1 - P_ATTACKER) * P_DEFENDER;
        double pContinue = (1 - P_ATTACKER) * (1 - P_DEFENDER) * (1 - P_HARROW);
        double norm = 1.0 - pContinue;
        double exactAttackerWin = pRoundAttackerWin / norm;
        double exactDefenderWin = pRoundDefenderWin / norm;
        double exactDraw = pRoundDraw / norm;

        CombatSimResult mc = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                List.of(infantry()),
                List.of(infantry()),
                List.of(harrowVolley()),
                SimSideEffects.NONE,
                SimSideEffects.NONE,
                ITERATIONS,
                new SplittableRandom(SEED));

        List<String> failures = new ArrayList<>();
        check(failures, "attackerWin", exactAttackerWin, mc.attackerWinProbability());
        check(failures, "defenderWin", exactDefenderWin, mc.defenderWinProbability());
        check(failures, "draw", exactDraw, mc.drawProbability());
        check(failures, "atkSurvivors=1", exactAttackerWin, mc.attackerSurvivorDistribution()[1]);
        check(failures, "defSurvivors=1", exactDefenderWin, mc.defenderSurvivorDistribution()[1]);
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    /**
     * 1v2 duel (defender pair): a two-state absorbing chain. From state n (defender units n,
     * attacker 1), the attacker's hit kills one defender, k >= 1 defender hits kill the
     * attacker, and a round leaving both sides standing rolls Harrow for one more possible
     * defender kill — transitions derived case-by-case in {@link #runTwoDefenderDp()}, iterated
     * to numerical extinction. Pins the survivor split of the defender's wins (2 vs 1
     * survivors), which the renewal form of the 1v1 case cannot see.
     */
    @Test
    void oneOnTwoHarrowDuelMatchesTheAbsorbingChain() {
        TwoDefenderOutcome exact = runTwoDefenderDp();
        assertTrue(exact.residual() < 1e-12, "the DP must run to numerical extinction, residual " + exact.residual());

        CombatSimResult mc = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                List.of(infantry()),
                List.of(infantry(), infantry()),
                List.of(harrowVolley()),
                SimSideEffects.NONE,
                SimSideEffects.NONE,
                ITERATIONS,
                new SplittableRandom(SEED + 1));

        List<String> failures = new ArrayList<>();
        check(failures, "attackerWin", exact.attackerWin(), mc.attackerWinProbability());
        check(
                failures,
                "defenderWin",
                exact.defenderWinTwoSurvivors() + exact.defenderWinOneSurvivor(),
                mc.defenderWinProbability());
        check(failures, "draw", exact.draw(), mc.drawProbability());
        check(failures, "atkSurvivors=1", exact.attackerWin(), mc.attackerSurvivorDistribution()[1]);
        check(failures, "defSurvivors=2", exact.defenderWinTwoSurvivors(), mc.defenderSurvivorDistribution()[2]);
        check(failures, "defSurvivors=1", exact.defenderWinOneSurvivor(), mc.defenderSurvivorDistribution()[1]);
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    private record TwoDefenderOutcome(
            double attackerWin,
            double defenderWinTwoSurvivors,
            double defenderWinOneSurvivor,
            double draw,
            double residual) {}

    private static TwoDefenderOutcome runTwoDefenderDp() {
        double pa = P_ATTACKER;
        double pd = P_DEFENDER;
        double ph = P_HARROW;
        // Defender hit distributions: 2 dice in state 2, 1 die in state 1.
        double dTwoAtLeastOne = 1 - (1 - pd) * (1 - pd);

        double massS2 = 1.0;
        double massS1 = 0.0;
        double attackerWin = 0;
        double defenderWinTwo = 0;
        double defenderWinOne = 0;
        double draw = 0;

        for (int round = 0; round < DP_ROUNDS; round++) {
            double s2 = massS2;
            double s1 = massS1;
            massS2 = 0;
            massS1 = 0;

            // From state 2 (defender has both infantry):
            // - attacker hits, any defender die hits: attacker dies, defender keeps 1 -> D win, 1 survivor
            defenderWinOne += s2 * pa * dTwoAtLeastOne;
            // - attacker hits, defenders miss: defender at 1, both alive -> Harrow closes (A win)
            //   or the duel continues in state 1
            attackerWin += s2 * pa * (1 - dTwoAtLeastOne) * ph;
            massS1 += s2 * pa * (1 - dTwoAtLeastOne) * (1 - ph);
            // - attacker misses, any defender die hits: attacker dies -> D win, 2 survivors
            defenderWinTwo += s2 * (1 - pa) * dTwoAtLeastOne;
            // - all miss: Harrow kills one (continue in state 1) or misses (stay in state 2)
            massS1 += s2 * (1 - pa) * (1 - dTwoAtLeastOne) * ph;
            massS2 += s2 * (1 - pa) * (1 - dTwoAtLeastOne) * (1 - ph);

            // From state 1 (the 1v1 renewal case, unrolled):
            draw += s1 * pa * pd;
            defenderWinOne += s1 * (1 - pa) * pd;
            attackerWin += s1 * (pa * (1 - pd) + (1 - pa) * (1 - pd) * ph);
            massS1 += s1 * (1 - pa) * (1 - pd) * (1 - ph);
        }

        return new TwoDefenderOutcome(attackerWin, defenderWinTwo, defenderWinOne, draw, massS2 + massS1);
    }

    private static void check(List<String> failures, String label, double exact, double estimate) {
        double tolerance = 5.0 * Math.sqrt(exact * (1.0 - exact) / ITERATIONS) + 25.0 / (3.0 * ITERATIONS);
        double deviation = Math.abs(estimate - exact);
        if (deviation > tolerance) {
            failures.add(label + ": exact=" + exact + " mc=" + estimate + " |diff|=" + deviation + " tol=" + tolerance);
        }
    }
}
