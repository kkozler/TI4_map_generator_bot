package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Testing layer 3 for the milestone-8 ground mode: the Monte Carlo engine in
 * {@link SimCombatKind#GROUND} must agree with the independent exact solvers across (a) a grid
 * of plain infantry/mech ground-round battles ({@link ExactCombatSolver}) and (b) a grid of
 * effect-free invasion pipelines — Bombardment volley, Space Cannon Defence volley (bound and
 * unbound shooters), then ground rounds ({@link ExactOpenerSolver} with its milestone-8
 * GROUND_ALL arm).
 *
 * <p><b>Why {@link ExactCombatSolver} needs no GROUND change:</b> the grids contain only
 * infantry-class units (cost 0.5–1, no tags) and mechs (cost 2, {@link SimUnitTags#MECH}) — no
 * structure fodder, no committed fighters. On that domain the engine's ground kill tiers
 * (infantry class first, mechs last, cheapest within tier, input-order ties) coincide exactly
 * with the solver's plain cheapest-first order, its sustain pass (highest-cost undamaged
 * sustainer, no ship gate — {@code SolverSide.applyDamage}) is already class-blind like the
 * ground rule, and with no fodder the engine's non-fodder termination and survivor histograms
 * equal the plain alive counts. The same argument covers the sub-battles
 * {@link ExactOpenerSolver} hands to it after the volleys.
 *
 * <p>Tolerances follow {@link CombatSimulatorExactAgreementTest} exactly: the Bernstein
 * inversion at the 5-sigma exponent, 5*sqrt(p(1-p)/n) + 25/(3n), with fixed seeds — fully
 * deterministic, no retry loops.
 */
class CombatSimulatorGroundAgreementTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED_BASE = 0x6D_0DD5_B0A2L;

    // Ground participants: non-ship, non-fighter. Infantry-class costs stay strictly below mech
    // costs so the ground kill tiers coincide with cost order (see the class doc).
    private static final SimUnit INFANTRY = new SimUnit(1, 8, 8, false, false, false, false, 0.5, 0);
    private static final SimUnit SPEC_OPS = new SimUnit(1, 7, 7, false, false, false, false, 0.5, 0);
    private static final SimUnit ELITE_INFANTRY = new SimUnit(1, 6, 6, false, false, false, false, 1, 0);
    private static final SimUnit MECH = new SimUnit(1, 6, 6, true, false, false, false, 2, SimUnitTags.MECH);
    private static final SimUnit DAMAGED_MECH = new SimUnit(1, 6, 6, true, true, false, false, 2, SimUnitTags.MECH);

    private static final List<List<SimUnit>> GROUND_FORCES = List.of(
            List.of(INFANTRY),
            List.of(SPEC_OPS, INFANTRY),
            List.of(MECH),
            List.of(MECH, INFANTRY, INFANTRY),
            List.of(DAMAGED_MECH, SPEC_OPS),
            List.of(MECH, MECH, ELITE_INFANTRY),
            List.of(INFANTRY, INFANTRY, INFANTRY, INFANTRY));

    @Test
    void groundRoundsAgreeWithTheExactSolverAcrossTheInfantryMechGrid() {
        List<String> failures = new ArrayList<>();
        int battleIndex = 0;
        for (int a = 0; a < GROUND_FORCES.size(); a++) {
            for (int d = a; d < GROUND_FORCES.size(); d++) {
                List<SimUnit> attacker = GROUND_FORCES.get(a);
                List<SimUnit> defender = GROUND_FORCES.get(d);

                ExactCombatSolver.ExactResult exact = ExactCombatSolver.solve(attacker, defender);
                assertSolverSelfConsistent(exact, "force " + a + " vs force " + d);

                CombatSimResult mc = CombatSimulator.simulate(
                        SimCombatKind.GROUND,
                        attacker,
                        defender,
                        List.of(),
                        SimSideEffects.NONE,
                        SimSideEffects.NONE,
                        ITERATIONS,
                        new SplittableRandom(SEED_BASE + battleIndex));

                checkAll(failures, "force " + a + " vs force " + d, exact, mc);
                battleIndex++;
            }
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    private record Config(String name, List<SimUnit> attacker, List<SimUnit> defender, List<SimVolley> volleys) {}

    // The invasion grid: landing parties (attackers) vs garrisons (defenders) under bombardment
    // volleys (hit the defender), Space Cannon Defence volleys (hit the attacker; the engine
    // resolves BOMBARDMENT before SPACE_CANNON_DEFENSE, so a bound SCD shooter can be silenced),
    // or both. Covers a >= 3x3 attacker-by-defender composition grid.
    private static final List<Config> INVASION_CONFIGS = List.of(
            new Config(
                    "bombardment only",
                    List.of(INFANTRY, INFANTRY, INFANTRY),
                    List.of(INFANTRY, INFANTRY, MECH),
                    List.of(bombardment(unbound(3, 5)))),
            new Config(
                    "bombardment overkill",
                    List.of(INFANTRY, INFANTRY),
                    List.of(INFANTRY),
                    List.of(bombardment(unbound(4, 4)))),
            new Config(
                    "bombardment sustains the mech wall",
                    List.of(SPEC_OPS, SPEC_OPS),
                    List.of(MECH, MECH, INFANTRY),
                    List.of(bombardment(unbound(3, 5)))),
            new Config(
                    "SCD only, unbound",
                    List.of(INFANTRY, INFANTRY, MECH),
                    List.of(INFANTRY, INFANTRY),
                    List.of(spaceCannonDefense(unbound(2, 6)))),
            new Config(
                    "SCD wipes the landing party",
                    List.of(INFANTRY),
                    List.of(INFANTRY, MECH),
                    List.of(spaceCannonDefense(unbound(3, 3)))),
            new Config(
                    "bombardment can silence the bound SCD mech",
                    List.of(INFANTRY, INFANTRY, INFANTRY),
                    List.of(MECH, INFANTRY),
                    List.of(bombardment(unbound(4, 5)), spaceCannonDefense(new SimVolleyUnit(2, 6, 0)))),
            new Config(
                    "both volleys, sustain-heavy defender",
                    List.of(INFANTRY, INFANTRY, MECH),
                    List.of(MECH, MECH, INFANTRY),
                    List.of(bombardment(unbound(3, 5)), spaceCannonDefense(unbound(1, 5)))),
            new Config(
                    "damaged mech garrison",
                    List.of(SPEC_OPS, INFANTRY, INFANTRY),
                    List.of(DAMAGED_MECH, INFANTRY, INFANTRY),
                    List.of(bombardment(unbound(2, 6)), spaceCannonDefense(unbound(1, 6)))),
            new Config(
                    "big invasion, two SCD volleys assigned sequentially",
                    List.of(MECH, SPEC_OPS, INFANTRY, INFANTRY),
                    List.of(MECH, INFANTRY, INFANTRY, ELITE_INFANTRY),
                    List.of(
                            bombardment(unbound(3, 6)),
                            spaceCannonDefense(unbound(1, 6)),
                            spaceCannonDefense(new SimVolleyUnit(1, 5, 0)))),
            new Config(
                    "bombardment wipes the garrison before any round",
                    List.of(INFANTRY),
                    List.of(INFANTRY),
                    List.of(bombardment(unbound(3, 3)))));

    @Test
    void invasionPipelinesAgreeWithTheExactOpenerSolverAcrossTheConfigGrid() {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < INVASION_CONFIGS.size(); i++) {
            Config config = INVASION_CONFIGS.get(i);

            ExactCombatSolver.ExactResult exact =
                    ExactOpenerSolver.solve(config.attacker(), config.defender(), config.volleys());
            assertSolverSelfConsistent(exact, config.name());

            CombatSimResult mc = CombatSimulator.simulate(
                    SimCombatKind.GROUND,
                    config.attacker(),
                    config.defender(),
                    config.volleys(),
                    SimSideEffects.NONE,
                    SimSideEffects.NONE,
                    ITERATIONS,
                    new SplittableRandom(SEED_BASE ^ (0x1A5_0000L + i)));

            checkAll(failures, config.name(), exact, mc);
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    private static SimVolleyUnit unbound(int dice, int hitsOn) {
        return new SimVolleyUnit(dice, hitsOn, -1);
    }

    private static SimVolley bombardment(SimVolleyUnit... shooters) {
        return new SimVolley(SimPhase.BOMBARDMENT, false, SimAssignmentPolicy.GROUND_ALL, List.of(shooters));
    }

    private static SimVolley spaceCannonDefense(SimVolleyUnit... shooters) {
        return new SimVolley(SimPhase.SPACE_CANNON_DEFENSE, true, SimAssignmentPolicy.GROUND_ALL, List.of(shooters));
    }

    private static void checkAll(
            List<String> failures, String battle, ExactCombatSolver.ExactResult exact, CombatSimResult mc) {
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
    }

    private static void check(List<String> failures, String label, double exact, double estimate) {
        double tolerance = fiveSigmaTolerance(exact);
        double deviation = Math.abs(estimate - exact);
        if (deviation > tolerance) {
            failures.add(label + ": exact=" + exact + " mc=" + estimate + " |diff|=" + deviation + " tol=" + tolerance);
        }
    }

    /** Bernstein bound at the 5-sigma exponent, as derived in CombatSimulatorExactAgreementTest. */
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
