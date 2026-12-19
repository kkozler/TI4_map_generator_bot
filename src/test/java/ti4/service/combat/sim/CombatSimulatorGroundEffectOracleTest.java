package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Statistical oracles for the Milestone 8 ground effect families, in the Bernstein-5-sigma style
 * of {@link CombatSimulatorEffectOracleTest}. The convolution oracles pin the DISTRIBUTION shape
 * of {@link SimEffect.HitMultiplier}: a post-multiply of the realized total over {@code n} dice
 * at hit probability {@code p} is {@code 2 * Binomial(n, p)} — even totals only, mean
 * {@code 2np}, variance {@code 4np(1-p)} — which a per-die probability change (the wrong
 * implementation) could never produce: it would populate odd totals and halve the variance
 * inflation. Kill counts are read off the survivor histogram of a defender too large to wipe.
 * The compat oracle pins the {@link SimEffect.SustainRetaliation} three-argument constructor as
 * byte-identical to the explicit {@code triggersOnGroundVolleys = false} form on a seeded
 * Reflective-Shielding space battle.
 */
class CombatSimulatorGroundEffectOracleTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED = 0x6D0B_0DD5L;

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static List<SimUnit> passiveInfantry(int count) {
        List<SimUnit> units = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            units.add(new SimUnit(0, 11, 11, false, false, false, false, 0.5, 0));
        }
        return units;
    }

    @Test
    void groundRoundMultiplierMatchesTheDoubledBinomialClosedForm() {
        // A 6-die attacker hitting on 6 (p = .5) in round 1 only, doubled by the
        // GROUND_COMBAT_ROUNDS multiplier, against 14 passive defenders (max 12 kills — never a
        // wipe, and the battle always ends after the single rollable round as a stalemate
        // draw). Kills = 2 * Binomial(6, .5), read as 14 - survivors.
        List<SimUnit> attacker = List.of(new SimUnit(6, 11, 6, false, false, false, false, 1, 0));
        List<SimUnit> defender = passiveInfantry(14);

        CombatSimResult result = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                attacker,
                defender,
                List.of(),
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS)),
                SimSideEffects.NONE,
                ITERATIONS,
                new SplittableRandom(SEED));

        assertEquals(ITERATIONS, result.draws(), "every iteration is a one-round stalemate draw");
        assertDoubledBinomial(result.defenderSurvivorCounts(), 14, 6, 0.5);
    }

    @Test
    void bombardmentMultiplierMatchesTheDoubledBinomialClosedForm() {
        // The volley-scope twin: a 6-die bombardment volley at p = .5 doubled by the
        // BOMBARDMENT-scoped multiplier, with no combat round at all (neither side can roll),
        // against the same 14 passive defenders.
        List<SimUnit> attacker = passiveInfantry(1);
        List<SimUnit> defender = passiveInfantry(14);
        List<SimVolley> volleys = List.of(new SimVolley(
                SimPhase.BOMBARDMENT, false, SimAssignmentPolicy.GROUND_ALL, List.of(new SimVolleyUnit(6, 6, -1))));

        CombatSimResult result = CombatSimulator.simulate(
                SimCombatKind.GROUND,
                attacker,
                defender,
                volleys,
                effects(new SimEffect.HitMultiplier(2, SimEffect.HitMultiplier.BOMBARDMENT)),
                SimSideEffects.NONE,
                ITERATIONS,
                new SplittableRandom(SEED + 1));

        assertEquals(ITERATIONS, result.draws(), "every iteration is a no-round stalemate draw");
        assertDoubledBinomial(result.defenderSurvivorCounts(), 14, 6, 0.5);
    }

    @Test
    void compatSustainRetaliationConstructorIsByteIdenticalToExplicitFalse() {
        // A seeded Reflective-Shielding space battle run with the milestone-7 three-argument
        // constructor and with the explicit four-argument false form: same seed, identical
        // results in every field — the compat form IS the old effect.
        List<SimUnit> attacker =
                List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 5, true, 4));

        CombatSimResult compat = CombatSimulator.simulate(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(2, 1, 0)),
                20_000,
                new SplittableRandom(SEED + 2));
        CombatSimResult explicit = CombatSimulator.simulate(
                attacker,
                defender,
                List.of(),
                SimSideEffects.NONE,
                effects(new SimEffect.SustainRetaliation(2, 1, 0, false)),
                20_000,
                new SplittableRandom(SEED + 2));

        assertEquals(explicit.attackerWins(), compat.attackerWins());
        assertEquals(explicit.defenderWins(), compat.defenderWins());
        assertEquals(explicit.draws(), compat.draws());
        assertArrayEquals(explicit.attackerSurvivorCounts(), compat.attackerSurvivorCounts());
        assertArrayEquals(explicit.defenderSurvivorCounts(), compat.defenderSurvivorCounts());
    }

    /**
     * Asserts that the defender-survivor histogram realizes kills distributed as
     * {@code 2 * Binomial(dice, p)}: each even kill total {@code 2k} at its exact binomial
     * probability (Bernstein 5-sigma per bin), every odd kill total at EXACTLY zero (the
     * post-multiply signature — a per-die p-doubling would populate them), and the sample mean
     * and variance of the kill count at the closed forms {@code 2np} and {@code 4np(1-p)}
     * within 5-sigma CLT tolerances derived from the exact distribution's moments.
     */
    private static void assertDoubledBinomial(int[] survivorCounts, int defenders, int dice, double p) {
        double[] pmf = new double[dice + 1];
        for (int k = 0; k <= dice; k++) {
            pmf[k] = binomialCoefficient(dice, k) * Math.pow(p, k) * Math.pow(1 - p, dice - k);
        }

        // Per-bin agreement on the even totals.
        for (int k = 0; k <= dice; k++) {
            int survivors = defenders - 2 * k;
            double estimate = survivorCounts[survivors] / (double) ITERATIONS;
            assertClose("kills=2*" + k, pmf[k], estimate);
        }
        // Odd kill totals are impossible under a post-multiply: exactly zero, not just rare.
        for (int survivors = defenders - 1; survivors >= 0; survivors -= 2) {
            assertEquals(0, survivorCounts[survivors], "odd kill total observed at survivors=" + survivors);
        }
        // No other even bin either (kills are capped at 2 * dice < defenders).
        for (int survivors = defenders - 2 * dice - 1; survivors >= 0; survivors--) {
            assertEquals(0, survivorCounts[survivors], "impossible kill total at survivors=" + survivors);
        }

        // Exact moments of K = 2 * Binomial(dice, p).
        double expectedMean = 2.0 * dice * p;
        double expectedVariance = 4.0 * dice * p * (1 - p);
        double mu4 = 0;
        for (int k = 0; k <= dice; k++) {
            mu4 += pmf[k] * Math.pow(2 * k - expectedMean, 4);
        }

        // Sample moments of the kill count from the histogram.
        double meanSum = 0;
        for (int survivors = 0; survivors < survivorCounts.length; survivors++) {
            meanSum += survivorCounts[survivors] * (double) (defenders - survivors);
        }
        double mean = meanSum / ITERATIONS;
        double varianceSum = 0;
        for (int survivors = 0; survivors < survivorCounts.length; survivors++) {
            double kills = defenders - survivors;
            varianceSum += survivorCounts[survivors] * (kills - mean) * (kills - mean);
        }
        double variance = varianceSum / ITERATIONS;

        double meanTolerance = 5.0 * Math.sqrt(expectedVariance / ITERATIONS);
        assertTrue(
                Math.abs(mean - expectedMean) <= meanTolerance,
                () -> "kill mean: expected=" + expectedMean + " mc=" + mean + " tol=" + meanTolerance);
        double varianceTolerance = 5.0 * Math.sqrt((mu4 - expectedVariance * expectedVariance) / ITERATIONS);
        assertTrue(
                Math.abs(variance - expectedVariance) <= varianceTolerance,
                () -> "kill variance: expected=" + expectedVariance + " mc=" + variance + " tol=" + varianceTolerance);
    }

    private static double binomialCoefficient(int n, int k) {
        double result = 1;
        for (int i = 1; i <= k; i++) {
            result = result * (n - k + i) / i;
        }
        return result;
    }

    private static void assertClose(String label, double expected, double estimate) {
        double tolerance = 5.0 * Math.sqrt(expected * (1.0 - expected) / ITERATIONS) + 25.0 / (3.0 * ITERATIONS);
        double deviation = Math.abs(estimate - expected);
        assertTrue(
                deviation <= tolerance,
                () -> label + ": expected=" + expected + " mc=" + estimate + " |diff|=" + deviation + " tol="
                        + tolerance);
    }
}
