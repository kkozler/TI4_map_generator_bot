package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Sanity checks for the test-only opener solver itself, against hand-computed closed forms and
 * manually mixed {@link ExactCombatSolver} branches — an oracle for the oracle, so opener-solver
 * bugs cannot silently validate matching engine bugs.
 */
class ExactOpenerSolverTest {

    private static SimUnit fighter(int dice, int hitsOn, double cost) {
        return new SimUnit(dice, hitsOn, false, false, true, true, cost);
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

    @Test
    void singleUnboundScoDieMatchesTheHandComputedClosedForm() {
        // 1 PDS die @6 (p = 0.5) at a lone 1-die attacker: half the time the attacker dies
        // before combat (defender wins outright), otherwise the plain 1v1 closed form applies
        // with pa = 0.2 (hits on 9), pb = 0.4 (hits on 7), r = 1 - (1-pa)(1-pb).
        double pa = 0.2;
        double pb = 0.4;
        double r = 1 - (1 - pa) * (1 - pb);

        ExactCombatSolver.ExactResult result = ExactOpenerSolver.solve(
                List.of(new SimUnit(1, 9, false, 1)),
                List.of(new SimUnit(1, 7, false, 2)),
                List.of(sco(true, unbound(1, 6))));

        assertEquals(0.5 * pa * (1 - pb) / r, result.attackerWinProbability(), 1e-12);
        assertEquals(0.5 + 0.5 * (1 - pa) * pb / r, result.defenderWinProbability(), 1e-12);
        assertEquals(0.5 * pa * pb / r, result.drawProbability(), 1e-12);
        assertEquals(result.attackerWinProbability(), result.attackerSurvivorDistribution()[1], 1e-12);
        assertEquals(1 - result.attackerWinProbability(), result.attackerSurvivorDistribution()[0], 1e-12);
        assertEquals(result.defenderWinProbability(), result.defenderSurvivorDistribution()[1], 1e-12);
        assertEquals(1 - result.defenderWinProbability(), result.defenderSurvivorDistribution()[0], 1e-12);
    }

    @Test
    void afbVolleyCanOnlyKillTheFighterAndExcessIsDiscarded() {
        // 2 AFB dice @6 at [fighter, cruiser]: P(>= 1 hit) = 0.75 removes exactly the fighter
        // (a second hit is discarded — the cruiser is never a legal AFB target), so the result
        // is the exact mixture of the two plain sub-battles.
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        List<SimUnit> fullDefender = List.of(fighter(1, 9, 0.5), new SimUnit(1, 7, false, 2));
        List<SimUnit> cruiserOnly = List.of(new SimUnit(1, 7, false, 2));

        ExactCombatSolver.ExactResult withOpeners =
                ExactOpenerSolver.solve(attacker, fullDefender, List.of(afb(false, unbound(2, 6))));

        ExactCombatSolver.ExactResult intact = ExactCombatSolver.solve(attacker, fullDefender);
        ExactCombatSolver.ExactResult fighterDead = ExactCombatSolver.solve(attacker, cruiserOnly);
        assertEquals(
                0.25 * intact.attackerWinProbability() + 0.75 * fighterDead.attackerWinProbability(),
                withOpeners.attackerWinProbability(),
                1e-12);
        assertEquals(
                0.25 * intact.defenderWinProbability() + 0.75 * fighterDead.defenderWinProbability(),
                withOpeners.defenderWinProbability(),
                1e-12);
        assertEquals(
                0.25 * intact.drawProbability() + 0.75 * fighterDead.drawProbability(),
                withOpeners.drawProbability(),
                1e-12);
        for (int k = 0; k < withOpeners.defenderSurvivorDistribution().length; k++) {
            double fighterDeadMass = k < fighterDead.defenderSurvivorDistribution().length
                    ? fighterDead.defenderSurvivorDistribution()[k]
                    : 0;
            assertEquals(
                    0.25 * intact.defenderSurvivorDistribution()[k] + 0.75 * fighterDeadMass,
                    withOpeners.defenderSurvivorDistribution()[k],
                    1e-12,
                    "defender survivors=" + k);
        }
    }

    @Test
    void emptyVolleyListMatchesThePlainSolverExactly() {
        List<SimUnit> attacker = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2), fighter(1, 9, 0.5));
        List<SimUnit> defender = List.of(new SimUnit(2, 7, true, 8), fighter(1, 9, 0.5));

