package ti4.service.combat.odds.planner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Tests for the planner's pure decision logic on real harness game states: target-tile
 * candidacy, defender resolution, the opt-in nearby-ships scan, the &plusmn; grid's ship-type
 * enumeration, and fleet-delta clamping. Adjacency tests place tiles at explicit standard
 * positions ({@code 000} center, ring one {@code 101}-{@code 106}, ring two {@code 201}-...)
 * so which tiles count as "nearby" is fully controlled.
 */
class BattlePlannerServiceTest extends BaseTi4Test {

    // --- candidateTiles ---

    @Test
    void candidateTilesIncludeEnemyTilesAndExcludeRequesterOnlyAndEmptyTiles() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile enemyShips = harness.tile("19", "101");
        CombatTestHarness.add(enemyShips, mentak, UnitType.Cruiser, 2);
        Tile requesterOnly = harness.tile("20", "102");
        CombatTestHarness.add(requesterOnly, sol, UnitType.Cruiser, 1);
        harness.tile("21", "103"); // empty tile
        Tile enemyPlanetOnly = harness.tile("22", "104");
        addPlanetUnits(enemyPlanetOnly, mentak, UnitType.Pds, 1);

        List<Tile> candidates = BattlePlannerService.candidateTiles(harness.game, sol);

