package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Oracles for the Milestone 7 start-of-combat family, exploiting that its effects consume no
 * randomness and assign deterministically:
 *
 * <ul>
 *   <li><b>Assault Cannon ≡ pre-deletion:</b> destroying the defender's cheapest non-fighter
 *       ship before round 1 is exactly equivalent to simulating with that unit deleted from the
 *       input list — same seed, same dice stream, field-by-field identical results (the only
 *       difference is one always-zero top slot in the survivor histogram). The pre-deleted run
 *       carries no hook content, so this also cross-checks the hooked loop against the legacy
 *       loop with real effect content adjacent.
 *   <li><b>Splicer ≡ pre-modification:</b> one injected hit is deterministically assigned — the
 *       highest-cost fresh sustainer sustains it, else the cheapest unit dies — so the run is
 *       byte-equal to simulating the pre-modified fleet (that sustainer {@code startsDamaged},
 *       or the cheapest unit deleted).
 *   <li><b>Ambush composition:</b> a synthetic 2-die START_OF_COMBAT volley's hit count is
 *       enumerated exactly (per-die Bernoulli convolution — the Lazax
 *       {@code CombatReplaySideBetPayoutService.hitCountDistribution} pattern), each outcome's
 *       deterministic COMBAT_ALL assignment is applied by hand, the post-states are solved with
 *       {@link ExactCombatSolver}, and the mixture is compared to Monte Carlo within the
 *       Bernstein 5-sigma tolerance of {@link CombatSimulatorExactAgreementTest}.
 * </ul>
 */
class CombatSimulatorRoundFlowOracleTest {

    private static final int EQUIVALENCE_ITERATIONS = 20_000;
    private static final int MIX_ITERATIONS = 100_000;
    private static final long SEED_BASE = 0x50C0DDL;

    private static SimSideEffects effects(SimEffect... effects) {
        return new SimSideEffects(List.of(effects), SustainPolicy.RISK_DIRECT_HIT);
    }

    // ------------------------------------------------------------------
    // Assault Cannon deletion oracle
    // ------------------------------------------------------------------

