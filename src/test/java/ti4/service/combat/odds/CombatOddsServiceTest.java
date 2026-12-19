package ti4.service.combat.odds;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.NamedCombatModifierModel;
import ti4.model.TemporaryCombatModifierModel;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimSideInput;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the odds compute choke point: seeded reproducibility, the iteration
 * clamp guardrail, and the planner's empty-defender case (planet units only — the "survive Space
 * Cannon fire" battle). Statistical correctness of the underlying engine and mapping is covered
 * by the milestone 1–3 suites.
 */
class CombatOddsServiceTest extends BaseTi4Test {

    @Test
    void sameSeedYieldsIdenticalResults() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatSimResult first = CombatOddsService.compute(request, 2000, new SplittableRandom(42))
                .result();
        CombatSimResult second = CombatOddsService.compute(request, 2000, new SplittableRandom(42))
                .result();

        assertEquals(first.iterations(), second.iterations());
        assertEquals(first.attackerWins(), second.attackerWins());
        assertEquals(first.defenderWins(), second.defenderWins());
        assertEquals(first.draws(), second.draws());
        assertArrayEquals(first.attackerSurvivorCounts(), second.attackerSurvivorCounts());
        assertArrayEquals(first.defenderSurvivorCounts(), second.defenderSurvivorCounts());
    }

    @Test
    void iterationRequestsAreClampedToTheHardCap() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.OddsOutcome outcome = CombatOddsService.compute(request, 1_000_000, new SplittableRandom(7));

        assertEquals(CombatOddsService.DEFAULT_ITERATIONS, outcome.result().iterations());
    }

    @Test
    void iterationRequestsAreClampedUpToOne() {
        OddsRequest request = fleetVersusCruisersRequest();

        assertEquals(
                1,
                CombatOddsService.compute(request, 0, new SplittableRandom(7))
                        .result()
                        .iterations());
        assertEquals(
                1,
                CombatOddsService.compute(request, -5, new SplittableRandom(7))
                        .result()
                        .iterations());
    }

    @Test
    void defaultComputeRunsDefaultIterations() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.OddsOutcome outcome = CombatOddsService.compute(request);

        assertEquals(CombatOddsService.DEFAULT_ITERATIONS, outcome.result().iterations());
    }

    @Test
    void outcomeProbabilitiesSumToOneAndCarryTheRequest() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.OddsOutcome outcome = CombatOddsService.compute(request, 5000, new SplittableRandom(11));

        assertSame(request, outcome.request());
        assertFalse(outcome.spec().attackerUnits().isEmpty());
        assertFalse(outcome.spec().defenderUnits().isEmpty());
        double probabilitySum = outcome.result().attackerWinProbability()
                + outcome.result().defenderWinProbability()
                + outcome.result().drawProbability();
        assertEquals(1.0, probabilitySum, 1e-9);
    }

    /**
     * A tile whose only enemy presence is planet units (PDS): a legal planner target with an
     * empty defender space composition — the battle is "survive the Space Cannon fire". Must map
     * (defender side empty, defender Space Cannon volley present) and simulate without throwing.
     */
    @Test
    void emptyDefenderWithPlanetUnitsOnlyMapsAndSimulates() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        UnitHolder planet = tile.getUnitHolders().values().stream()
                .filter(holder -> !Constants.SPACE.equals(holder.getName()))
                .findFirst()
                .orElseThrow();
        tile.addUnit(planet.getName(), Units.getUnitKey(UnitType.Pds, mentak.getColorID()), 2);

        SimSideInput attacker = SimSideInput.hypothetical(sol, Map.of("dn", 1, "ff", 2));
        SimSideInput defender = SimSideInput.fromTile(tile, mentak);
        assertTrue(defender.unitCounts().isEmpty());

        CombatOddsService.OddsOutcome outcome = CombatOddsService.compute(
                new OddsRequest(harness.game, tile, attacker, defender), 2000, new SplittableRandom(3));

        assertTrue(outcome.spec().defenderUnits().isEmpty());
        assertFalse(outcome.spec().volleySpecs().isEmpty(), "planet PDS should produce a Space Cannon volley");
        assertEquals(2000, outcome.result().iterations());
        double probabilitySum = outcome.result().attackerWinProbability()
                + outcome.result().defenderWinProbability()
                + outcome.result().drawProbability();
        assertEquals(1.0, probabilitySum, 1e-9);
    }

    @Test
    void whatIfWithIdenticalRequestsReproducesTheBaselineBitForBit() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.WhatIfOutcome outcome = CombatOddsService.computeWhatIf(request, request, 2000, 42L);

        assertOutcomesEqual(outcome.baseline(), outcome.whatIf());
    }

    @Test
    void publicWhatIfSharesOneSeedAcrossBothLegs() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.WhatIfOutcome outcome = CombatOddsService.computeWhatIf(request, request);

        assertEquals(
                CombatOddsService.DEFAULT_ITERATIONS,
                outcome.baseline().result().iterations());
        assertOutcomesEqual(outcome.baseline(), outcome.whatIf());
    }

    @Test
    void whatIfCombatRoundsOnlyReproducesTheBaselineOnIdenticalRequests() {
        OddsRequest request = fleetVersusCruisersRequest();

        CombatOddsService.WhatIfOutcome outcome =
                CombatOddsService.computeWhatIfCombatRoundsOnly(request, request, 2000, 42L);

        assertTrue(outcome.baseline().spec().volleySpecs().isEmpty(), "combat-rounds-only legs carry no volleys");
        assertOutcomesEqual(outcome.baseline(), outcome.whatIf());
    }

    @Test
    void whatIfIsSeedDeterministicAcrossRuns() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        SimSideInput attacker = SimSideInput.hypothetical(sol, Map.of("dn", 2, "ff", 3));
        SimSideInput defender = SimSideInput.fromTile(tile, mentak);
        OddsRequest baseline = new OddsRequest(harness.game, tile, attacker, defender);
        OddsRequest whatIf = new OddsRequest(
                harness.game, tile, attacker.withHypotheticals(moraleBoostHypotheticals(sol)), defender);

        CombatOddsService.WhatIfOutcome first = CombatOddsService.computeWhatIf(baseline, whatIf, 2000, 42L);
        CombatOddsService.WhatIfOutcome second = CombatOddsService.computeWhatIf(baseline, whatIf, 2000, 42L);

        assertOutcomesEqual(first.baseline(), second.baseline());
        assertOutcomesEqual(first.whatIf(), second.whatIf());
    }

    @Test
    void whatIfComputationLeavesNoFootprintOnGameState() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        SimSideInput attacker = SimSideInput.hypothetical(sol, Map.of("dn", 2, "ff", 3));
        SimSideInput defender = SimSideInput.fromTile(tile, mentak);
        OddsRequest baseline = new OddsRequest(harness.game, tile, attacker, defender);
        OddsRequest whatIf = new OddsRequest(
                harness.game,
                tile,
                attacker.withHypotheticals(
                        new SimHypotheticals(moraleBoostHypotheticals(sol).mods(), true)),
                defender);

        CombatOddsService.WhatIfOutcome outcome = CombatOddsService.computeWhatIf(baseline, whatIf, 500, 7L);

        assertFalse(
                outcome.baseline().spec().equals(outcome.whatIf().spec()),
                "test premise: the what-if modifiers must reach the mapped spec");
        assertTrue(sol.getTempCombatModifiers().isEmpty(), "no temp mod may be declared by simulating");
        assertTrue(sol.getNewTempCombatModifiers().isEmpty(), "no temp mod may be declared by simulating");
        assertTrue(sol.getExhaustedTechs().isEmpty(), "no tech may be exhausted by simulating");
        assertTrue(
                harness.game.getStoredValue(sol.getFaction() + "graviton").isEmpty(),
                "the graviton what-if must not write the stored value");
    }

    /** A hypothetical Morale Boost carried the way the milestone-6 toggles will carry it. */
    private static SimHypotheticals moraleBoostHypotheticals(Player player) {
        TemporaryCombatModifierModel declaration =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", player.getNumberOfTurns());
        return new SimHypotheticals(
                List.of(new NamedCombatModifierModel(
                        declaration.getModifier(), Mapper.getRelatedName("mb1", Constants.AC))),
                false);
    }

    /** Field-for-field outcome equality — {@code CombatSimResult} holds arrays, so no equals(). */
    private static void assertOutcomesEqual(CombatOddsService.OddsOutcome first, CombatOddsService.OddsOutcome second) {
        assertEquals(first.spec(), second.spec());
        assertEquals(first.result().iterations(), second.result().iterations());
        assertEquals(first.result().attackerWins(), second.result().attackerWins());
        assertEquals(first.result().defenderWins(), second.result().defenderWins());
        assertEquals(first.result().draws(), second.result().draws());
        assertArrayEquals(
                first.result().attackerSurvivorCounts(), second.result().attackerSurvivorCounts());
        assertArrayEquals(
                first.result().defenderSurvivorCounts(), second.result().defenderSurvivorCounts());
    }

    /**
     * Sol hypothetically assaulting a mentak cruiser picket — the planner's standard shape:
     * hypothetical attacker, defender read from the tile. The battle tile is created last
     * because {@link CombatTestHarness#tile} marks the latest tile as the active system.
     */
    private static OddsRequest fleetVersusCruisersRequest() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);

        SimSideInput attacker = SimSideInput.hypothetical(sol, Map.of("dn", 2, "ff", 3, "cv", 1));
        SimSideInput defender = SimSideInput.fromTile(tile, mentak);
        return new OddsRequest(harness.game, tile, attacker, defender);
    }
}
