package ti4.service.combat.odds.planner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units.UnitType;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Tests for the invasion half of {@link BattlePlannerService} (milestone 8, stage 9): which
 * planets offer invasion entries, how the ground defender resolves (ground-force owner first,
 * structure owner as the fallback, a picker only for the rare multi-owner planet), and the
 * other-fleet / allied-forces gates the invasion card's notices key on.
 */
class BattlePlannerInvasionServiceTest extends BaseTi4Test {

    @Test
    void invadablePlanetsRequireOpponentUnitsOnThePlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1); // space only

        assertTrue(
                BattlePlannerService.invadablePlanets(harness.game, tile, sol).isEmpty(),
                "a planet without opponent units offers no invasion entry");

        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        assertEquals(
                List.of("wellon"),
                BattlePlannerService.invadablePlanets(harness.game, tile, sol).stream()
                        .map(Planet::getName)
                        .toList());
    }

    /** The requester's own garrison is not an invasion target, and a bare structure is one. */
    @Test
    void invadablePlanetsIgnoreOwnUnitsButCountBareStructures() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2); // the requester's own

        assertTrue(
                BattlePlannerService.invadablePlanets(harness.game, tile, sol).isEmpty(),
                "your own garrison is not something you invade");

        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Spacedock, 1);
        assertEquals(
                1,
                BattlePlannerService.invadablePlanets(harness.game, tile, sol).size(),
                "a lone enemy structure makes the planet a legal invasion target");
    }

    @Test
    void groundDefenderIsTheGroundForceOwnerWithStructureOwnerFallback() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        // Structure owner alone: the fallback names them the defender.
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Spacedock, 1);
        assertEquals(List.of(xxcha), BattlePlannerService.groundDefenderCandidates(harness.game, tile, wellon, sol));

        // A ground-force owner takes precedence over the structure owner.
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        assertEquals(
                List.of(mentak),
                BattlePlannerService.groundDefenderCandidates(harness.game, tile, wellon, sol),
                "the ground-force owner defends; the structure owner is not offered");
    }

    /** The rare mixed-occupancy planet: more than one ground-force owner yields a picker. */
    @Test
    void multipleGroundForceOwnersYieldMultipleCandidates() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);

        assertEquals(
                List.of(mentak, xxcha),
                BattlePlannerService.groundDefenderCandidates(harness.game, tile, wellon, sol),
                "both ground-force owners are offered, in game player order");
    }

    @Test
    void invasionGridTypesAreShipsUnionGroundForces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        List<String> asyncIds = BattlePlannerService.editableInvasionUnitTypes(sol).stream()
                .map(model -> model.getAsyncId())
                .toList();
        assertTrue(asyncIds.containsAll(List.of("gf", "mf")), asyncIds.toString());
        for (String shipId : BattlePlannerService.editableShipTypes(sol).stream()
                .map(model -> model.getAsyncId())
                .toList()) {
            assertTrue(asyncIds.contains(shipId), "ship type missing from the invasion grid: " + shipId);
        }
    }

    @Test
    void otherOpponentHoldsSpaceIgnoresTheDefenderAndTheRequester() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1); // the defender's own ships
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1); // the requester's ships

        assertFalse(
                BattlePlannerService.otherOpponentHoldsSpace(harness.game, tile, sol, mentak),
                "the defender's and the requester's own ships are not another player's fleet");

        CombatTestHarness.add(tile, xxcha, UnitType.Destroyer, 1);
        assertTrue(BattlePlannerService.otherOpponentHoldsSpace(harness.game, tile, sol, mentak));
    }

    @Test
    void thirdPartyGroundForcesGateTheAlliedSkippedNotice() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19", "101");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);

        assertFalse(BattlePlannerService.thirdPartyHasGroundForcesOnPlanet(harness.game, wellon, sol, mentak));

        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        assertTrue(
                BattlePlannerService.thirdPartyHasGroundForcesOnPlanet(harness.game, wellon, sol, mentak),
                "a third player's ground forces on the planet trigger the skipped notice");
    }
}