    @Test
    void assaultCannonEquivalentToPreDeletingTheVictim() {
        List<SimUnit> fighter = List.of(new SimUnit(1, 9, false, false, true, true, 0.5));
        List<List<SimUnit>> attackers = List.of(
                List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2)),
                List.of(new SimUnit(2, 7, true, 8)),
                List.of(new SimUnit(3, 3, false, 12)));
        List<List<SimUnit>> defenders = List.of(
                List.of(new SimUnit(1, 9, false, 1), new SimUnit(1, 5, true, 4), fighter.get(0)),
                List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 7, false, 2)),
                List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 5, true, 4), fighter.get(0)));
        // The third battle also carries Non-Euclidean on the defender, so the pre-deleted run
        // stays on the hooked loop — the oracle then compares hooked against hooked.
        List<SimSideEffects> defenderEffects =
                List.of(SimSideEffects.NONE, SimSideEffects.NONE, effects(new SimEffect.NonEuclidean()));

        for (int battle = 0; battle < attackers.size(); battle++) {
            List<SimUnit> defender = defenders.get(battle);
            List<SimUnit> deleted = withoutCheapestNonFighterShip(defender);
            for (long seed = 0; seed < 2; seed++) {
                CombatSimResult withCannon = CombatSimulator.simulate(
                        attackers.get(battle),
                        defender,
                        List.of(),
                        effects(new SimEffect.AssaultCannon()),
                        defenderEffects.get(battle),
                        EQUIVALENCE_ITERATIONS,
                        new SplittableRandom(SEED_BASE + battle * 31L + seed));
                CombatSimResult preDeleted = CombatSimulator.simulate(
                        attackers.get(battle),
                        deleted,
                        List.of(),
                        SimSideEffects.NONE,
                        defenderEffects.get(battle),
                        EQUIVALENCE_ITERATIONS,
                        new SplittableRandom(SEED_BASE + battle * 31L + seed));

                String label = "battle " + battle + " seed " + seed;
                assertEquals(preDeleted.attackerWins(), withCannon.attackerWins(), label + ": attackerWins");
                assertEquals(preDeleted.defenderWins(), withCannon.defenderWins(), label + ": defenderWins");
                assertEquals(preDeleted.draws(), withCannon.draws(), label + ": draws");
                assertArrayEquals(
                        preDeleted.attackerSurvivorCounts(),
                        withCannon.attackerSurvivorCounts(),
                        label + ": attacker survivors");
                assertDefenderHistogramMatchesDeleted(preDeleted, withCannon, label);
            }
        }
    }

    /** The engine's Assault Cannon victim: cheapest non-fighter ship, earliest on cost ties. */
    private static List<SimUnit> withoutCheapestNonFighterShip(List<SimUnit> units) {
        int victim = -1;
        for (int i = 0; i < units.size(); i++) {
            SimUnit unit = units.get(i);
            if (unit.ship()
                    && !unit.fighter()
                    && (victim < 0 || unit.cost() < units.get(victim).cost())) {
                victim = i;
            }
        }
        assertTrue(victim >= 0, "oracle configs must contain a non-fighter ship");
        List<SimUnit> remaining = new ArrayList<>(units);
        remaining.remove(victim);
        return List.copyOf(remaining);
    }

    /**
     * The with-cannon defender histogram has one extra top slot (the input list is one unit
     * longer); the victim always dies, so that slot must be zero and the rest must match.
     */
    private static void assertDefenderHistogramMatchesDeleted(
            CombatSimResult preDeleted, CombatSimResult withCannon, String label) {
        int[] expected = preDeleted.defenderSurvivorCounts();
        int[] actual = withCannon.defenderSurvivorCounts();
        assertEquals(expected.length + 1, actual.length, label + ": histogram length");
        for (int k = 0; k < expected.length; k++) {
            assertEquals(expected[k], actual[k], label + ": defender survivors[" + k + "]");
        }
        assertEquals(0, actual[expected.length], label + ": full-strength survival is impossible");
    }

    // ------------------------------------------------------------------
    // Splicer determinism oracle
    // ------------------------------------------------------------------

    @Test
    void splicerEquivalentToPreDamagingTheHighestCostSustainer() {
        // The injected hit is sustained by the flagship (highest-cost fresh sustainer), so the
        // battle is byte-equal to fielding the flagship startsDamaged — same unit count, every
        // result field identical per seed. The equivalent run has no hook content and exercises
        // the legacy loop.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 1));
        List<SimUnit> defender = List.of(
                new SimUnit(2, 7, true, 8),
                new SimUnit(1, 5, true, 4),
                new SimUnit(1, 9, false, false, true, true, 0.5));
        List<SimUnit> preDamaged = List.of(
                new SimUnit(2, 7, 7, true, true, false, true, 8),
                new SimUnit(1, 5, true, 4),
                new SimUnit(1, 9, false, false, true, true, 0.5));

        for (long seed = 0; seed < 2; seed++) {
            CombatSimResult withSplicer = CombatSimulator.simulate(
                    attacker,
                    defender,
                    List.of(),
                    effects(new SimEffect.StartOfCombatHits(1, false)),
                    SimSideEffects.NONE,
                    EQUIVALENCE_ITERATIONS,
                    new SplittableRandom(SEED_BASE ^ (0xD5 + seed)));
            CombatSimResult equivalent = CombatSimulator.simulate(
                    attacker,
                    preDamaged,
                    List.of(),
                    SimSideEffects.NONE,
                    SimSideEffects.NONE,
                    EQUIVALENCE_ITERATIONS,
                    new SplittableRandom(SEED_BASE ^ (0xD5 + seed)));

            String label = "seed " + seed;
            assertEquals(equivalent.attackerWins(), withSplicer.attackerWins(), label + ": attackerWins");
            assertEquals(equivalent.defenderWins(), withSplicer.defenderWins(), label + ": defenderWins");
            assertEquals(equivalent.draws(), withSplicer.draws(), label + ": draws");
            assertArrayEquals(
                    equivalent.attackerSurvivorCounts(),
                    withSplicer.attackerSurvivorCounts(),
                    label + ": attacker survivors");
            assertArrayEquals(
                    equivalent.defenderSurvivorCounts(),
                    withSplicer.defenderSurvivorCounts(),
                    label + ": defender survivors");
        }
    }

    @Test
    void splicerEquivalentToPreDeletingTheCheapestUnitWhenNoSustainer() {
        // No defending sustainer: the injected hit kills the cheapest unit (the fighter), so the
        // battle matches the fighter-less fleet — with the same one-slot histogram offset as the
        // Assault Cannon oracle.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(
                new SimUnit(1, 9, false, 1),
                new SimUnit(1, 7, false, 2),
                new SimUnit(1, 9, false, false, true, true, 0.5));
        List<SimUnit> deleted = List.of(new SimUnit(1, 9, false, 1), new SimUnit(1, 7, false, 2));

        for (long seed = 0; seed < 2; seed++) {
            CombatSimResult withSplicer = CombatSimulator.simulate(
                    attacker,
                    defender,
                    List.of(),
                    effects(new SimEffect.StartOfCombatHits(1, false)),
                    SimSideEffects.NONE,
                    EQUIVALENCE_ITERATIONS,
                    new SplittableRandom(SEED_BASE ^ (0x5D1 + seed)));
            CombatSimResult preDeleted = CombatSimulator.simulate(
                    attacker,
                    deleted,
                    List.of(),
                    SimSideEffects.NONE,
                    SimSideEffects.NONE,
                    EQUIVALENCE_ITERATIONS,
                    new SplittableRandom(SEED_BASE ^ (0x5D1 + seed)));

            String label = "seed " + seed;
            assertEquals(preDeleted.attackerWins(), withSplicer.attackerWins(), label + ": attackerWins");
            assertEquals(preDeleted.defenderWins(), withSplicer.defenderWins(), label + ": defenderWins");
            assertEquals(preDeleted.draws(), withSplicer.draws(), label + ": draws");
            assertArrayEquals(
                    preDeleted.attackerSurvivorCounts(),
                    withSplicer.attackerSurvivorCounts(),
                    label + ": attacker survivors");
            assertDefenderHistogramMatchesDeleted(preDeleted, withSplicer, label);
        }
    }

    // ------------------------------------------------------------------
    // Ambush composition oracle
    // ------------------------------------------------------------------

    @Test
    void startOfCombatVolleyMatchesConvolutionMixture() {
        // Synthetic Ambush: two unbound dice at different thresholds (a cruiser hitting on 7 and
        // a destroyer on 9), fired at the defender in the START_OF_COMBAT phase. The battle is
        // effect-free after the volley, so P(outcome) = sum over volley hit counts h of
        // P(h) * P(outcome | deterministic COMBAT_ALL assignment of h), with each post-state
        // solved exactly.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2), new SimUnit(1, 9, false, 1));
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2));
        SimVolley volley = new SimVolley(
                SimPhase.START_OF_COMBAT,
                false,
                SimAssignmentPolicy.COMBAT_ALL,
                List.of(new SimVolleyUnit(1, 7, -1), new SimVolleyUnit(1, 9, -1)));

        // Exact per-die convolution of the volley's hit count (p = .4 and .2).
        double[] hitDistribution = {1.0};
        for (SimVolleyUnit shooter : volley.shooters()) {
            hitDistribution = convolveBernoulli(hitDistribution, (11 - shooter.hitsOn()) / 10.0);
        }
        assertEquals(3, hitDistribution.length);

        // Deterministic assignment per outcome: 1 hit -> the dreadnought sustains; 2 hits -> the
        // dreadnought sustains and the cheaper cruiser dies.
        SimUnit damagedDreadnought = new SimUnit(1, 5, 5, true, true, false, true, 4);
        List<List<SimUnit>> postStates =
                List.of(defender, List.of(damagedDreadnought, defender.get(1)), List.of(damagedDreadnought));

        double expectedAttackerWin = 0;
        double expectedDefenderWin = 0;
        double expectedDraw = 0;
        for (int hits = 0; hits < hitDistribution.length; hits++) {
            ExactCombatSolver.ExactResult sub = ExactCombatSolver.solve(attacker, postStates.get(hits));
            expectedAttackerWin += hitDistribution[hits] * sub.attackerWinProbability();
            expectedDefenderWin += hitDistribution[hits] * sub.defenderWinProbability();
            expectedDraw += hitDistribution[hits] * sub.drawProbability();
        }
        assertEquals(1.0, expectedAttackerWin + expectedDefenderWin + expectedDraw, 1e-12);

        CombatSimResult mc = CombatSimulator.simulate(
                attacker,
                defender,
                List.of(volley),
                SimSideEffects.NONE,
                SimSideEffects.NONE,
                MIX_ITERATIONS,
                new SplittableRandom(SEED_BASE ^ 0xA3B));

        assertClose("attackerWin", expectedAttackerWin, mc.attackerWinProbability());
        assertClose("defenderWin", expectedDefenderWin, mc.defenderWinProbability());
        assertClose("draw", expectedDraw, mc.drawProbability());
    }

    private static double[] convolveBernoulli(double[] dist, double pHit) {
        double[] next = new double[dist.length + 1];
        for (int k = 0; k < dist.length; k++) {
            next[k] += dist[k] * (1.0 - pHit);
            next[k + 1] += dist[k] * pHit;
        }
        return next;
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
        return 5.0 * Math.sqrt(p * (1.0 - p) / MIX_ITERATIONS) + 25.0 / (3.0 * MIX_ITERATIONS);
    }
}
