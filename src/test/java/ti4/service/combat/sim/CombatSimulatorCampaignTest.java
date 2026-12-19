package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * The campaign runner's decomposition oracles, cross-binding scripts and composition oracle
 * (milestone 8, decision 6 — see the campaign contract on {@link CombatSimulator}):
 *
 * <ul>
 *   <li>a campaign without a space leg is byte-for-byte a standalone invasion per seed;
 *   <li>a guaranteed-space-win campaign (empty space defender, nothing shooting) is byte-for-byte
 *       a standalone invasion per seed, cross-bindings and all;
 *   <li>a guaranteed space loss takes no planet and consumes ZERO invasion dice (scripted);
 *   <li>a space battle that kills the only bombarder silences the bombardment volley (scripted),
 *       and surviving bombarders scale the bombardment dice (scripted);
 *   <li>the uncontested gauntlet leg never blocks the invasion, even when its volleys wipe the
 *       fleet, and its casualties still silence cross-bound shooters (scripted);
 *   <li>on a tiny configuration, the joint Monte Carlo planet-taken probability matches the
 *       exact decomposition — closed-form 1v1 space odds × the invasion exact solver — at 5σ.
 * </ul>
 */
class CombatSimulatorCampaignTest {

    private static final SimSideEffects NONE = SimSideEffects.NONE;

    // --- hand-built spec vocabulary -------------------------------------------------------

    private static SimUnitGroup ship(String unitId, int quantity, int diceCount, int hitsOn, double cost) {
        return new SimUnitGroup(unitId, unitId, quantity, diceCount, 0, hitsOn, false, 0, cost);
    }

    private static SimUnitGroup infantry(String unitId, int quantity, int hitsOn) {
        return new SimUnitGroup(unitId, unitId, quantity, 1, 0, hitsOn, false, 0, false, false, 0.5);
    }

    private static SimVolleySpec bombardment(String unitId, int quantity, int dicePerUnit, int hitsOn) {
        return new SimVolleySpec(
                SimPhase.BOMBARDMENT,
                false,
                SimAssignmentPolicy.GROUND_ALL,
                List.of(new SimVolleyGroup(unitId, unitId, "attacker", quantity, dicePerUnit, 0, hitsOn, false)));
    }

    private static CombatSimStateMapper.SimBattleSpec spaceSpec(
            List<SimUnitGroup> attacker, List<SimUnitGroup> defender, List<SimVolleySpec> volleys) {
        return new CombatSimStateMapper.SimBattleSpec(attacker, defender, volleys);
    }

    private static CombatSimStateMapper.SimBattleSpec invasionSpec(
            List<SimUnitGroup> attacker, List<SimUnitGroup> defender, List<SimVolleySpec> volleys) {
        return new CombatSimStateMapper.SimBattleSpec(SimCombatKind.GROUND, attacker, defender, volleys, NONE, NONE);
    }

    private static CombatSimResult simulateStandalone(
            CombatSimStateMapper.SimBattleSpec invasion, int iterations, long seed) {
        return CombatSimulator.simulate(
                SimCombatKind.GROUND,
                invasion.attackerUnits(),
                invasion.defenderUnits(),
                invasion.volleys(),
                invasion.attackerEffects(),
                invasion.defenderEffects(),
                iterations,
                new SplittableRandom(seed));
    }

    private static void assertGroundLegMatches(CombatSimCampaignResult campaign, CombatSimResult standalone) {
        assertEquals(standalone.attackerWins(), campaign.planetsTaken());
        assertEquals(standalone.defenderWins(), campaign.groundLosses());
        assertEquals(standalone.draws(), campaign.groundMutualAnnihilations());
        assertEquals(0, campaign.spaceNotWon());
        assertArrayEquals(standalone.attackerSurvivorCounts(), campaign.groundAttackerSurvivorCounts());
        assertArrayEquals(standalone.defenderSurvivorCounts(), campaign.groundDefenderSurvivorCounts());
    }

    // --- decomposition oracles ------------------------------------------------------------

