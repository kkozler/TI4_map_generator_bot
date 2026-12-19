package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Testing layer 3 for the Milestone 3 opener volleys: the Monte Carlo engine must agree with the
 * independent {@link ExactOpenerSolver} across a grid of small battles covering Space Cannon
 * Offense (plain and Graviton assignment, unidirectional and bidirectional, wipe-heavy),
 * Anti-Fighter Barrage (bound and unbound shooters, both directions, overkill), their
 * combination (Space Cannon killing a bound AFB carrier), pre-damaged sustainers, and mechs.
 *
 * <p>Tolerances follow {@link CombatSimulatorExactAgreementTest} exactly: the Bernstein
 * inversion at the 5-sigma exponent, 5*sqrt(p(1-p)/n) + 25/(3n), with fixed seeds — fully
 * deterministic, no retry loops.
 */
class CombatSimulatorOpenerAgreementTest {

    private static final int ITERATIONS = 100_000;
    private static final long SEED_BASE = 0xAFB_05C0L;

    private static final SimUnit FIGHTER = new SimUnit(1, 9, false, false, true, true, 0.5);
    private static final SimUnit DESTROYER = new SimUnit(1, 9, false, 1);
    private static final SimUnit CRUISER = new SimUnit(1, 7, false, 2);
    private static final SimUnit CRUISER_II = new SimUnit(1, 6, false, 2);
    private static final SimUnit DREADNOUGHT = new SimUnit(1, 5, true, 4);
    private static final SimUnit DAMAGED_DREADNOUGHT = new SimUnit(1, 5, true, true, 4);
    private static final SimUnit FLAGSHIP = new SimUnit(2, 7, true, 8);
    private static final SimUnit MECH = new SimUnit(1, 6, true, false, false, false, 2);
    // First-round-modified attackers (declared Morale Boost / Fighter Prototype): the opener
    // volleys precede combat round 1, so a sustainer damaged — or a fleet thinned — by Space
    // Cannon must still roll its boosted first combat round in every surviving branch.
    private static final SimUnit MORALE_DREADNOUGHT = new SimUnit(1, 5, 4, true, false, false, true, 4);
    private static final SimUnit PROTOTYPE_FIGHTER = new SimUnit(1, 9, 7, false, false, true, true, 0.5);

    private static final List<SimUnit> MORALE_ESCORT = List.of(MORALE_DREADNOUGHT, PROTOTYPE_FIGHTER, FIGHTER);

    private static final List<SimUnit> RAIDING_PARTY = List.of(DESTROYER, DESTROYER, CRUISER);
    private static final List<SimUnit> DREAD_ESCORT = List.of(DREADNOUGHT, FIGHTER, FIGHTER);
    private static final List<SimUnit> BIG_FLEET = List.of(FLAGSHIP, CRUISER, FIGHTER, FIGHTER);
    private static final List<SimUnit> SMALL_MIXED = List.of(CRUISER_II, DESTROYER, FIGHTER);
    private static final List<SimUnit> DAMAGED_LINE = List.of(DAMAGED_DREADNOUGHT, CRUISER, FIGHTER);
    private static final List<SimUnit> PICKET = List.of(DREADNOUGHT, FIGHTER);
    private static final List<SimUnit> CARRIER_WING = List.of(CRUISER, FIGHTER, FIGHTER, FIGHTER);
    private static final List<SimUnit> DOUBLE_DREAD = List.of(DREADNOUGHT, DREADNOUGHT, FIGHTER, FIGHTER);
    private static final List<SimUnit> MECH_GUARD = List.of(MECH, CRUISER, FIGHTER);
    private static final List<SimUnit> FIGHTER_SCREEN = List.of(FIGHTER, FIGHTER);
    private static final List<SimUnit> LONE_PAIR = List.of(DESTROYER, FIGHTER);

    private record Config(String name, List<SimUnit> attacker, List<SimUnit> defender, List<SimVolley> volleys) {}

