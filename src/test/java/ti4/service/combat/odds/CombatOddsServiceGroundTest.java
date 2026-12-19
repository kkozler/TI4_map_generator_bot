package ti4.service.combat.odds;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units.UnitType;
import ti4.service.combat.sim.CombatSimCampaignResult;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.SimCombatKind;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideInput;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-8 ground computes: the rounds-only and invasion mappings
 * behind them, the ready-made {@code GroundOddsFigures}, the campaign's guaranteed-space-win
 * decomposition oracle (byte-equal to a standalone invasion per seed), the CRN what-if pairs,
 * and the shared iteration clamp. Statistical correctness of the engine and mappings is the
 * milestone-8 engine/mapper suites' job.
 */
class CombatOddsServiceGroundTest extends BaseTi4Test {

    @Test
    void computeGroundRoundsOnlyMapsARoundsOnlyGroundSpecWithReadyFigures() {
        GroundOddsRequest request = infantryVersusInfantryRequest();

        CombatOddsService.GroundOddsOutcome outcome =
                CombatOddsService.computeGroundRoundsOnly(request, 3000, new SplittableRandom(11));

        assertSame(request, outcome.request());
        assertEquals(SimCombatKind.GROUND, outcome.spec().kind());
        assertTrue(outcome.spec().volleySpecs().isEmpty(), "rounds-only: no invasion opener volleys");
        CombatSimResult result = outcome.result();
        assertEquals(3000, result.iterations());
        assertEquals(
                1.0,
                result.attackerWinProbability() + result.defenderWinProbability() + result.drawProbability(),
                1e-9);
        assertEquals(result.expectedAttackerSurvivors(), outcome.figures().expectedAttackerGroundForces(), 0);
        assertEquals(result.expectedDefenderSurvivors(), outcome.figures().expectedDefenderGroundForces(), 0);
        assertSame(outcome.result(), outcome.figures().result());
    }

