package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.SpoofedRealRollDriver;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ShooterCollection;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * The anti-drift oracle for the milestone-3 shooter-selection mirror: for a corpus of board
 * states, {@link SimOpenerSelectionHelper#collectScoShooters} (bound and unbound merged) must
 * equal the flattened output of the production collector
 * {@code CombatRollService.getUnitsInSpaceCannonOffense}, compared per unit by id, Space Cannon
 * stats, and quantity — synthetic units are fresh {@code UnitModel} instances on both sides, so
 * object equality is meaningless. The mirror always runs first: it must produce the same result
 * without depending on any mutation the real collector performs.
 *
 * <p>Deliberately outside this corpus, covered by {@code SimOpenerSelectionHelperTest}'s
 * deterministic cases instead: the IIHQ Custodia override (the real collector mutates the
 * {@code Planet} there), the non-deep cross-edge cap (the real pick is HashMap-order arbitrary),
 * and the scar/smother/Articles participation gates (they live in {@code tileHasPDS2Cover} and
 * {@code secondHalfOfCombatRoll}, not in the collector being compared). Players with Starfall
 * Gunnery appear only as the active player (the real collector NPEs on the spoofed null event
 * otherwise).
 */
class SimOpenerSelectionCollectorEqualityTest extends BaseTi4Test {

    @Test
    void inTilePdsShipAndMechCollectionsMatchTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        harness.player("sol");
        xxcha.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Mech, xxcha.getColorID()), 1);

        Map<String, Integer> collected = assertMirrorMatchesRealCollector(harness.game, tile, xxcha);
        assertEquals(3, collected.size(), "flagship, PDS II, and mech must all fire: " + collected);
    }

    @Test
    void adjacentDeepSpaceCannonAcrossTilesMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile nearTile = harness.tile("20", "101");
        Tile farTile = harness.tile("21", "102");
        Tile battleTile = harness.tile("19", "000");
        nearTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);
        farTile.addUnit("thibah", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);

        Map<String, Integer> collected = assertMirrorMatchesRealCollector(harness.game, battleTile, xxcha);
        assertEquals(1, collected.size(), "one merged PDS II entry expected: " + collected);
        assertEquals(3, collected.values().iterator().next(), "all three deep-space cannons fire");
    }

    @Test
    void planetCannonSyntheticMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        wellon.setSpaceCannonDieCount(2);
        wellon.setSpaceCannonHitsOn(5);
        wellon.addControl(Mapper.getControlID(sol.getColor()));

        Map<String, Integer> collected = assertMirrorMatchesRealCollector(harness.game, tile, sol);
        assertFalse(collected.isEmpty(), "the controlled planet cannon must fire");
    }

    @Test
    void combinedBoardMatchesTheRealCollectorForEveryPlayer() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile adjacentTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        CombatTestHarness.add(battleTile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(battleTile, xxcha, UnitType.Flagship, 1);
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);
        adjacentTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);
        Planet wellon = (Planet) battleTile.getUnitHolders().get("wellon");
        wellon.setSpaceCannonDieCount(1);
        wellon.setSpaceCannonHitsOn(6);
        wellon.addControl(Mapper.getControlID(sol.getColor()));

        Map<String, Integer> xxchaCollected = assertMirrorMatchesRealCollector(harness.game, battleTile, xxcha);
        assertEquals(2, xxchaCollected.size(), "flagship plus merged in-tile/adjacent PDS II: " + xxchaCollected);
        Map<String, Integer> solCollected = assertMirrorMatchesRealCollector(harness.game, battleTile, sol);
        assertEquals(1, solCollected.size(), "sol only fires the planet cannon: " + solCollected);
        Map<String, Integer> mentakCollected = assertMirrorMatchesRealCollector(harness.game, battleTile, mentak);
        assertTrue(mentakCollected.isEmpty(), "mentak has no shooters anywhere");
    }

    @Test
    void starfallGunneryAsActivePlayerMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kolume = harness.player("kolume");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, kolume, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, kolume, UnitType.Fighter, 3);
        harness.game.setActivePlayerID(kolume.getUserID());

        // Starfall counts the shooter's ships, so this case runs with the tile-derived
        // composition (the mirror counts the composition where the real branch counts the tile —
        // identical here by construction).
        Map<String, Integer> collected =
                assertMirrorMatchesRealCollector(harness.game, tile, kolume, SimSideInput.fromTile(tile, kolume), true);
        assertEquals(Map.of("starfallpds|1|8", 2), collected, "one Starfall die per non-fighter ship");
    }

    /** Board-scan comparison: no composition, {@code treatAsActive} false (no active player set). */
    private static Map<String, Integer> assertMirrorMatchesRealCollector(Game game, Tile tile, Player player) {
        return assertMirrorMatchesRealCollector(
                game, tile, player, new SimSideInput(player, Map.of(), Map.of()), false);
    }

    /**
     * Runs the sim mirror FIRST (proving it does not depend on the real collector's mutations),
     * then the production collector, and asserts both collected the same shooters — flattened per
     * unit and compared by id, Space Cannon dice, threshold, and quantity. Returns the flattened
     * collection for premise asserts.
     */
    private static Map<String, Integer> assertMirrorMatchesRealCollector(
            Game game, Tile tile, Player player, SimSideInput input, boolean treatAsActive) {
        ShooterCollection mirror = SimOpenerSelectionHelper.collectScoShooters(game, tile, input, treatAsActive);
        Map<UnitModel, Integer> mirrorFlat = new LinkedHashMap<>(mirror.bound());
        mirror.unbound().forEach((model, count) -> mirrorFlat.merge(model, count, Integer::sum));

        Map<UnitModel, Integer> realFlat = SpoofedRealRollDriver.flattenedRealScoUnits(game, tile, player);

        Map<String, Integer> mirrorByStats = flattenByStats(mirrorFlat, player);
        Map<String, Integer> realByStats = flattenByStats(realFlat, player);
        assertEquals(
                realByStats,
                mirrorByStats,
                "the selection mirror drifted from CombatRollService.getUnitsInSpaceCannonOffense for "
                        + player.getFaction());
        return mirrorByStats;
    }

    /**
     * Flattens a shooter collection to {@code unitId|scDice|scHitsOn -> quantity}: synthetics are
     * fresh instances per collector, so units are identified by id and Space Cannon stats, never
     * by model object equality.
     */
    private static Map<String, Integer> flattenByStats(Map<UnitModel, Integer> units, Player player) {
        Map<String, Integer> byStats = new TreeMap<>();
        units.forEach((unit, quantity) -> byStats.merge(
                unit.getId() + "|" + unit.getSpaceCannonDieCount(player) + "|" + unit.getSpaceCannonHitsOn(player),
                quantity,
                Integer::sum));
        return byStats;
    }
}
