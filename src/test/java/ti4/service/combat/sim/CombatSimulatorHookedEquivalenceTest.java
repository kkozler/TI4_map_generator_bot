package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * Pins the Milestone 7 dispatch guarantee from the hooked side: the hooked loop, forced directly
 * through the package-private {@link CombatSimulator#simulateHooked} hook with
 * {@link SimSideEffects#NONE} on both sides, must produce results identical to the legacy loop
 * for the same seed — across the Milestone 1 fleet-grid catalogue, the first-round-modified
 * battles, and opener-volley battles. Without this test, the {@code hasHookContent} dispatch
 * could mask a hooked-path divergence (no-effects requests would simply never reach it).
 *
 * <p>Identical seeds are the whole point: both loops must consume the same dice stream in the
 * same order, so every counter of the two {@link CombatSimResult}s must match exactly — this is
 * an exact test, not a statistical one.
 */
class CombatSimulatorHookedEquivalenceTest {

    private static final int ITERATIONS = 50_000;
    private static final long SEED_BASE = 0x5EEDFACEL;

    private static final SimUnit FIGHTER = new SimUnit(1, 9, false, 0.5);
    private static final SimUnit DESTROYER = new SimUnit(1, 9, false, 1);
    private static final SimUnit CRUISER = new SimUnit(1, 7, false, 2);
    private static final SimUnit CRUISER_II = new SimUnit(1, 6, false, 2);
    private static final SimUnit DREADNOUGHT = new SimUnit(1, 5, true, 4);
    private static final SimUnit FLAGSHIP = new SimUnit(2, 7, true, 8);
    private static final SimUnit WAR_SUN = new SimUnit(3, 3, true, 12);

    // The Milestone 1 fleet-grid catalogue (CombatSimulatorExactAgreementTest.FLEETS).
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

    private static final SimUnit MORALE_DREADNOUGHT = new SimUnit(1, 5, 4, true, false, false, true, 4);
    private static final SimUnit PROTOTYPE_FIGHTER = new SimUnit(1, 9, 7, false, false, true, true, 0.5);
    private static final SimUnit DAMAGED_MORALE_DREADNOUGHT = new SimUnit(1, 5, 4, true, true, false, true, 4);
    private static final SimUnit MORALE_FLAGSHIP = new SimUnit(2, 7, 6, true, false, false, true, 8);

    @Test
    void hookedLoopWithNoEffectsMatchesLegacyAcrossFleetGrid() {
        int battleIndex = 0;
        for (int a = 0; a < FLEETS.size(); a++) {
            for (int d = a; d < FLEETS.size(); d++) {
                assertHookedMatchesLegacy(
                        "fleet " + a + " vs fleet " + d,
                        FLEETS.get(a),
                        FLEETS.get(d),
                        List.of(),
                        SEED_BASE + battleIndex);
                battleIndex++;
            }
        }
    }

    @Test
    void hookedLoopWithNoEffectsMatchesLegacyForFirstRoundModifiedBattles() {
        assertHookedMatchesLegacy(
                "morale dread escort vs flagship",
                List.of(MORALE_DREADNOUGHT, PROTOTYPE_FIGHTER),
                List.of(FLAGSHIP),
                List.of(),
                SEED_BASE ^ 0xF157);
        assertHookedMatchesLegacy(
                "pre-damaged boosted sustainer",
                List.of(DAMAGED_MORALE_DREADNOUGHT, CRUISER),
                List.of(MORALE_FLAGSHIP),
                List.of(),
                SEED_BASE ^ 0xF158);
    }

    @Test
    void hookedLoopWithNoEffectsMatchesLegacyThroughOpenerVolleys() {
        // Both opener phases, both target sides, a bound AFB shooter, sustainers on both sides
        // and the Graviton fighters-last policy — every hooked volley-assignment branch runs.
        List<SimUnit> attacker = List.of(DESTROYER, DREADNOUGHT, FIGHTER, FIGHTER);
        List<SimUnit> defender = List.of(FLAGSHIP, FIGHTER, FIGHTER);
        List<SimVolley> volleys = List.of(
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        true,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyUnit(2, 6, -1))),
                new SimVolley(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        false,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST,
                        List.of(new SimVolleyUnit(1, 6, -1))),
                new SimVolley(
                        SimPhase.ANTI_FIGHTER_BARRAGE,
                        false,
                        SimAssignmentPolicy.AFB_FIGHTERS_ONLY,
                        List.of(new SimVolleyUnit(2, 9, 0))));
        assertHookedMatchesLegacy("opener battle", attacker, defender, volleys, SEED_BASE ^ 0xAFB);
    }

    private static void assertHookedMatchesLegacy(
            String battle, List<SimUnit> attacker, List<SimUnit> defender, List<SimVolley> volleys, long seed) {
        CombatSimResult legacy =
                CombatSimulator.simulate(attacker, defender, volleys, ITERATIONS, new SplittableRandom(seed));
        CombatSimResult hooked = CombatSimulator.simulateHooked(
                attacker,
                defender,
                volleys,
                SimSideEffects.NONE,
                SimSideEffects.NONE,
                ITERATIONS,
                new SplittableRandom(seed));

        assertEquals(legacy.iterations(), hooked.iterations(), () -> battle + ": iterations");
        assertEquals(legacy.attackerWins(), hooked.attackerWins(), () -> battle + ": attackerWins");
        assertEquals(legacy.defenderWins(), hooked.defenderWins(), () -> battle + ": defenderWins");
        assertEquals(legacy.draws(), hooked.draws(), () -> battle + ": draws");
        assertArrayEquals(
                legacy.attackerSurvivorCounts(),
                hooked.attackerSurvivorCounts(),
                battle + ": attacker survivor histogram");
        assertArrayEquals(
                legacy.defenderSurvivorCounts(),
                hooked.defenderSurvivorCounts(),
                battle + ": defender survivor histogram");
    }
}
