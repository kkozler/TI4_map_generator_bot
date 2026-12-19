package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Sanity checks for the test-only exact solver itself, against closed-form results — an oracle
 * for the oracle, so solver bugs cannot silently validate matching engine bugs.
 */
class ExactCombatSolverTest {

    @Test
    void matchesClosedFormForOneVersusOneWithoutSustain() {
        // Single die each: pa = 0.2 (hits on 9), pb = 0.4 (hits on 7). Conditioning on the first
        // round with at least one hit: r = 1 - (1-pa)(1-pb), P(attacker wins) = pa(1-pb)/r,
        // P(defender wins) = (1-pa)pb/r, P(draw) = pa*pb/r.
        double pa = 0.2;
        double pb = 0.4;
        double r = 1 - (1 - pa) * (1 - pb);

        ExactCombatSolver.ExactResult result =
                ExactCombatSolver.solve(List.of(new SimUnit(1, 9, false, 0.5)), List.of(new SimUnit(1, 7, false, 2)));

        assertEquals(pa * (1 - pb) / r, result.attackerWinProbability(), 1e-12);
        assertEquals((1 - pa) * pb / r, result.defenderWinProbability(), 1e-12);
        assertEquals(pa * pb / r, result.drawProbability(), 1e-12);
        assertEquals(result.attackerWinProbability(), result.attackerSurvivorDistribution()[1], 1e-12);
        assertEquals(result.defenderWinProbability(), result.defenderSurvivorDistribution()[1], 1e-12);
    }