    private static final List<Config> CONFIGS = List.of(
            new Config("no openers", DREAD_ESCORT, PICKET, List.of()),
            new Config("2 SCO dice vs attacker", DREAD_ESCORT, PICKET, List.of(sco(true, unbound(2, 6)))),
            new Config("4 SCO dice vs attacker", BIG_FLEET, DOUBLE_DREAD, List.of(sco(true, unbound(4, 6)))),
            new Config(
                    "4 SCO dice vs attacker, graviton",
                    BIG_FLEET,
                    DOUBLE_DREAD,
                    List.of(scoGraviton(true, unbound(4, 6)))),
            new Config(
                    "2 SCO dice graviton vs fighter screen",
                    CARRIER_WING,
                    PICKET,
                    List.of(scoGraviton(true, unbound(2, 6)))),
            new Config(
                    "bidirectional SCO",
                    SMALL_MIXED,
                    DOUBLE_DREAD,
                    List.of(sco(true, unbound(2, 6)), sco(false, unbound(1, 6)))),
            new Config("wipe-heavy SCO vs small attacker", LONE_PAIR, PICKET, List.of(sco(true, unbound(4, 4)))),
            new Config(
                    "two SCO volleys assigned sequentially",
                    DREAD_ESCORT,
                    PICKET,
                    List.of(sco(true, unbound(1, 6)), sco(true, unbound(2, 6)))),
            new Config(
                    "3 SCO dice vs sustain-heavy attacker", DOUBLE_DREAD, BIG_FLEET, List.of(sco(true, unbound(3, 6)))),
            new Config(
                    "3 bound AFB dice vs defender",
                    RAIDING_PARTY,
                    CARRIER_WING,
                    List.of(afb(false, new SimVolleyUnit(2, 6, 0), new SimVolleyUnit(1, 6, 1)))),
            new Config(
                    "3 bound AFB dice vs attacker",
                    DREAD_ESCORT,
                    PICKET,
                    List.of(afb(true, new SimVolleyUnit(3, 6, 0)))),
            new Config(
                    "bound AFB in both directions",
                    SMALL_MIXED,
                    CARRIER_WING,
                    List.of(afb(false, new SimVolleyUnit(2, 6, 1)), afb(true, new SimVolleyUnit(2, 6, 0)))),
            new Config(
                    "AFB overkill vs fighter screen", DREAD_ESCORT, FIGHTER_SCREEN, List.of(afb(false, unbound(4, 6)))),
            new Config(
                    "SCO can kill the bound AFB carriers",
                    RAIDING_PARTY,
                    CARRIER_WING,
                    List.of(
                            sco(true, unbound(2, 6)),
                            afb(false, new SimVolleyUnit(2, 6, 0), new SimVolleyUnit(2, 6, 1)))),
            new Config(
                    "graviton SCO plus bound AFB",
                    SMALL_MIXED,
                    CARRIER_WING,
                    List.of(scoGraviton(true, unbound(3, 6)), afb(false, new SimVolleyUnit(2, 6, 1)))),
            new Config(
                    "phases out of list order",
                    SMALL_MIXED,
                    PICKET,
                    List.of(
                            afb(false, new SimVolleyUnit(2, 6, 1)),
                            sco(true, unbound(2, 6)),
                            sco(false, unbound(1, 6)))),
            new Config("pre-damaged sustainer plus SCO", DAMAGED_LINE, PICKET, List.of(sco(true, unbound(2, 6)))),
            new Config("mech guard plus SCO", MECH_GUARD, PICKET, List.of(sco(true, unbound(3, 6)))),
            new Config(
                    "SCO vs first-round-boosted attacker", MORALE_ESCORT, PICKET, List.of(sco(true, unbound(2, 6)))));

    @Test
    void monteCarloAgreesWithExactOpenerSolverAcrossConfigGrid() {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < CONFIGS.size(); i++) {
            Config config = CONFIGS.get(i);

            ExactCombatSolver.ExactResult exact =
                    ExactOpenerSolver.solve(config.attacker(), config.defender(), config.volleys());
            assertSolverSelfConsistent(exact, config.name());

            CombatSimResult mc = CombatSimulator.simulate(
                    config.attacker(),
                    config.defender(),
                    config.volleys(),
                    ITERATIONS,
                    new SplittableRandom(SEED_BASE + i));

            check(
                    failures,
                    config.name() + " attackerWin",
                    exact.attackerWinProbability(),
                    mc.attackerWinProbability());
            check(
                    failures,
                    config.name() + " defenderWin",
                    exact.defenderWinProbability(),
                    mc.defenderWinProbability());
            check(failures, config.name() + " draw", exact.drawProbability(), mc.drawProbability());

            double[] exactAtkSurvivors = exact.attackerSurvivorDistribution();
            double[] mcAtkSurvivors = mc.attackerSurvivorDistribution();
            for (int k = 0; k < exactAtkSurvivors.length; k++) {
                check(failures, config.name() + " atkSurvivors=" + k, exactAtkSurvivors[k], mcAtkSurvivors[k]);
            }
            double[] exactDefSurvivors = exact.defenderSurvivorDistribution();
            double[] mcDefSurvivors = mc.defenderSurvivorDistribution();
            for (int k = 0; k < exactDefSurvivors.length; k++) {
                check(failures, config.name() + " defSurvivors=" + k, exactDefSurvivors[k], mcDefSurvivors[k]);
            }
        }
        assertTrue(
                failures.isEmpty(),
                () -> failures.size() + " deviations beyond 5-sigma:\n" + String.join("\n", failures));
    }

    private static SimVolleyUnit unbound(int dice, int hitsOn) {
        return new SimVolleyUnit(dice, hitsOn, -1);
    }

    private static SimVolley sco(boolean targetsAttacker, SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                targetsAttacker,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                List.of(shooters));
    }

    private static SimVolley scoGraviton(boolean targetsAttacker, SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.SPACE_CANNON_OFFENSE,
                targetsAttacker,
                SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST,
                List.of(shooters));
    }

    private static SimVolley afb(boolean targetsAttacker, SimVolleyUnit... shooters) {
        return new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE,
                targetsAttacker,
                SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                List.of(shooters));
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

    private static void assertSolverSelfConsistent(ExactCombatSolver.ExactResult exact, String config) {
        assertEquals(
                1.0,
                exact.attackerWinProbability() + exact.defenderWinProbability() + exact.drawProbability(),
                1e-9,
                () -> "solver probabilities must sum to 1 for " + config);
        double atkSurvivorsAtLeastOne = 0;
        double[] atkSurvivors = exact.attackerSurvivorDistribution();
        for (int k = 1; k < atkSurvivors.length; k++) {
            atkSurvivorsAtLeastOne += atkSurvivors[k];
        }
        assertEquals(
                exact.attackerWinProbability(),
                atkSurvivorsAtLeastOne,
                1e-9,
                () -> "attacker survives iff attacker wins, for " + config);
        double defSurvivorsAtLeastOne = 0;
        double[] defSurvivors = exact.defenderSurvivorDistribution();
        for (int k = 1; k < defSurvivors.length; k++) {
            defSurvivorsAtLeastOne += defSurvivors[k];
        }
        assertEquals(
                exact.defenderWinProbability(),
                defSurvivorsAtLeastOne,
                1e-9,
                () -> "defender survives iff defender wins, for " + config);
    }
}
