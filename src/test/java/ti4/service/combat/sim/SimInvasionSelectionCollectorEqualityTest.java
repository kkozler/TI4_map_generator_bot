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
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.SpoofedRealRollDriver;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ShooterCollection;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * The anti-drift oracle for the milestone-8 invasion shooter mirrors: for a corpus of board
 * states, {@link SimInvasionSelectionHelper#collectBombardmentShooters} and
 * {@link SimInvasionSelectionHelper#collectScdShooters} (bound and unbound merged) must equal the
 * flattened output of the production collectors {@code CombatRollService.getUnitsInBombardment}
 * and {@code getUnitsInSpaceCannonDefence}, compared per unit by id, ability stats, and quantity
 * — synthetic units are fresh {@code UnitModel} instances on both sides, so object equality is
 * meaningless. The mirror always runs first: it must produce the same result without depending
 * on any mutation the real collector performs (the Kalora pull's stored-value guard, the IIHQ
 * Planet rewrite).
 *
 * <p>Deliberately outside this corpus, covered elsewhere:
 *
 * <ul>
 *   <li>the Articles-of-War strips (L1Z1X mech from bombardment, Xxcha mech from SCD) — they
 *       live in {@code secondHalfOfCombatRoll}, not in the collectors being compared, and the
 *       mirror folds them in by design; the roll-level consistency corpora pin them against the
 *       stripped real roll ({@code CombatSimInvasionConsistencyTest});
 *   <li>the IIHQ Custodia Vigilia override — the real collector MUTATES the {@code Planet}'s
 *       Space Cannon stats there, while the mirror computes them locally;
 *       {@code CombatSimStateMapperInvasionTest} pins the mirror's read-only behavior
 *       deterministically instead.
 * </ul>
 *
 * <p>The declared-Blitz case IS corpus-testable: {@code UnitModel.getBombardDieCount/HitsOn}
 * read the transient {@code BlitzFaction} stored value, so the fixture sets it (as the real card
 * resolution does around the roll), compares, and clears it again — the one deliberately
 * bracketed stored-value write in this suite.
 */
class SimInvasionSelectionCollectorEqualityTest extends BaseTi4Test {

    @Test
    void tileWideBombardmentScanMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, muaat, UnitType.Cruiser, 1); // no printed bombardment: excluded

        Map<String, Integer> collected = assertBombardmentMirrorMatchesRealCollector(harness.game, tile, muaat, false);
        assertEquals(2, collected.size(), "dreadnoughts and war sun bombard; the cruiser does not: " + collected);
    }

    @Test
    void l1z1xMechBombardsFromThePlanetInBothCollectors() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", l1z1x, UnitType.Mech, 2);

        Map<String, Integer> collected = assertBombardmentMirrorMatchesRealCollector(harness.game, tile, l1z1x, false);
        assertEquals(2, collected.size(), "dreadnought plus the planet-side Annihilators: " + collected);
    }

    @Test
    void declaredBlitzSyntheticsMatchTheRealCollectorUnderTheStoredValue() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);

        // The mirror maps at declaration time, when the transient BlitzFaction stored value is
        // NOT set (the real card sets it immediately before the roll and removes it after,
        // ButtonHelperActionCards.resolveBlitz) — so the mirror runs first against the clean
        // game, and only the real collector runs inside the roll-time stored-value bracket.
        ShooterCollection mirror = SimInvasionSelectionHelper.collectBombardmentShooters(harness.game, tile, sol, true);
        Map<UnitModel, Integer> mirrorFlat = new LinkedHashMap<>(mirror.bound());
        mirror.unbound().forEach((model, count) -> mirrorFlat.merge(model, count, Integer::sum));
        Map<String, Integer> mirrorByStats = flattenByBombardStats(mirrorFlat, sol);

        harness.game.setStoredValue("BlitzFaction", sol.getFaction());
        Map<String, Integer> realByStats;
        try {
            realByStats = flattenByBombardStats(
                    SpoofedRealRollDriver.flattenedRealBombardmentUnits(harness.game, tile, sol), sol);
        } finally {
            harness.game.removeStoredValue("BlitzFaction");
        }
        assertEquals(
                realByStats,
                mirrorByStats,
                "the declared-Blitz mirror drifted from the real collector under the stored value");
        assertEquals(
                3,
                mirrorByStats.size(),
                "dreadnought plus Blitz cruisers and destroyer; fighters never Blitz: " + mirrorByStats);
        assertTrue(harness.game.getStoredValue("BlitzFaction").isEmpty(), "the bracket must leave no footprint");

        // Without the stored value the mirror's blitzDeclared=false form must equal the plain
        // real collection again.
        Map<String, Integer> plain = assertBombardmentMirrorMatchesRealCollector(harness.game, tile, sol, false);
        assertEquals(1, plain.size(), "only the dreadnought bombards without Blitz: " + plain);
    }

    @Test
    void kaloraCommanderAdjacentPullMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kalora = harness.player("kalora");
        harness.player("mentak");
        Tile adjacentTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        CombatTestHarness.add(battleTile, kalora, UnitType.Dreadnought, 1);
        CombatTestHarness.add(adjacentTile, kalora, UnitType.Dreadnought, 2);
        assertTrue(
                harness.game.playerHasLeaderUnlockedOrAlliance(kalora, "kaloracommander"),
                "test premise: the harness unlocks the Kalora commander");

        Map<String, Integer> collected =
                assertBombardmentMirrorMatchesRealCollector(harness.game, battleTile, kalora, false);
        assertEquals(
                3,
                collected.values().stream().mapToInt(Integer::intValue).sum(),
                "the commander pulls the adjacent tile's bombarders one level deep: " + collected);
    }

    @Test
    void plainAndUpgradedPdsScdCollectionsMatchTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        Map<String, Integer> plain = assertScdMirrorMatchesRealCollector(harness.game, tile, wellon, sol);
        assertEquals(1, plain.size(), "one merged plain-PDS entry: " + plain);

        sol.addOwnedUnitByID("pds2");
        Map<String, Integer> upgraded = assertScdMirrorMatchesRealCollector(harness.game, tile, wellon, sol);
        assertTrue(upgraded.keySet().iterator().next().startsWith("pds2|"), "the upgrade resolves: " + upgraded);
    }

    @Test
    void xxchaMechAndHelTitanScdCollectionsMatchTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player titans = harness.player("titans");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        Tile titanTile = harness.tile("20", "101");
        CombatTestHarness.add(titanTile, "vefutii", titans, UnitType.Pds, 2);
        Planet vefutii = (Planet) titanTile.getUnitHolders().get("vefutii");

        Map<String, Integer> mechCollected = assertScdMirrorMatchesRealCollector(harness.game, tile, wellon, xxcha);
        assertEquals(1, mechCollected.size(), "Indomitus fires SPACE CANNON from the planet: " + mechCollected);

        Map<String, Integer> titanCollected =
                assertScdMirrorMatchesRealCollector(harness.game, titanTile, vefutii, titans);
        assertEquals(
                2,
                titanCollected.values().stream().mapToInt(Integer::intValue).sum(),
                "both Hel Titans fire: " + titanCollected);
    }

    @Test
    void planetCannonSyntheticMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        wellon.setSpaceCannonDieCount(2);
        wellon.setSpaceCannonHitsOn(5);
        wellon.addControl(Mapper.getControlID(sol.getColor()));

        Map<String, Integer> collected = assertScdMirrorMatchesRealCollector(harness.game, tile, wellon, sol);
        assertFalse(collected.isEmpty(), "the controlled planet cannon must fire");
        assertTrue(collected.containsKey("wellonpds|2|5"), "the synthetic carries the planet's stats: " + collected);
    }

    @Test
    void aeternaTwilightDefenseCannonMatchesTheRealCollector() {
        CombatTestHarness harness = new CombatTestHarness();
        Player aeterna = harness.player("aeterna");
        harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", aeterna, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        assertTrue(
                aeterna.hasUnlockedBreakthrough("aeternabt"),
                "test premise: the harness unlocks the Aeterna breakthrough");

        // Whatever the twilight defense cannon contributes on this board, both collectors must
        // agree on it — the equality is the assertion; the synthetic's presence depends on the
        // breakthrough handler's own board gates.
        assertScdMirrorMatchesRealCollector(harness.game, tile, wellon, aeterna);
    }

    /**
     * Runs the bombardment mirror FIRST (proving it does not depend on the real collector's
     * mutations — the Kalora pull writes a stored-value guard), then the production collector,
     * and asserts both collected the same shooters — flattened per unit and compared by id,
     * bombardment dice, threshold, and quantity. Returns the flattened collection for premise
     * asserts.
     */
    private static Map<String, Integer> assertBombardmentMirrorMatchesRealCollector(
            Game game, Tile tile, Player player, boolean blitzDeclared) {
        ShooterCollection mirror =
                SimInvasionSelectionHelper.collectBombardmentShooters(game, tile, player, blitzDeclared);
        Map<UnitModel, Integer> mirrorFlat = new LinkedHashMap<>(mirror.bound());
        mirror.unbound().forEach((model, count) -> mirrorFlat.merge(model, count, Integer::sum));

        Map<UnitModel, Integer> realFlat = SpoofedRealRollDriver.flattenedRealBombardmentUnits(game, tile, player);

        Map<String, Integer> mirrorByStats = flattenByBombardStats(mirrorFlat, player);
        Map<String, Integer> realByStats = flattenByBombardStats(realFlat, player);
        assertEquals(
                realByStats,
                mirrorByStats,
                "the bombardment mirror drifted from CombatRollService.getUnitsInBombardment for "
                        + player.getFaction());
        return mirrorByStats;
    }

    /** SCD twin of {@link #assertBombardmentMirrorMatchesRealCollector}; mirror first, as always. */
    private static Map<String, Integer> assertScdMirrorMatchesRealCollector(
            Game game, Tile tile, Planet planet, Player player) {
        ShooterCollection mirror = SimInvasionSelectionHelper.collectScdShooters(
                game, planet, SimSideInput.fromPlanet(tile, planet, player), false);
        Map<UnitModel, Integer> mirrorFlat = new LinkedHashMap<>(mirror.bound());
        mirror.unbound().forEach((model, count) -> mirrorFlat.merge(model, count, Integer::sum));

        Map<UnitModel, Integer> realFlat = SpoofedRealRollDriver.flattenedRealScdUnits(game, tile, planet, player);

        Map<String, Integer> mirrorByStats = flattenByScdStats(mirrorFlat, player);
        Map<String, Integer> realByStats = flattenByScdStats(realFlat, player);
        assertEquals(
                realByStats,
                mirrorByStats,
                "the SCD mirror drifted from CombatRollService.getUnitsInSpaceCannonDefence for "
                        + player.getFaction());
        return mirrorByStats;
    }

    /**
     * Flattens a shooter collection to {@code unitId|bombardDice|bombardHitsOn -> quantity}:
     * synthetics (and Blitz-injected copies) are fresh instances per collector, so units are
     * identified by id and bombardment stats, never by model object equality. The stats
     * accessors take the player, so a set {@code BlitzFaction} stored value resolves identically
     * for the real model and the mirror's injected copy.
     */
    private static Map<String, Integer> flattenByBombardStats(Map<UnitModel, Integer> units, Player player) {
        Map<String, Integer> byStats = new TreeMap<>();
        units.forEach((unit, quantity) -> byStats.merge(
                unit.getId()
                        + "|" + unit.getBombardDieCount(player)
                        + "|" + unit.getCombatDieHitsOnForAbility(CombatRollType.bombardment, player),
                quantity,
                Integer::sum));
        return byStats;
    }

    /** SCD twin of {@link #flattenByBombardStats}: {@code unitId|scDice|scHitsOn -> quantity}. */
    private static Map<String, Integer> flattenByScdStats(Map<UnitModel, Integer> units, Player player) {
        Map<String, Integer> byStats = new TreeMap<>();
        units.forEach((unit, quantity) -> byStats.merge(
                unit.getId() + "|" + unit.getSpaceCannonDieCount(player) + "|" + unit.getSpaceCannonHitsOn(player),
                quantity,
                Integer::sum));
        return byStats;
    }
}
