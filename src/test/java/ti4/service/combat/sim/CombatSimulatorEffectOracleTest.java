package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Statistical oracles for the Milestone 7 assignment families. The exact DP solvers stay
 * hook-free (Direct Hit breaks their scalar-damage state space), so these tests check the Monte
 * Carlo engine against independently derived closed forms: tiny duels whose round dynamics
 * collapse to one or two transient Markov states solved by hand in the test body, plus an
 * all-immune battle where Direct Hit provably changes nothing and the existing
 * {@link ExactCombatSolver} applies. Monotonicity properties round it out via seeded MC pairs.
 *
 * <p>Tolerances follow {@link CombatSimulatorExactAgreementTest}: the Bernstein inversion at the
 * 5-sigma exponent, {@code 5*sqrt(p(1-p)/n) + 25/(3n)}, fully deterministic with fixed seeds.
 * For differences of two independent estimates the variance bound is {@code 0.5/n}, giving the
 * 5-sigma slack {@code 5*sqrt(0.5/n)}.
 */
class CombatSimulatorEffectOracleTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED = 0xD1CE_0DD5L;
    private static final double DIFF_TOLERANCE = 5.0 * Math.sqrt(0.5 / ITERATIONS);

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    private static CombatSimResult simulate(
            List<SimUnit> attacker,
            List<SimUnit> defender,
            List<SimVolley> volleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects,
            long seed) {
        return CombatSimulator.simulate(
                attacker, defender, volleys, attackerEffects, defenderEffects, ITERATIONS, new SplittableRandom(seed));
    }

    @Test
    void directHitDuelMatchesClosedForm() {
        // Cruiser (1 die, hits on 7, p = .4) with Direct Hit x1 vs a fresh dreadnought (1 die,
        // hits on 5, p = .6, sustain). Any attacker hit is sustained and the sustainer is then
        // destroyed by the charge, so the dread can never reach a damaged-but-alive state: the
        // duel has exactly ONE transient state and the outcome odds are the per-round outcome
        // odds conditioned on termination.
        double pA = 0.4;
        double pD = 0.6;
        double norm = 1 - (1 - pA) * (1 - pD);
        double expectedAttackerWin = pA * (1 - pD) / norm;
        double expectedDefenderWin = (1 - pA) * pD / norm;
        double expectedDraw = pA * pD / norm;
        assertEquals(1.0, expectedAttackerWin + expectedDefenderWin + expectedDraw, 1e-12);

        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, 4));
        CombatSimResult mc =
                simulate(attacker, defender, List.of(), effects(new SimEffect.DirectHit(1)), SimSideEffects.NONE, SEED);

        assertClose("attackerWin", expectedAttackerWin, mc.attackerWinProbability());
        assertClose("defenderWin", expectedDefenderWin, mc.defenderWinProbability());
        assertClose("draw", expectedDraw, mc.drawProbability());
    }

    @Test
    void nonEuclideanDuelMatchesClosedForm() {
        // Flagship (2 dice, hits on 7, p = .4 each) vs a dreadnought (1 die, hits on 5, p = .6,
        // sustain) with Non-Euclidean Shielding. From the fresh state S2, ANY number of attacker
        // hits (1 or 2) is absorbed by a single NES sustain — the dread never dies from S2, it
        // only degrades to the damaged state S1; whenever the dread hits, the flagship dies.
        // From S1 the sustain is spent, so one attacker hit kills. Two transient states, solved
        // by conditioning each on leaving its self-loop.
        double pA = 1 - Math.pow(1 - 0.4, 2); // P(flagship scores >= 1 hit) = .64
        double pD = 0.6;

        double stay = (1 - pA) * (1 - pD); // identical self-loop odds in S2 and S1
        double norm = 1 - stay;
        double toS1 = pA * (1 - pD) / norm; // S2 -> S1: dread sustains, flagship unharmed
        double defenderWinFromS2 = pD / norm; // dread hits: flagship dies, dread survives via NES

        double attackerWinFromS1 = pA * (1 - pD) / norm;
        double drawFromS1 = pA * pD / norm;
        double defenderWinFromS1 = (1 - pA) * pD / norm;

        double expectedAttackerWin = toS1 * attackerWinFromS1;
        double expectedDraw = toS1 * drawFromS1;
        double expectedDefenderWin = defenderWinFromS2 + toS1 * defenderWinFromS1;
        assertEquals(1.0, expectedAttackerWin + expectedDefenderWin + expectedDraw, 1e-12);

        List<SimUnit> attacker = List.of(new SimUnit(2, 7, false, 8));
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, 4));
        CombatSimResult mc = simulate(
                attacker, defender, List.of(), SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()), SEED + 1);

        assertClose("attackerWin", expectedAttackerWin, mc.attackerWinProbability());
        assertClose("defenderWin", expectedDefenderWin, mc.defenderWinProbability());
        assertClose("draw", expectedDraw, mc.drawProbability());
    }

    @Test
    void directHitAgainstAllImmuneFleetMatchesExactSolver() {
        // Every defending sustainer is DIRECT_HIT_IMMUNE, so the charges can never be spent and
        // the battle must match the plain no-effect exact solution — including the immune-first
        // sustain reorder being a no-op when the immune partition is the whole sustain order.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        List<SimUnit> defender =
                List.of(new SimUnit(1, 5, 5, true, false, false, true, 4, SimUnitTags.DIRECT_HIT_IMMUNE));

        ExactCombatSolver.ExactResult exact = ExactCombatSolver.solve(attacker, defender);
        CombatSimResult mc = simulate(
                attacker, defender, List.of(), effects(new SimEffect.DirectHit(2)), SimSideEffects.NONE, SEED + 2);

        assertClose("attackerWin", exact.attackerWinProbability(), mc.attackerWinProbability());
        assertClose("defenderWin", exact.defenderWinProbability(), mc.defenderWinProbability());
        assertClose("draw", exact.drawProbability(), mc.drawProbability());
    }

    @Test
    void opponentDirectHitCountNeverHelpsTheVictim() {
        // More opposing Direct Hit charges can only hurt the sustain-heavy defender: its win
        // probability must be non-increasing in the charge count, within the 5-sigma slack for a
        // difference of two independent estimates.
        List<SimUnit> attacker =
                List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2));
        List<SimUnit> defender =
                List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 5, true, 4), new SimUnit(1, 5, true, 4));

        double previous = Double.NaN;
        for (int charges = 0; charges <= 3; charges++) {
            SimSideEffects attackerEffects =
                    charges == 0 ? SimSideEffects.NONE : effects(new SimEffect.DirectHit(charges));
            double defenderWin = simulate(attacker, defender, List.of(), attackerEffects, SimSideEffects.NONE, SEED + 3)
                    .defenderWinProbability();
            if (charges > 0) {
                double bound = previous + DIFF_TOLERANCE;
                int chargeCount = charges;
                assertTrue(
                        defenderWin <= bound,
                        () -> "defender win probability rose with opposing Direct Hit x" + chargeCount + ": "
                                + defenderWin + " > " + bound);
            }
            previous = defenderWin;
        }
    }

    @Test
    void nonEuclideanNeverHurtsItsOwner() {
        // NES on the defender must not lower its win probability (seeded MC pair, 5-sigma diff
        // slack) — checked both for plain combat rounds and through Space Cannon assignment.
        List<SimUnit> warSun = List.of(new SimUnit(3, 3, false, 12));
        List<SimUnit> dreadsAndFighter = List.of(
                new SimUnit(1, 5, true, 4),
                new SimUnit(1, 5, true, 4),
                new SimUnit(1, 9, false, false, true, true, 0.5));
        double base = simulate(warSun, dreadsAndFighter, List.of(), SimSideEffects.NONE, SimSideEffects.NONE, SEED + 4)
                .defenderWinProbability();
        double withNes = simulate(
                        warSun,
                        dreadsAndFighter,
                        List.of(),
                        SimSideEffects.NONE,
                        effects(new SimEffect.NonEuclidean()),
                        SEED + 4)
                .defenderWinProbability();
        assertTrue(
                withNes >= base - DIFF_TOLERANCE,
                () -> "NES hurt its owner in combat rounds: " + withNes + " < " + base);

        List<SimUnit> cruisers = List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2));
        List<SimUnit> dreads = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 5, true, 4));
        List<SimVolley> scoVolley = List.of(new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                false,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(new SimVolleyUnit(3, 6, -1))));
        double scoBase = simulate(cruisers, dreads, scoVolley, SimSideEffects.NONE, SimSideEffects.NONE, SEED + 5)
                .defenderWinProbability();
        double scoWithNes = simulate(
                        cruisers,
                        dreads,
                        scoVolley,
                        SimSideEffects.NONE,
                        effects(new SimEffect.NonEuclidean()),
                        SEED + 5)
                .defenderWinProbability();
        assertTrue(
                scoWithNes >= scoBase - DIFF_TOLERANCE,
                () -> "NES hurt its owner under Space Cannon fire: " + scoWithNes + " < " + scoBase);
    }

    private static void assertClose(String label, double expected, double estimate) {
        double tolerance = fiveSigmaTolerance(expected);
        double deviation = Math.abs(estimate - expected);
        assertTrue(
                deviation <= tolerance,
                () -> label + ": expected=" + expected + " mc=" + estimate + " |diff|=" + deviation + " tol="
                        + tolerance);
    }

    /** Bernstein bound at the 5-sigma exponent (see CombatSimulatorExactAgreementTest). */
    private static double fiveSigmaTolerance(double p) {
        return 5.0 * Math.sqrt(p * (1.0 - p) / ITERATIONS) + 25.0 / (3.0 * ITERATIONS);
    }
}
