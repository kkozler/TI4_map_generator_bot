package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Distribution oracles for the Milestone 7 reroll family, exploiting that a miss-reroll turns
 * each die into an independent Bernoulli with p' = 1 - (1 - p)^2 — hit counts therefore follow
 * the exact per-die convolution (the Lazax {@code hitCountDistribution} pattern, as in
 * {@link CombatSimulatorRoundFlowOracleTest}). Both battles are constructed so that exactly one
 * rolled pass ever happens and the target side's units die one per hit without sustaining, so
 * the target's survivor histogram IS the hit-count distribution — compared bin by bin against
 * the convolution at the Bernstein 5-sigma tolerance.
 */
class CombatSimulatorRerollOracleTest {

    private static final int MIX_ITERATIONS = 100_000;
    private static final long SEED_BASE = 0x2E2011L;

    @Test
    void selfRerollRoundOneHitDistributionMatchesPerDieConvolution() {
        // Heterogeneous attacker that can hit ONLY in round 1 (steady hitsOn 11), with
        // SelfReroll(1): the battle is exactly one combat round followed by the stalemate draw,
        // and the defender — hitless 1-hp units — loses exactly one unit per attacker hit. Each
        // attacker die hits with p' = 1 - (1 - p)^2 at its round-1 threshold.
        List<SimUnit> attacker = List.of(
                new SimUnit(2, 11, 6, false, false, false, true, 2), // 2 dice, p = .5 -> p' = .75
                new SimUnit(1, 11, 8, false, false, false, true, 2), // 1 die, p = .3 -> p' = .51
                new SimUnit(3, 11, 9, false, false, false, true, 2)); // 3 dice, p = .2 -> p' = .36
        List<SimUnit> defender = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            defender.add(new SimUnit(0, 11, false, 1));
        }

        double[] hitDistribution = {1.0};
        for (SimUnit unit : attacker) {
            double pPrime = rerolledHitProbability(unit.firstRoundHitProbability());
            for (int d = 0; d < unit.diceCount(); d++) {
                hitDistribution = convolveBernoulli(hitDistribution, pPrime);
            }
        }
        assertEquals(7, hitDistribution.length, "6 dice -> hit counts 0..6");

        CombatSimResult mc = CombatSimulator.simulate(
                attacker,
                List.copyOf(defender),
                List.of(),
                new SimSideEffects(List.of(new SimEffect.SelfReroll(1)), SustainPolicy.RISK_DIRECT_HIT),
                SimSideEffects.NONE,
                MIX_ITERATIONS,
                new SplittableRandom(SEED_BASE ^ 0x5E1F));

        assertEquals(MIX_ITERATIONS, mc.draws(), "every iteration is the one-round stalemate draw");
        assertEquals(MIX_ITERATIONS, mc.attackerSurvivorCounts()[3], "the attacker never loses a unit");
        assertSurvivorHistogramMatchesHitDistribution(hitDistribution, mc.defenderSurvivorCounts(), 7);
    }

    @Test
    void jolNarStyleMissRerollingVolleyMatchesPerDieConvolution() {
        // A rerollMisses Anti-Fighter Barrage volley over heterogeneous unbound shooters, into
        // hitless 1-hp fighters, with no combat rounds at all (neither side rolls combat dice):
        // the volley's hit count is the fighters lost, and each volley die hits with
        // p' = 1 - (1 - p)^2 at its shooter's threshold.
        List<SimUnit> attacker = List.of(new SimUnit(0, 11, false, 1));
        List<SimUnit> defender = List.of(
                new SimUnit(0, 11, false, false, true, true, 0.5),
                new SimUnit(0, 11, false, false, true, true, 0.5),
                new SimUnit(0, 11, false, false, true, true, 0.5),
                new SimUnit(0, 11, false, false, true, true, 0.5));
        SimVolley volley = new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE,
                false,
                SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                List.of(new SimVolleyUnit(2, 6, -1), new SimVolleyUnit(1, 9, -1)),
                true);

        double[] hitDistribution = {1.0};
        for (SimVolleyUnit shooter : volley.shooters()) {
            double pPrime = rerolledHitProbability((11 - shooter.hitsOn()) / 10.0);
            for (int d = 0; d < shooter.diceCount(); d++) {
                hitDistribution = convolveBernoulli(hitDistribution, pPrime);
            }
        }
        assertEquals(4, hitDistribution.length, "3 dice -> hit counts 0..3");

        CombatSimResult mc = CombatSimulator.simulate(
                attacker,
                defender,
                List.of(volley),
                SimSideEffects.NONE,
                SimSideEffects.NONE,
                MIX_ITERATIONS,
                new SplittableRandom(SEED_BASE ^ 0xAFB));

        assertEquals(MIX_ITERATIONS, mc.draws(), "no combat dice: every iteration is a stalemate draw");
        assertSurvivorHistogramMatchesHitDistribution(hitDistribution, mc.defenderSurvivorCounts(), 4);
    }

    /** One reroll per missed die: P(hit) = 1 - (1 - p)^2. */
    private static double rerolledHitProbability(double p) {
        return 1.0 - (1.0 - p) * (1.0 - p);
    }

    /**
     * {@code h} hits leave {@code unitCount - h} survivors, so the survivor histogram read
     * backwards is the hit-count distribution; every bin must match within the Bernstein
     * 5-sigma tolerance.
     */
    private static void assertSurvivorHistogramMatchesHitDistribution(
            double[] hitDistribution, int[] survivorCounts, int unitCount) {
        for (int hits = 0; hits < hitDistribution.length; hits++) {
            double expected = hitDistribution[hits];
            double estimate = survivorCounts[unitCount - hits] / (double) MIX_ITERATIONS;
            double tolerance = fiveSigmaTolerance(expected);
            double deviation = Math.abs(estimate - expected);
            int h = hits;
            assertTrue(
                    deviation <= tolerance,
                    () -> h + " hits: expected=" + expected + " mc=" + estimate + " |diff|=" + deviation + " tol="
                            + tolerance);
        }
        for (int survivors = 0; survivors < unitCount + 1 - hitDistribution.length; survivors++) {
            assertEquals(0, survivorCounts[survivors], "unreachable survivor count " + survivors);
        }
    }

    private static double[] convolveBernoulli(double[] dist, double pHit) {
        double[] next = new double[dist.length + 1];
        for (int k = 0; k < dist.length; k++) {
            next[k] += dist[k] * (1.0 - pHit);
            next[k + 1] += dist[k] * pHit;
        }
        return next;
    }

    /** Bernstein bound at the 5-sigma exponent (see CombatSimulatorExactAgreementTest). */
    private static double fiveSigmaTolerance(double p) {
        return 5.0 * Math.sqrt(p * (1.0 - p) / MIX_ITERATIONS) + 25.0 / (3.0 * MIX_ITERATIONS);
    }
}