        ExactCombatSolver.ExactResult plain = ExactCombatSolver.solve(attacker, defender);
        ExactCombatSolver.ExactResult withOpeners = ExactOpenerSolver.solve(attacker, defender, List.of());

        assertEquals(plain.attackerWinProbability(), withOpeners.attackerWinProbability(), 1e-12);
        assertEquals(plain.defenderWinProbability(), withOpeners.defenderWinProbability(), 1e-12);
        assertEquals(plain.drawProbability(), withOpeners.drawProbability(), 1e-12);
        assertArrayEquals(plain.attackerSurvivorDistribution(), withOpeners.attackerSurvivorDistribution(), 1e-12);
        assertArrayEquals(plain.defenderSurvivorDistribution(), withOpeners.defenderSurvivorDistribution(), 1e-12);
    }

    @Test
    void afbAgainstAFighterlessFleetIsExactlyANoOp() {
        List<SimUnit> attacker = List.of(new SimUnit(1, 9, false, 1), new SimUnit(1, 7, false, 2));
        List<SimUnit> defender = List.of(new SimUnit(1, 5, true, 4), new SimUnit(1, 7, false, 2));

        ExactCombatSolver.ExactResult plain = ExactCombatSolver.solve(attacker, defender);
        ExactCombatSolver.ExactResult withAfb = ExactOpenerSolver.solve(
                attacker, defender, List.of(afb(false, unbound(3, 6)), afb(true, unbound(3, 6))));

        assertEquals(plain.attackerWinProbability(), withAfb.attackerWinProbability(), 1e-12);
        assertEquals(plain.defenderWinProbability(), withAfb.defenderWinProbability(), 1e-12);
        assertEquals(plain.drawProbability(), withAfb.drawProbability(), 1e-12);
        assertArrayEquals(plain.attackerSurvivorDistribution(), withAfb.attackerSurvivorDistribution(), 1e-12);
        assertArrayEquals(plain.defenderSurvivorDistribution(), withAfb.defenderSurvivorDistribution(), 1e-12);
    }

    @Test
    void scoKillingTheBoundAfbShooterSuppressesItsAfbDice() {
        // Attacker: lone destroyer (p = 0.2) carrying 2 AFB dice @6. Defender: lone fighter
        // (p = 0.2) backed by 1 unbound PDS die @6. Fully hand-computed:
        //   SCO hits (0.5): destroyer dead; bound AFB rolls nothing -> defender wins outright.
        //   SCO misses (0.5): AFB >= 1 hit (0.75) kills the fighter -> attacker wins outright;
        //     AFB misses (0.25): symmetric 1v1, r = 1 - 0.8^2 = 0.36 -> win 4/9 each, draw 1/9.
        List<SimUnit> attacker = List.of(new SimUnit(1, 9, false, 1));
        List<SimUnit> defender = List.of(fighter(1, 9, 0.5));

        ExactCombatSolver.ExactResult bound = ExactOpenerSolver.solve(
                attacker, defender, List.of(sco(true, unbound(1, 6)), afb(false, new SimVolleyUnit(2, 6, 0))));

        assertEquals(0.375 + 0.125 * 4 / 9, bound.attackerWinProbability(), 1e-12);
        assertEquals(0.5 + 0.125 * 4 / 9, bound.defenderWinProbability(), 1e-12);
        assertEquals(0.125 / 9, bound.drawProbability(), 1e-12);

        // The unbound equivalent fires its AFB even after the destroyer dies, so the SCO-hit
        // branch becomes 0.75 mutual wipe (draw) + 0.25 defender win instead of a certain
        // defender win. The attacker's own odds are untouched.
        ExactCombatSolver.ExactResult unboundShooter = ExactOpenerSolver.solve(
                attacker, defender, List.of(sco(true, unbound(1, 6)), afb(false, unbound(2, 6))));

        assertEquals(bound.attackerWinProbability(), unboundShooter.attackerWinProbability(), 1e-12);
        assertEquals(0.125 + 0.125 * 4 / 9, unboundShooter.defenderWinProbability(), 1e-12);
        assertEquals(0.375 + 0.125 / 9, unboundShooter.drawProbability(), 1e-12);
        assertTrue(
                bound.defenderWinProbability() > unboundShooter.defenderWinProbability(),
                "killing the bound AFB carrier must help the defender");
    }

    @Test
    void certainScoHitsFollowThePolicyAssignmentRules() {
        List<SimUnit> attacker = List.of(new SimUnit(1, 7, false, 2));
        SimUnit destroyer = new SimUnit(1, 9, false, 1);
        SimUnit mech = new SimUnit(1, 6, true, false, false, false, 2);
        SimUnit cruiser = new SimUnit(1, 7, false, 2);

        // One certain hit (@1, p = 1) without Graviton kills the cheapest ship: the fighter.
        ExactCombatSolver.ExactResult plainPolicy = ExactOpenerSolver.solve(
                attacker, List.of(fighter(1, 9, 0.5), destroyer), List.of(sco(false, unbound(1, 1))));
        assertMatchesPaddedSubBattle(plainPolicy, ExactCombatSolver.solve(attacker, List.of(destroyer)));

        // The same hit with Graviton kills fighters last: the destroyer dies instead.
        ExactCombatSolver.ExactResult gravitonPolicy = ExactOpenerSolver.solve(
                attacker, List.of(fighter(1, 9, 0.5), destroyer), List.of(scoGraviton(false, unbound(1, 1))));
        assertMatchesPaddedSubBattle(gravitonPolicy, ExactCombatSolver.solve(attacker, List.of(fighter(1, 9, 0.5))));

        // A certain hit on a lone dreadnought is sustained, and the spent sustain carries into
        // round 1 as a startsDamaged unit.
        ExactCombatSolver.ExactResult sustained = ExactOpenerSolver.solve(
                attacker, List.of(new SimUnit(1, 5, true, 4)), List.of(sco(false, unbound(1, 1))));
        assertMatchesPaddedSubBattle(
                sustained, ExactCombatSolver.solve(attacker, List.of(new SimUnit(1, 5, true, true, 4))));

        // Two certain hits on [mech, cruiser]: the mech neither sustains nor dies to Space
        // Cannon, so the cruiser dies and the second hit is discarded.
        ExactCombatSolver.ExactResult mechUntouched =
                ExactOpenerSolver.solve(attacker, List.of(mech, cruiser), List.of(sco(false, unbound(2, 1))));
        assertMatchesPaddedSubBattle(mechUntouched, ExactCombatSolver.solve(attacker, List.of(mech)));
    }

    /** Asserts the opener result equals a single deterministic sub-battle, histograms zero-padded. */
    private static void assertMatchesPaddedSubBattle(
            ExactCombatSolver.ExactResult actual, ExactCombatSolver.ExactResult expected) {
        assertEquals(expected.attackerWinProbability(), actual.attackerWinProbability(), 1e-12);
        assertEquals(expected.defenderWinProbability(), actual.defenderWinProbability(), 1e-12);
        assertEquals(expected.drawProbability(), actual.drawProbability(), 1e-12);
        for (int k = 0; k < actual.attackerSurvivorDistribution().length; k++) {
            double expectedMass =
                    k < expected.attackerSurvivorDistribution().length ? expected.attackerSurvivorDistribution()[k] : 0;
            assertEquals(expectedMass, actual.attackerSurvivorDistribution()[k], 1e-12, "attacker survivors=" + k);
        }
        for (int k = 0; k < actual.defenderSurvivorDistribution().length; k++) {
            double expectedMass =
                    k < expected.defenderSurvivorDistribution().length ? expected.defenderSurvivorDistribution()[k] : 0;
            assertEquals(expectedMass, actual.defenderSurvivorDistribution()[k], 1e-12, "defender survivors=" + k);
        }
    }
}