    @Test
    void campaignWithoutASpaceLegIsByteForByteAStandaloneInvasion() {
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 2, 8)),
                List.of(infantry("infantry", 2, 8)),
                List.of(bombardment("dreadnought", 1, 1, 5)));
        int iterations = 20_000;
        long seed = 0xCA47A16EL;

        CombatSimCampaignResult campaign = CombatSimulator.simulateCampaign(
                new SimCampaignSpec(null, invasion), iterations, new SplittableRandom(seed));
        CombatSimResult standalone = simulateStandalone(invasion, iterations, seed);

        assertGroundLegMatches(campaign, standalone);
        assertFalse(campaign.spaceContested());
        assertEquals(0, campaign.spaceAttackerWins() + campaign.spaceDefenderWins() + campaign.spaceDraws());
        assertEquals(iterations, campaign.invasionsRun());
        assertEquals(standalone.attackerWinProbability(), campaign.planetTakenProbability(), 0);
        assertEquals(standalone.expectedAttackerSurvivors(), campaign.expectedGroundAttackerSurvivors(), 0);
        assertEquals(0, campaign.expectedSpaceAttackerSurvivors(), 0);
    }

    @Test
    void guaranteedSpaceWinGauntletIsByteForByteAStandaloneInvasion() {
        // An uncontested space leg with nothing shooting consumes zero dice, and the cross-bound
        // bombarder always survives it — so the invasion's dice stream is exactly a standalone
        // invasion's.
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("dreadnought", 1, 1, 5, 4)), List.of(), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 2, 8)),
                List.of(infantry("infantry", 2, 8)),
                List.of(bombardment("dreadnought", 1, 1, 5)));
        int iterations = 20_000;
        long seed = 0x5AFE5EEDL;

        CombatSimCampaignResult campaign = CombatSimulator.simulateCampaign(
                new SimCampaignSpec(space, invasion, List.of(new int[] {0})), iterations, new SplittableRandom(seed));
        CombatSimResult standalone = simulateStandalone(invasion, iterations, seed);

        assertGroundLegMatches(campaign, standalone);
        assertFalse(campaign.spaceContested(), "an empty space defender side is a gauntlet, not a battle");
        assertEquals(iterations, campaign.spaceAttackerWins(), "the untouched fleet trivially wins every leg");
        assertEquals(iterations, campaign.invasionsRun());
        assertEquals(1.0, campaign.expectedSpaceAttackerSurvivors(), 0);
    }

    // --- scripted gate and cross-binding behavior -----------------------------------------

    @Test
    void guaranteedSpaceLossTakesNoPlanetAndConsumesNoInvasionDice() {
        // Space: an attacker that can never hit vs a defender that always hits — exactly 2 dice
        // per iteration (one hopeless attacker die, one lethal defender die), then the invasion
        // gate stays shut. The invasion carries units AND an unbound bombardment volley that
        // WOULD consume dice if it ever ran; the strict dice script proves it never does.
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("scout", 1, 1, 11, 1)), List.of(ship("lancer", 1, 1, 1, 2)), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 1)),
                List.of(infantry("infantry", 1, 8)),
                List.of(bombardment("dreadnought", 1, 2, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(5, 5, 5, 5, 5, 5);

        CombatSimCampaignResult campaign =
                CombatSimulator.simulateCampaign(new SimCampaignSpec(space, invasion), 3, rng);

        assertEquals(0, rng.remaining(), "each iteration consumes exactly the 2 space dice");
        assertTrue(campaign.spaceContested());
        assertEquals(0, campaign.planetsTaken());
        assertEquals(3, campaign.spaceNotWon());
        assertEquals(3, campaign.spaceDefenderWins());
        assertEquals(0, campaign.groundLosses());
        assertEquals(0, campaign.groundMutualAnnihilations());
        assertEquals(0, campaign.invasionsRun());
        assertEquals(0, campaign.expectedGroundAttackerSurvivors(), 0);
        assertArrayEquals(new int[] {0, 0}, campaign.groundAttackerSurvivorCounts());
        assertArrayEquals(new int[] {0, 0}, campaign.groundDefenderSurvivorCounts());
        assertEquals(0.0, campaign.planetTakenProbability(), 0);
        assertEquals(1.0, campaign.defendersHoldProbability(), 0);
    }

    @Test
    void spaceDeathOfTheOnlyBombarderSilencesTheBombardmentVolley() {
        // Space round 1 (all sides always hit): the defender's single hit kills the CHEAPEST
        // attacker — the dreadnought carrying the bombardment — while the attacker's two hits
        // win the battle. The invasion's 2-die bombardment volley is cross-bound to that dead
        // dreadnought and must roll nothing: the script carries exactly 3 space dice + 2 ground
        // round dice and no bombardment dice.
        CombatSimStateMapper.SimBattleSpec space = spaceSpec(
                List.of(ship("dreadnought", 1, 1, 1, 1), ship("carrier", 1, 1, 1, 5)),
                List.of(ship("cruiser", 1, 1, 1, 2)),
                List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 1)),
                List.of(infantry("infantry", 1, 11)),
                List.of(bombardment("dreadnought", 1, 2, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10, 10, 10, 1);

        CombatSimCampaignResult campaign =
                CombatSimulator.simulateCampaign(new SimCampaignSpec(space, invasion, List.of(new int[] {0})), 1, rng);

        assertEquals(0, rng.remaining(), "no bombardment die was rolled for the dead cross-bound shooter");
        assertEquals(1, campaign.spaceAttackerWins());
        assertEquals(1, campaign.planetsTaken());
        assertArrayEquals(new int[] {0, 1, 0}, campaign.spaceAttackerSurvivorCounts(), "only the carrier survived");
        assertArrayEquals(new int[] {0, 1}, campaign.groundAttackerSurvivorCounts());
        assertArrayEquals(new int[] {1, 0}, campaign.groundDefenderSurvivorCounts());
    }

    @Test
    void spaceSurvivorsScaleTheBombardmentDice() {
        // Space round 1 (all sides always hit): the defender's 2 dice kill 2 of the 3
        // dreadnoughts; the attacker wins. The bombardment volley's 3 shooters are cross-bound
        // [0, 1, 2] — only the surviving third rolls, so the invasion consumes exactly 1
        // bombardment die (killing one defender) + 2 ground round dice. A full-strength volley
        // would exhaust the script.
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("dreadnought", 3, 1, 1, 4)), List.of(ship("cruiser", 1, 2, 1, 2)), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 1)),
                List.of(infantry("infantry", 2, 11)),
                List.of(bombardment("dreadnought", 3, 1, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10, 10, 10, 10, 10, 10, 1);

        CombatSimCampaignResult campaign = CombatSimulator.simulateCampaign(
                new SimCampaignSpec(space, invasion, List.of(new int[] {0, 1, 2})), 1, rng);

        assertEquals(0, rng.remaining(), "exactly one of the three bombardment shooters rolled");
        assertEquals(1, campaign.planetsTaken());
        assertArrayEquals(
                new int[] {0, 1, 0, 0}, campaign.spaceAttackerSurvivorCounts(), "one dreadnought survived space");
        assertArrayEquals(new int[] {1, 0, 0}, campaign.groundDefenderSurvivorCounts());
    }

    @Test
    void uncontestedGauntletNeverBlocksTheInvasionAndStillSilencesCrossBoundShooters() {
        // No enemy ships, but a Space Cannon gauntlet volley that always kills the lone
        // cross-bound bombarder: the space leg scores a draw (both sides empty), yet the
        // invasion still runs — the no-legality doctrine — without the dead bombarder's dice.
        CombatSimStateMapper.SimBattleSpec space = spaceSpec(
                List.of(ship("dreadnought", 1, 1, 1, 4)),
                List.of(),
                List.of(new SimVolleySpec(
                        SimPhase.SPACE_CANNON_OFFENSE,
                        true,
                        SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                        List.of(new SimVolleyGroup("pds", "pds", "defender", 1, 1, 0, 1, false)))));
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 1)),
                List.of(infantry("infantry", 1, 11)),
                List.of(bombardment("dreadnought", 1, 1, 5)));
        ScriptedRandomGenerator rng = new ScriptedRandomGenerator(10, 10, 1);

        CombatSimCampaignResult campaign =
                CombatSimulator.simulateCampaign(new SimCampaignSpec(space, invasion, List.of(new int[] {0})), 1, rng);

        assertEquals(0, rng.remaining(), "one gauntlet die, two ground dice, no bombardment die");
        assertFalse(campaign.spaceContested());
        assertEquals(1, campaign.spaceDraws(), "the wiped fleet scores the space leg a draw");
        assertEquals(0, campaign.spaceNotWon(), "an uncontested leg never shuts the gate");
        assertEquals(1, campaign.planetsTaken(), "the staged ground forces land anyway");
    }

    // --- composition oracle ---------------------------------------------------------------

    @Test
    void jointPlanetTakenProbabilityMatchesTheExactDecompositionAtFiveSigma() {
        // Space: a 1v1 whose win probability has the closed geometric-race form
        // p(1-q) / (p + q - pq). Winning the 1v1 means the (only) bombarder survived, so the
        // conditional invasion is exactly the invasion-with-bombardment the opener solver
        // computes; the joint numbers are the products.
        double p = 0.5; // attacker ship hits on 6
        double q = 0.5; // defender ship hits on 6
        double spaceWin = p * (1 - q) / (p + q - p * q);
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("raider", 1, 1, 6, 1)), List.of(ship("picket", 1, 1, 6, 1)), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 8)),
                List.of(infantry("infantry", 2, 9)),
                List.of(bombardment("raider", 1, 1, 6)));
        ExactCombatSolver.ExactResult exactInvasion =
                ExactOpenerSolver.solve(invasion.attackerUnits(), invasion.defenderUnits(), invasion.volleys());
        double exactTaken = spaceWin * exactInvasion.attackerWinProbability();
        double exactMutual = spaceWin * exactInvasion.drawProbability();

        int iterations = 100_000;
        CombatSimCampaignResult campaign = CombatSimulator.simulateCampaign(
                new SimCampaignSpec(space, invasion, List.of(new int[] {0})),
                iterations,
                new SplittableRandom(0xC0817051710EL));

        assertEquals(
                spaceWin,
                (double) campaign.invasionsRun() / iterations,
                5 * Math.sqrt(spaceWin * (1 - spaceWin) / iterations),
                "the invasion gate opens at the exact space win rate");
        assertEquals(
                exactTaken,
                campaign.planetTakenProbability(),
                5 * Math.sqrt(exactTaken * (1 - exactTaken) / iterations),
                "the joint planet-taken probability matches the exact decomposition");
        assertEquals(
                exactMutual,
                (double) campaign.groundMutualAnnihilations() / iterations,
                5 * Math.sqrt(exactMutual * (1 - exactMutual) / iterations),
                "the joint mutual-annihilation probability matches the exact decomposition");
    }

    // --- determinism and validation -------------------------------------------------------

    @Test
    void sameSeedYieldsIdenticalCampaignResults() {
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("dreadnought", 2, 1, 5, 4)), List.of(ship("cruiser", 2, 1, 7, 2)), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 2, 8)),
                List.of(infantry("infantry", 2, 8)),
                List.of(bombardment("dreadnought", 2, 1, 5)));
        SimCampaignSpec spec = new SimCampaignSpec(space, invasion, List.of(new int[] {0, 1}));

        CombatSimCampaignResult first = CombatSimulator.simulateCampaign(spec, 5000, new SplittableRandom(99));
        CombatSimCampaignResult second = CombatSimulator.simulateCampaign(spec, 5000, new SplittableRandom(99));

        assertEquals(first.planetsTaken(), second.planetsTaken());
        assertEquals(first.spaceNotWon(), second.spaceNotWon());
        assertEquals(first.groundLosses(), second.groundLosses());
        assertEquals(first.groundMutualAnnihilations(), second.groundMutualAnnihilations());
        assertEquals(first.spaceAttackerWins(), second.spaceAttackerWins());
        assertEquals(first.spaceDefenderWins(), second.spaceDefenderWins());
        assertEquals(first.spaceDraws(), second.spaceDraws());
        assertArrayEquals(first.spaceAttackerSurvivorCounts(), second.spaceAttackerSurvivorCounts());
        assertArrayEquals(first.spaceDefenderSurvivorCounts(), second.spaceDefenderSurvivorCounts());
        assertArrayEquals(first.groundAttackerSurvivorCounts(), second.groundAttackerSurvivorCounts());
        assertArrayEquals(first.groundDefenderSurvivorCounts(), second.groundDefenderSurvivorCounts());
    }

    @Test
    void campaignSpecValidatesItsShape() {
        CombatSimStateMapper.SimBattleSpec space =
                spaceSpec(List.of(ship("dreadnought", 1, 1, 5, 4)), List.of(), List.of());
        CombatSimStateMapper.SimBattleSpec invasion = invasionSpec(
                List.of(infantry("infantry", 1, 8)),
                List.of(infantry("infantry", 1, 8)),
                List.of(bombardment("dreadnought", 1, 1, 5)));

        assertThrows(
                IllegalArgumentException.class,
                () -> new SimCampaignSpec(space, invasion, List.of()),
                "the cross-binding table must be parallel to the invasion volleys");
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimCampaignSpec(space, invasion, List.of(new int[] {0, 0})),
                "a non-empty binding entry must cover every shooter");
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimCampaignSpec(space, invasion, List.of(new int[] {1})),
                "a binding index must address a space attacker unit");
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimCampaignSpec(invasion, invasion),
                "the space spec must be a SPACE spec");
        assertThrows(
                IllegalArgumentException.class,
                () -> new SimCampaignSpec(space, space),
                "the invasion spec must be a GROUND spec");
    }
}
