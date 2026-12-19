package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Testing layer 3 of docs/combat-odds/DESIGN.md: the Monte Carlo engine must agree with the
 * independent exact DP solver across a grid of small plain battles (1-4 units per side, mixed
 * hit values, with and without sustain).
 *
 * <p><b>Tolerance derivation (no hand tuning):</b> each Monte Carlo estimate is a binomial
 * proportion with standard error sqrt(p(1-p)/n). We use the Bernstein-inequality inversion at
 * the 5-sigma exponent c = 5^2/2 = 12.5: with probability at least 1 - 2e^-12.5 (~7.5e-6),
 * |p_hat - p| &lt;= 5*sqrt(p(1-p)/n) + 25/(3n). The additive 25/(3n) term is Bernstein's exact
 * small-p correction, which keeps the bound valid where the normal approximation fails (p near
 * 0 or 1). Seeds are fixed, so the suite is fully deterministic — no retry loops.
 */
class CombatSimulatorExactAgreementTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED_BASE = 0xC0FFEE_D10L;

    private static final SimUnit FIGHTER = new SimUnit(1, 9, false, 0.5);
    private static final SimUnit DESTROYER = new SimUnit(1, 9, false, 1);
    private static final SimUnit CRUISER = new SimUnit(1, 7, false, 2);
    private static final SimUnit CRUISER_II = new SimUnit(1, 6, false, 2);
    private static final SimUnit DREADNOUGHT = new SimUnit(1, 5, true, 4);
    private static final SimUnit FLAGSHIP = new SimUnit(2, 7, true, 8);
    private static final SimUnit WAR_SUN = new SimUnit(3, 3, true, 12);

    private static final List<List<SimUnit>> FLEETS = List.of(
            List.of(FIGHTER),
            List.of(CRUISER),
            List.of(DREADNOUGHT),
            List.of(FIGHTER, FIGHTER),
            List.of(DREADNOUGHT, FIGHTER),
            List.of(WAR_SUN),
            List.of(CRUISER_II, DESTROYER, FIGHTER),
            List.of(FLAGSHIP, CRUISER, FIGHTER, FIGHTER),
            List.of(DREADNOUGHT, DREADNOUGHT, FIGHTER, FIGHTER));

    // First-round-modified variants (declared ONE_ROUND mods): −1 is Morale Boost, −2 on
    // fighters is Fighter Prototype. Kept in a separate grid with its own seed base so the
    // original grid's seeds — and therefore its results — are unchanged by this addition.
    private static final SimUnit MORALE_FIGHTER = new SimUnit(1, 9, 8, false, false, true, true, 0.5);
    private static final SimUnit PROTOTYPE_FIGHTER = new SimUnit(1, 9, 7, false, false, true, true, 0.5);
    private static final SimUnit MORALE_CRUISER = new SimUnit(1, 7, 6, false, false, false, true, 2);
    private static final SimUnit MORALE_CRUISER_II = new SimUnit(1, 6, 5, false, false, false, true, 2);
    private static final SimUnit MORALE_DREADNOUGHT = new SimUnit(1, 5, 4, true, false, false, true, 4);
    private static final SimUnit DAMAGED_MORALE_DREADNOUGHT = new SimUnit(1, 5, 4, true, true, false, true, 4);
    private static final SimUnit MORALE_FLAGSHIP = new SimUnit(2, 7, 6, true, false, false, true, 8);
    private static final SimUnit MORALE_WAR_SUN = new SimUnit(3, 3, 2, true, false, false, true, 12);

    private record FirstRoundBattle(String name, List<SimUnit> attacker, List<SimUnit> defender) {}

    private static final List<FirstRoundBattle> FIRST_ROUND_BATTLES = List.of(
            new FirstRoundBattle("morale cruiser duel", List.of(MORALE_CRUISER), List.of(CRUISER)),
            new FirstRoundBattle(
                    "prototype fighters vs dreadnought",
                    List.of(PROTOTYPE_FIGHTER, PROTOTYPE_FIGHTER),
                    List.of(DREADNOUGHT)),
            new FirstRoundBattle(
                    "morale dread escort vs flagship", List.of(MORALE_DREADNOUGHT, MORALE_FIGHTER), List.of(FLAGSHIP)),
            new FirstRoundBattle(
                    "boosted strike force vs dread wall",
                    List.of(MORALE_FLAGSHIP, MORALE_CRUISER, PROTOTYPE_FIGHTER),
                    List.of(DREADNOUGHT, DREADNOUGHT, FIGHTER)),
            new FirstRoundBattle(
                    "morale war sun vs picket line",
                    List.of(MORALE_WAR_SUN),
                    List.of(DREADNOUGHT, CRUISER, FIGHTER, FIGHTER)),
            new FirstRoundBattle(
                    "both sides boosted",
                    List.of(MORALE_CRUISER_II, PROTOTYPE_FIGHTER),
                    List.of(MORALE_DREADNOUGHT, MORALE_FIGHTER)),
            new FirstRoundBattle(
                    "pre-damaged boosted sustainer",
                    List.of(DAMAGED_MORALE_DREADNOUGHT, CRUISER),
                    List.of(MORALE_FLAGSHIP)));

    @Test
    void monteCarloAgreesWithExactSolverForFirstRoundModifiedBattles() {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < FIRST_ROUND_BATTLES.size(); i++) {
            FirstRoundBattle battle = FIRST_ROUND_BATTLES.get(i);

            ExactCombatSolver.ExactResult exact = ExactCombatSolver.solve(battle.attacker(), battle.defender());
            assertSolverSelfConsistent(exact, battle.name());

            CombatSimResult mc = CombatSimulator.simulate(
                    battle.attacker(), battle.defender(), ITERATIONS, new SplittableRandom(SEED_BASE ^ (0xF1257 + i)));

            check(
                    failures,
                    battle.name() + " attackerWin",
                    exact.attackerWinProbability(),
                    mc.attackerWinProbability());
            check(
                    failures,
                    battle.name() + " defenderWin",
                    exact.defenderWinProbability(),
                    mc.defenderWinProbability());
            check(failures, battle.name() + " draw", exact.drawProbability(), mc.drawProbability());

            double[] exactAtkSurvivors = exact.attackerSurvivorDistribution();
            double[] mcAtkSurvivors = mc.attackerSurvivorDistribution();
            for (int k = 0; k < exactAtkSurvivors.length; k++) {
                check(failures, battle.name() + " atkSurvivors=" + k, exactAtkSurvivors[k], mcAtkSurvivors[k]);
            }
            double[] exactDefSurvivors = exact.defenderSurvivorDistribution();
            double[] mcDefSurvivors = mc.defenderSurvivorDistribution();
            for (int k = 0; k < exactDefSurvivors.length; k++) {
                check(failures, battle.name() + " defSurvivors=" + k, exactDefSurvivors[k], mcDefSurvivors[k]);
            }
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    @Test
    void monteCarloAgreesWithExactSolverAcrossBattleGrid() {
        List<String> failures = new ArrayList<>();
        int battleIndex = 0;
        for (int a = 0; a < FLEETS.size(); a++) {
            for (int d = a; d < FLEETS.size(); d++) {
                List<SimUnit> attacker = FLEETS.get(a);
                List<SimUnit> defender = FLEETS.get(d);

                ExactCombatSolver.ExactResult exact = ExactCombatSolver.solve(attacker, defender);
                assertSolverSelfConsistent(exact, a + " vs " + d);

                CombatSimResult mc = CombatSimulator.simulate(
                        attacker, defender, ITERATIONS, new SplittableRandom(SEED_BASE + battleIndex));

                String battle = "fleet " + a + " vs fleet " + d;
                check(failures, battle + " attackerWin", exact.attackerWinProbability(), mc.attackerWinProbability());
                check(failures, battle + " defenderWin", exact.defenderWinProbability(), mc.defenderWinProbability());
                check(failures, battle + " draw", exact.drawProbability(), mc.drawProbability());

                double[] exactAtkSurvivors = exact.attackerSurvivorDistribution();
                double[] mcAtkSurvivors = mc.attackerSurvivorDistribution();
                for (int k = 0; k < exactAtkSurvivors.length; k++) {
                    check(failures, battle + " atkSurvivors=" + k, exactAtkSurvivors[k], mcAtkSurvivors[k]);
                }
                double[] exactDefSurvivors = exact.defenderSurvivorDistribution();
                double[] mcDefSurvivors = mc.defenderSurvivorDistribution();
                for (int k = 0; k < exactDefSurvivors.length; k++) {
                    check(failures, battle + " defSurvivors=" + k, exactDefSurvivors[k], mcDefSurvivors[k]);
                }
                battleIndex++;
            }
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    private static void check(List<String> failures, String label, double exact, double estimate) {
        double tolerance = fiveSigmaTolerance(exact);
        double deviation = Math.abs(estimate - exact);
        if (deviation > tolerance) {
            failures.add(label + ": exact=" + exact + " mc=" + estimate + " |diff|=" + deviation + " tol=" + tolerance);
        }
    }

    /** Bernstein bound at the 5-sigma exponent: 5*stderr + small-p correction (see class doc). */
    private static double fiveSigmaTolerance(double p) {
        return 5.0 * Math.sqrt(p * (1.0 - p) / ITERATIONS) + 25.0 / (3.0 * ITERATIONS);
    }

    private static void assertSolverSelfConsistent(ExactCombatSolver.ExactResult exact, String battle) {
        assertEquals(
                1.0,
                exact.attackerWinProbability() + exact.defenderWinProbability() + exact.drawProbability(),
                1e-9,
                () -> "solver probabilities must sum to 1 for " + battle);
        double atkSurvivorsAtLeastOne = 0;
        double[] atkSurvivors = exact.attackerSurvivorDistribution();
        for (int k = 1; k < atkSurvivors.length; k++) {
            atkSurvivorsAtLeastOne += atkSurvivors[k];
        }
        assertEquals(
                exact.attackerWinProbability(),
                atkSurvivorsAtLeastOne,
                1e-9,
                () -> "attacker survives iff attacker wins, for " + battle);
        double defSurvivorsAtLeastOne = 0;
        double[] defSurvivors = exact.defenderSurvivorDistribution();
        for (int k = 1; k < defSurvivors.length; k++) {
            defSurvivorsAtLeastOne += defSurvivors[k];
        }
        assertEquals(
                exact.defenderWinProbability(),
                defSurvivorsAtLeastOne,
                1e-9,
                () -> "defender survives iff defender wins, for " + battle);
    }
}