    @Test
    void computeInvasionMapsTheOpeneredGroundLeg() {
        // The muaat war sun bypasses the PDS's Planetary Shield, so the mapped invasion carries
        // both the bombardment volley and the PDS's Space Cannon Defence volley.
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Pds, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        GroundOddsRequest request = new GroundOddsRequest(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(muaat, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak));

        CombatOddsService.GroundOddsOutcome outcome =
                CombatOddsService.computeInvasion(request, 3000, new SplittableRandom(13));

        assertEquals(SimCombatKind.GROUND, outcome.spec().kind());
        assertTrue(
                outcome.spec().volleySpecs().stream().anyMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT),
                "the tile's bombarders bombard past the bypassed shield");
        assertTrue(
                outcome.spec().volleySpecs().stream()
                        .anyMatch(volley -> volley.phase() == SimPhase.SPACE_CANNON_DEFENSE),
                "the defending PDS fires Space Cannon Defence");
        assertEquals(3000, outcome.result().iterations());
    }

    @Test
    void guaranteedSpaceWinCampaignMatchesStandaloneInvasionPerSeed() {
        // The space defender has no ships and no cannon: the space leg is an uncontested no-op
        // that consumes zero dice, and the cross-bound bombarders always survive it — so the
        // campaign's ground leg must be byte-for-byte a standalone computeInvasion per seed.
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        SimSideInput groundAttacker = SimSideInput.hypotheticalGround(sol, Map.of("gf", 2));
        SimSideInput groundDefender = SimSideInput.fromPlanet(tile, wellon, mentak);
        CampaignOddsRequest campaignRequest = new CampaignOddsRequest(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromTile(tile, sol),
                SimSideInput.fromTile(tile, mentak),
                groundAttacker,
                groundDefender);
        GroundOddsRequest invasionRequest =
                new GroundOddsRequest(harness.game, tile, wellon, groundAttacker, groundDefender);

        CombatSimCampaignResult campaign = CombatOddsService.computeCampaign(
                        campaignRequest, 4000, new SplittableRandom(42))
                .result();
        CombatSimResult invasion = CombatOddsService.computeInvasion(invasionRequest, 4000, new SplittableRandom(42))
                .result();

        assertFalse(campaign.spaceContested(), "no defending ships: the space leg is a gauntlet, not a gate");
        assertEquals(0, campaign.spaceNotWon());
        assertEquals(4000, campaign.spaceAttackerWins(), "the untouched fleet trivially wins every space leg");
        assertEquals(invasion.attackerWins(), campaign.planetsTaken());
        assertEquals(invasion.defenderWins(), campaign.groundLosses());
        assertEquals(invasion.draws(), campaign.groundMutualAnnihilations());
        assertArrayEquals(invasion.attackerSurvivorCounts(), campaign.groundAttackerSurvivorCounts());
        assertArrayEquals(invasion.defenderSurvivorCounts(), campaign.groundDefenderSurvivorCounts());
    }

    @Test
    void whatIfPairsWithIdenticalLegsReproduceEachOtherBitForBit() {
        GroundOddsRequest ground = infantryVersusInfantryRequest();
        CombatOddsService.GroundWhatIfOutcome roundsPair =
                CombatOddsService.computeWhatIfGroundRoundsOnly(ground, ground, 2000, 7L);
        assertResultsEqual(roundsPair.baseline().result(), roundsPair.whatIf().result());

        CombatOddsService.GroundWhatIfOutcome invasionPair =
                CombatOddsService.computeWhatIfInvasion(ground, ground, 2000, 7L);
        assertResultsEqual(
                invasionPair.baseline().result(), invasionPair.whatIf().result());

        CampaignOddsRequest campaign = contestedCampaignRequest();
        CombatOddsService.CampaignWhatIfOutcome campaignPair =
                CombatOddsService.computeWhatIfCampaign(campaign, campaign, 2000, 7L);
        CombatSimCampaignResult baseline = campaignPair.baseline().result();
        CombatSimCampaignResult whatIf = campaignPair.whatIf().result();
        assertEquals(baseline.planetsTaken(), whatIf.planetsTaken());
        assertEquals(baseline.spaceNotWon(), whatIf.spaceNotWon());
        assertEquals(baseline.groundLosses(), whatIf.groundLosses());
        assertEquals(baseline.groundMutualAnnihilations(), whatIf.groundMutualAnnihilations());
        assertEquals(baseline.spaceAttackerWins(), whatIf.spaceAttackerWins());
        assertArrayEquals(baseline.spaceAttackerSurvivorCounts(), whatIf.spaceAttackerSurvivorCounts());
        assertArrayEquals(baseline.groundAttackerSurvivorCounts(), whatIf.groundAttackerSurvivorCounts());
        assertArrayEquals(baseline.groundDefenderSurvivorCounts(), whatIf.groundDefenderSurvivorCounts());
    }

    @Test
    void groundAndCampaignComputesShareTheIterationClamp() {
        GroundOddsRequest ground = infantryVersusInfantryRequest();
        assertEquals(
                CombatOddsService.DEFAULT_ITERATIONS,
                CombatOddsService.computeInvasion(ground, 1_000_000, new SplittableRandom(3))
                        .result()
                        .iterations());
        assertEquals(
                1,
                CombatOddsService.computeGroundRoundsOnly(ground, 0, new SplittableRandom(3))
                        .result()
                        .iterations());

        CampaignOddsRequest campaign = contestedCampaignRequest();
        assertEquals(
                CombatOddsService.DEFAULT_ITERATIONS,
                CombatOddsService.computeCampaign(campaign, 1_000_000, new SplittableRandom(3))
                        .result()
                        .iterations());
        assertEquals(
                1,
                CombatOddsService.computeCampaign(campaign, -5, new SplittableRandom(3))
                        .result()
                        .iterations());
    }

    private static void assertResultsEqual(CombatSimResult first, CombatSimResult second) {
        assertEquals(first.iterations(), second.iterations());
        assertEquals(first.attackerWins(), second.attackerWins());
        assertEquals(first.defenderWins(), second.defenderWins());
        assertEquals(first.draws(), second.draws());
        assertArrayEquals(first.attackerSurvivorCounts(), second.attackerSurvivorCounts());
        assertArrayEquals(first.defenderSurvivorCounts(), second.defenderSurvivorCounts());
    }

    private static GroundOddsRequest infantryVersusInfantryRequest() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        return new GroundOddsRequest(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak));
    }

    private static CampaignOddsRequest contestedCampaignRequest() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        return new CampaignOddsRequest(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromTile(tile, sol),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak));
    }
}