    @Test
    void preDamagedSustainerMatchesClosedFormForOneVersusOne() {
        // A dreadnought that starts damaged has its sustain already spent, so it is exactly a
        // 1-hp unit: the plain 1v1 closed form applies with pa = 0.6 (hits on 5), pb = 0.4.
        double pa = 0.6;
        double pb = 0.4;
        double r = 1 - (1 - pa) * (1 - pb);

        ExactCombatSolver.ExactResult result = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 5, true, true, 4)), List.of(new SimUnit(1, 7, false, 2)));

        assertEquals(pa * (1 - pb) / r, result.attackerWinProbability(), 1e-12);
        assertEquals((1 - pa) * pb / r, result.defenderWinProbability(), 1e-12);
        assertEquals(pa * pb / r, result.drawProbability(), 1e-12);
    }

    @Test
    void preDamagedSustainerIsExactlyEquivalentToANonSustainer() {
        // With no repair, a startsDamaged sustainer can never use its sustain, and the sustain
        // flag itself affects nothing else — so swapping it for a plain unit changes nothing.
        List<SimUnit> defender = List.of(new SimUnit(2, 7, true, 8), new SimUnit(1, 9, false, 0.5));
        ExactCombatSolver.ExactResult damaged = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 5, true, true, 4), new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 0.5)),
                defender);
        ExactCombatSolver.ExactResult plain = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 5, false, 4), new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 0.5)),
                defender);

        assertEquals(plain.attackerWinProbability(), damaged.attackerWinProbability(), 1e-12);
        assertEquals(plain.defenderWinProbability(), damaged.defenderWinProbability(), 1e-12);
        assertEquals(plain.drawProbability(), damaged.drawProbability(), 1e-12);
        assertArrayEquals(plain.attackerSurvivorDistribution(), damaged.attackerSurvivorDistribution(), 1e-12);
        assertArrayEquals(plain.defenderSurvivorDistribution(), damaged.defenderSurvivorDistribution(), 1e-12);
    }

    @Test
    void preDamagedSustainerAgreesWithTheMonteCarloEngine() {
        // Regression for the latent startsDamaged gap: the MC engine has always modeled a spent
        // sustain (baseHp 1), the solver used to grant a fresh one. Bernstein 5-sigma tolerance
        // as in CombatSimulatorExactAgreementTest.
        int iterations = 100_000;
        List<SimUnit> attacker =
                List.of(new SimUnit(1, 5, true, true, 4), new SimUnit(1, 5, true, 4), new SimUnit(1, 9, false, 0.5));
        List<SimUnit> defender = List.of(new SimUnit(2, 7, true, 8), new SimUnit(1, 7, false, 2));

        ExactCombatSolver.ExactResult exact = ExactCombatSolver.solve(attacker, defender);
        CombatSimResult mc =
                CombatSimulator.simulate(attacker, defender, iterations, new SplittableRandom(0xDA_4A6EDL));

        assertWithinFiveSigma(exact.attackerWinProbability(), mc.attackerWinProbability(), iterations, "attackerWin");
        assertWithinFiveSigma(exact.defenderWinProbability(), mc.defenderWinProbability(), iterations, "defenderWin");
        assertWithinFiveSigma(exact.drawProbability(), mc.drawProbability(), iterations, "draw");
        for (int k = 0; k < exact.attackerSurvivorDistribution().length; k++) {
            assertWithinFiveSigma(
                    exact.attackerSurvivorDistribution()[k],
                    mc.attackerSurvivorDistribution()[k],
                    iterations,
                    "atkSurvivors=" + k);
        }
        for (int k = 0; k < exact.defenderSurvivorDistribution().length; k++) {
            assertWithinFiveSigma(
                    exact.defenderSurvivorDistribution()[k],
                    mc.defenderSurvivorDistribution()[k],
                    iterations,
                    "defSurvivors=" + k);
        }
    }

    /** Bernstein bound at the 5-sigma exponent, as derived in CombatSimulatorExactAgreementTest. */
    private static void assertWithinFiveSigma(double exact, double estimate, int iterations, String label) {
        double tolerance = 5.0 * Math.sqrt(exact * (1.0 - exact) / iterations) + 25.0 / (3.0 * iterations);
        assertTrue(
                Math.abs(estimate - exact) <= tolerance,
                () -> label + ": exact=" + exact + " mc=" + estimate + " tol=" + tolerance);
    }

    @Test
    void matchesClosedFormForOneVersusOneWithRoundOneOnlyModifier() {
        // Attacker hits on 5 in round 1 (pa1 = 0.6) but on 7 afterwards (pa2 = 0.4); defender
        // hits on 8 in every round (pb = 0.3). Round 1 resolves un-renormalized; a both-miss
        // first round continues into the plain steady-state 1v1 closed form with pa2 and pb.
        double pa1 = 0.6;
        double pa2 = 0.4;
        double pb = 0.3;
        double r2 = 1 - (1 - pa2) * (1 - pb);

        ExactCombatSolver.ExactResult result = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 7, 5, false, false, false, true, 2)), List.of(new SimUnit(1, 8, false, 2)));

        double bothMiss = (1 - pa1) * (1 - pb);
        assertEquals(pa1 * (1 - pb) + bothMiss * pa2 * (1 - pb) / r2, result.attackerWinProbability(), 1e-12);
        assertEquals((1 - pa1) * pb + bothMiss * (1 - pa2) * pb / r2, result.defenderWinProbability(), 1e-12);
        assertEquals(pa1 * pb + bothMiss * pa2 * pb / r2, result.drawProbability(), 1e-12);
        assertEquals(result.attackerWinProbability(), result.attackerSurvivorDistribution()[1], 1e-12);
        assertEquals(result.defenderWinProbability(), result.defenderSurvivorDistribution()[1], 1e-12);
    }

    @Test
    void roundOneOnlyAttackerVersusSteadyDefenderMatchesClosedForm() {
        // The attacker can hit ONLY in round 1 (steady 11, first round 5): if round 1 decides
        // nothing, the defender (hits on 8 every round) eventually wins with certainty.
        double pa1 = 0.6;
        double pb = 0.3;

        ExactCombatSolver.ExactResult result = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 11, 5, false, false, false, true, 2)), List.of(new SimUnit(1, 8, false, 2)));

        assertEquals(pa1 * (1 - pb), result.attackerWinProbability(), 1e-12);
        assertEquals(1 - pa1, result.defenderWinProbability(), 1e-12);
        assertEquals(pa1 * pb, result.drawProbability(), 1e-12);
    }

    @Test
    void mutuallyRoundOneOnlyBattleScoresTheResidualAsAStalemateDraw() {
        // Neither side can hit from round 2 on: after the single first round, any undecided
        // branch is the engine's stalemate draw with both survivors intact.
        double pa1 = 0.6; // first round 5
        double pb1 = 0.3; // first round 8

        ExactCombatSolver.ExactResult result = ExactCombatSolver.solve(
                List.of(new SimUnit(1, 11, 5, false, false, false, true, 2)),
                List.of(new SimUnit(1, 11, 8, false, false, false, true, 2)));

        assertEquals(pa1 * (1 - pb1), result.attackerWinProbability(), 1e-12);
        assertEquals((1 - pa1) * pb1, result.defenderWinProbability(), 1e-12);
        assertEquals(pa1 * pb1 + (1 - pa1) * (1 - pb1), result.drawProbability(), 1e-12);
        // Survivors include the stalemate branches, where both units stand.
        assertEquals(pa1 * (1 - pb1) + (1 - pa1) * (1 - pb1), result.attackerSurvivorDistribution()[1], 1e-12);
        assertEquals((1 - pa1) * pb1 + (1 - pa1) * (1 - pb1), result.defenderSurvivorDistribution()[1], 1e-12);
    }

    @Test
    void forcedLayeredPathMatchesTheDirectPathWhenFirstRoundEqualsSteady() {
        // Degenerate self-check for the round-1 layer: with every first-round threshold equal to
        // its steady one, the un-renormalized first round plus the seeded steady DP must solve to
        // the same numbers as the original single-pass DP.
        List<SimUnit> attacker =
                List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 0.5));
        List<SimUnit> defender = List.of(new SimUnit(2, 7, true, 8), new SimUnit(1, 9, false, 0.5));

        ExactCombatSolver.ExactResult direct = ExactCombatSolver.solve(attacker, defender);
        ExactCombatSolver.ExactResult layered = ExactCombatSolver.solveForcedLayered(attacker, defender);

        assertEquals(direct.attackerWinProbability(), layered.attackerWinProbability(), 1e-12);
        assertEquals(direct.defenderWinProbability(), layered.defenderWinProbability(), 1e-12);
        assertEquals(direct.drawProbability(), layered.drawProbability(), 1e-12);
        assertArrayEquals(direct.attackerSurvivorDistribution(), layered.attackerSurvivorDistribution(), 1e-12);
        assertArrayEquals(direct.defenderSurvivorDistribution(), layered.defenderSurvivorDistribution(), 1e-12);
    }

    @Test
    void symmetricBattlesAreExactlyFair() {
        List<SimUnit> fleet =
                List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 0.5));

        ExactCombatSolver.ExactResult result = ExactCombatSolver.solve(fleet, fleet);

        assertEquals(result.attackerWinProbability(), result.defenderWinProbability(), 1e-12);
        assertEquals(
                1.0,
                result.attackerWinProbability() + result.defenderWinProbability() + result.drawProbability(),
                1e-12);
    }
}