        assertEquals(
                List.of("101", "104"),
                candidates.stream().map(Tile::getPosition).toList(),
                "enemy-ship and enemy-planet-unit tiles qualify, sorted by position; requester-only and empty tiles do not");
    }

    @Test
    void candidateTilesExcludeAlliedPlayersTiles() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        sol.addAllianceMember(mentak.getFaction());
        assertTrue(sol.isPlayerMemberOfAlliance(mentak), "alliance setup sanity check");
        Tile alliedTile = harness.tile("19", "101");
        CombatTestHarness.add(alliedTile, mentak, UnitType.Cruiser, 2);
        Tile enemyTile = harness.tile("20", "102");
        CombatTestHarness.add(enemyTile, xxcha, UnitType.Destroyer, 1);

        List<Tile> candidates = BattlePlannerService.candidateTiles(harness.game, sol);

        assertEquals(List.of("102"), candidates.stream().map(Tile::getPosition).toList());
    }

    // --- defenderCandidates ---

    @Test
    void defenderCandidatesListShipOwnersInPlayerOrderExcludingRequester() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Destroyer, 1);

        List<Player> candidates = BattlePlannerService.defenderCandidates(harness.game, tile, sol);

        assertEquals(List.of(mentak, xxcha), candidates);
    }

    @Test
    void defenderCandidatesPreferShipOwnersOverPlanetOccupants() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        addPlanetUnits(tile, xxcha, UnitType.Pds, 1);

        List<Player> candidates = BattlePlannerService.defenderCandidates(harness.game, tile, sol);

        assertEquals(List.of(mentak), candidates, "planet-only occupants are not offered while ships are present");
    }

    @Test
    void defenderCandidatesFallBackToPlanetOwnersOnEmptyEnemySpace() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        // The requester's own ships in space must not count as defending ships.
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        addPlanetUnits(tile, xxcha, UnitType.Pds, 2);

        List<Player> candidates = BattlePlannerService.defenderCandidates(harness.game, tile, sol);

        assertEquals(List.of(xxcha), candidates);
    }

    @Test
    void defenderCandidatesExcludeAllies() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        sol.addAllianceMember(mentak.getFaction());
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 3);
        addPlanetUnits(tile, xxcha, UnitType.Pds, 1);

        List<Player> candidates = BattlePlannerService.defenderCandidates(harness.game, tile, sol);

        assertEquals(
                List.of(xxcha),
                candidates,
                "with the allied ships filtered out, the space area is empty and planet owners are the fallback");
    }

    // --- nearbyShips ---

    @Test
    void nearbyShipsMergeInTileAndAdjacentShipsAndExcludeNonShipsAndFarTiles() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        // Two rings out from 000 (201 is adjacent to 101, not to 000): must not count.
        Tile twoAway = harness.tile("21", "201");
        CombatTestHarness.add(twoAway, sol, UnitType.Dreadnought, 5);
        // Ring one: counts, but only ships and only the requester's.
        Tile adjacent = harness.tile("20", "101");
        CombatTestHarness.add(adjacent, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(adjacent, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(adjacent, mentak, UnitType.Cruiser, 4);
        // Battle tile last (the harness marks the latest tile as the active system).
        Tile battle = harness.tile("19", "000");
        CombatTestHarness.add(battle, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(battle, sol, UnitType.Infantry, 2); // transported, not a ship
        CombatTestHarness.add(battle, sol, UnitType.Pds, 1); // transported, not a ship
        addPlanetUnits(battle, sol, UnitType.Infantry, 3); // planet holders are never scanned

        Map<String, Integer> nearby = BattlePlannerService.nearbyShips(harness.game, battle, sol);

        assertEquals(Map.of("ca", 3, "ff", 3), nearby);
    }

    // --- editableShipTypes ---

    @Test
    void editableShipTypesAreDedupedShipsInAsyncIdOrderKeepingThePriorityModel() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        // Force a base/upgrade duplicate: the fully-teched harness Sol owns Advanced Carrier II.
        sol.addOwnedUnitByID("carrier");

        List<UnitModel> shipTypes = BattlePlannerService.editableShipTypes(sol);

        assertEquals(
                List.of("ca", "cv", "dd", "dn", "ff", "fs"),
                shipTypes.stream().map(UnitModel::getAsyncId).toList());
        assertTrue(shipTypes.stream().allMatch(UnitModel::getIsShip));
        UnitModel carrier = shipTypes.stream()
                .filter(model -> "cv".equals(model.getAsyncId()))
                .findFirst()
                .orElseThrow();
        assertEquals("Advanced Carrier II", carrier.getName(), "the faction upgrade outranks the base carrier");
        assertNotEquals("carrier", carrier.getId());
        assertEquals(sol.getPriorityUnitByAsyncID("cv", null).getId(), carrier.getId());
    }

    // --- applyDelta ---

    @Test
    void applyDeltaIncrementsExistingAndAppendsNewTypes() {
        Map<String, Integer> counts = Map.of("dn", 2);

        Map<String, Integer> plusExisting = BattlePlannerService.applyDelta(counts, "dn", 1);
        Map<String, Integer> plusNew = BattlePlannerService.applyDelta(counts, "ff", 1);

        assertEquals(Map.of("dn", 3), plusExisting);
        assertEquals(Map.of("dn", 2, "ff", 1), plusNew);
    }

    @Test
    void applyDeltaDecrementsAndRemovesEntriesAtZero() {
        Map<String, Integer> counts = Map.of("dn", 2, "ff", 1);

        Map<String, Integer> decremented = BattlePlannerService.applyDelta(counts, "dn", -1);
        Map<String, Integer> removed = BattlePlannerService.applyDelta(counts, "ff", -1);

        assertEquals(Map.of("dn", 1, "ff", 1), decremented);
        assertEquals(Map.of("dn", 2), removed);
    }

    @Test
    void applyDeltaMinusOnAbsentTypeIsANoOp() {
        Map<String, Integer> counts = Map.of("dn", 2);

        assertEquals(Map.of("dn", 2), BattlePlannerService.applyDelta(counts, "ff", -1));
    }

    @Test
    void applyDeltaEnforcesThePerTypeCap() {
        Map<String, Integer> counts = Map.of("ff", BattlePlannerService.MAX_UNITS_PER_TYPE);

        Map<String, Integer> unchanged = BattlePlannerService.applyDelta(counts, "ff", 1);

        assertEquals(counts, unchanged);
    }

    @Test
    void applyDeltaEnforcesThePerSideCap() {
        Map<String, Integer> counts = Map.of("ff", 99, "dn", 1); // exactly MAX_UNITS_PER_SIDE

        Map<String, Integer> unchanged = BattlePlannerService.applyDelta(counts, "ca", 1);

        assertEquals(counts, unchanged);
    }

    @Test
    void applyDeltaReturnsANewMapAndCleansNonPositiveInputEntries() {
        Map<String, Integer> counts = new HashMap<>();
        counts.put("dn", 2);
        counts.put("ff", 0);
        counts.put("ca", null);

        Map<String, Integer> updated = BattlePlannerService.applyDelta(counts, "dn", 1);

        assertNotSame(counts, updated);
        assertEquals(Map.of("dn", 3), updated, "zero and null input entries are dropped from the copy");
        assertEquals(3, counts.size(), "the input map is never mutated");
        assertEquals(2, counts.get("dn"));
    }

    /** Adds units to the tile's first planet unit holder (all fixture tiles here have one). */
    private static void addPlanetUnits(Tile tile, Player player, UnitType unitType, int count) {
        UnitHolder planet = tile.getUnitHolders().values().stream()
                .filter(holder -> !Constants.SPACE.equals(holder.getName()))
                .findFirst()
                .orElseThrow();
        tile.addUnit(planet.getName(), Units.getUnitKey(unitType, player.getColorID()), count);
    }
}
