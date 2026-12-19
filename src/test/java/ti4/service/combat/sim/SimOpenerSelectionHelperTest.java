package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.UnitModel;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ShooterCollection;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ThirdPartyScoShooters;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-3 opener shooter discovery
 * ({@link SimOpenerSelectionHelper}): adjacency reach gates and the deterministic cross-edge cap,
 * planet-carried cannons (including the read-only IIHQ Custodia override), composition-based
 * Starfall counting, third-party discovery with alliance targeting, and the scar/smother/Articles
 * participation gates. Consistency with the production collectors is covered by the milestone's
 * consistency suite; volley composition on top of these collections is covered by
 * {@code CombatSimStateMapperVolleyTest}.
 */
class SimOpenerSelectionHelperTest extends BaseTi4Test {

    private static SimSideInput noComposition(Player player) {
        return new SimSideInput(player, Map.of(), Map.of());
    }

    private static ShooterCollection collect(CombatTestHarness harness, Tile tile, Player player) {
        return SimOpenerSelectionHelper.collectScoShooters(harness.game, tile, noComposition(player), false);
    }

    private static Map.Entry<UnitModel, Integer> onlyUnbound(ShooterCollection shooters) {
        assertTrue(shooters.bound().isEmpty(), "expected no bound shooters");
        assertEquals(1, shooters.unbound().size(), "expected exactly one unbound shooter entry");
        return shooters.unbound().entrySet().iterator().next();
    }

    @Test
    void deepSpaceCannonFiresFromAdjacentTileButBasePdsDoesNot() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Tile pdsTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);

        assertTrue(
                collect(harness, battleTile, xxcha).isEmpty(),
                "base PDS has no DEEP SPACE CANNON and must not fire cross-edge");

        xxcha.addOwnedUnitByID("pds2");
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, xxcha));
        assertEquals("pds2", shooter.getKey().getId());
        assertEquals(2, shooter.getValue(), "deep space cannons all fire, uncapped");
    }

    @Test
    void mirvedaCommanderAllowsCrossEdgeFireCappedAtOneUnit() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mirveda = harness.player("mirveda");
        Tile pdsTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, mirveda.getColorID()), 2);

        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, mirveda));
        assertEquals("mirveda_pds2", shooter.getKey().getId(), "the kitted harness player owns the upgraded PDS");
        assertFalse(
                shooter.getKey().getDeepSpaceCannon(mirveda), "test premise: the unit only reaches via the commander");
        assertEquals(1, shooter.getValue(), "non-deep cross-edge fire is capped at one unit");
    }

    @Test
    void crossEdgeCapPicksHighestExpectedHitsWithoutClearingEbs() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mirveda = harness.player("mirveda");
        Tile pdsTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, mirveda.getColorID()), 1);
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Spacedock, mirveda.getColorID()), 1);
        harness.game.setStoredValue("EBSFaction", mirveda.getFaction());

        // Candidates: mirveda_pds2 (1 die on 4, via the commander) vs the EBS space dock
        // (3 dice on 5, via the spacedock base-type exception). The deterministic pick takes
        // the higher expected hits; the real bot's pick is map-order arbitrary.
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, mirveda));
        assertEquals("spacedock", shooter.getKey().getId());
        assertEquals(1, shooter.getValue());
        assertEquals(
                mirveda.getFaction(),
                harness.game.getStoredValue("EBSFaction"),
                "collection must not consume the EBS stored value");
    }

    @Test
    void controlledPlanetWithSpaceCannonBecomesUnboundSyntheticShooter() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile battleTile = harness.tile("19", "000");
        Planet wellon = (Planet) battleTile.getUnitHolders().get("wellon");
        wellon.setSpaceCannonDieCount(2);
        wellon.setSpaceCannonHitsOn(5);

        assertTrue(collect(harness, battleTile, sol).isEmpty(), "uncontrolled planet cannons must not fire");

        wellon.addControl(Mapper.getControlID(sol.getColor()));
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, sol));
        assertEquals("wellonpds", shooter.getKey().getId());
        assertEquals(2, shooter.getKey().getSpaceCannonDieCount());
        assertEquals(5, shooter.getKey().getSpaceCannonHitsOn());
        assertEquals(1, shooter.getValue());
    }

    @Test
    void iihqMecatolCannonUsesCustodiaStatsWithoutMutatingThePlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile battleTile = harness.tile("18", "000");
        Planet mecatol = (Planet) battleTile.getUnitHolders().get("mr");
        sol.addTech("iihq");
        sol.getPlanets().add("mr");
        mecatol.addControl(Mapper.getControlID(sol.getColor()));
        int diceBefore = mecatol.getSpaceCannonDieCount();
        int hitsOnBefore = mecatol.getSpaceCannonHitsOn();
        assertEquals(0, diceBefore, "Mecatol Rex has no printed SPACE CANNON");

        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, sol));
        assertEquals("mrpds", shooter.getKey().getId());
        assertEquals(1, shooter.getKey().getSpaceCannonDieCount(), "Custodia Vigilia grants SPACE CANNON 5 (1 die)");
        assertEquals(5, shooter.getKey().getSpaceCannonHitsOn());
        assertEquals(
                diceBefore,
                mecatol.getSpaceCannonDieCount(),
                "the real collector mutates the Planet here; the sim must not");
        assertEquals(hitsOnBefore, mecatol.getSpaceCannonHitsOn());
    }

    @Test
    void starfallSyntheticCountsTheCompositionAndOnlyWhenTreatedActive() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kolume = harness.player("kolume");
        Tile battleTile = harness.tile("19", "000");
        // Hypothetical fleet that is not on the board: 2 dreadnoughts count (non-fighter ships
        // without SPACE CANNON), 4 fighters do not.
        SimSideInput composition = SimSideInput.hypothetical(kolume, Map.of("dn", 2, "ff", 4));

        ShooterCollection active =
                SimOpenerSelectionHelper.collectScoShooters(harness.game, battleTile, composition, true);
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(active);
        assertEquals("starfallpds", shooter.getKey().getId());
        assertEquals(8, shooter.getKey().getSpaceCannonHitsOn());
        assertEquals(2, shooter.getValue(), "one Starfall die per non-fighter ship without SPACE CANNON, max 3");

        ShooterCollection notActive =
                SimOpenerSelectionHelper.collectScoShooters(harness.game, battleTile, composition, false);
        assertTrue(notActive.isEmpty(), "Starfall Gunnery only fires for the active player");
    }

    @Test
    void thirdPartyShootersTargetAttackerUnlessAlliedWithAttacker() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile pdsTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);

        List<ThirdPartyScoShooters> thirdParties =
                SimOpenerSelectionHelper.collectThirdPartyScoShooters(harness.game, battleTile, sol, mentak);
        assertEquals(1, thirdParties.size());
        assertSame(xxcha, thirdParties.getFirst().shooter());
        assertTrue(thirdParties.getFirst().targetsAttacker(), "non-allied third parties fire at the attacker");
        assertTrue(thirdParties.getFirst().shooters().bound().isEmpty(), "third-party shooters are always unbound");

        sol.setAllianceMembers(xxcha.getFaction());
        thirdParties = SimOpenerSelectionHelper.collectThirdPartyScoShooters(harness.game, battleTile, sol, mentak);
        assertEquals(1, thirdParties.size());
        assertFalse(thirdParties.getFirst().targetsAttacker(), "the attacker's ally fires at the defender instead");
    }

    @Test
    void entropicScarBattleTileBlocksAllSpaceCannon() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Tile battleTile = harness.tile("19", "000");
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);

        assertFalse(collect(harness, battleTile, xxcha).isEmpty(), "in-tile PDS fires without the scar");

        battleTile.addToken("token_entropicscar_async.png", Constants.SPACE);
        assertTrue(
                collect(harness, battleTile, xxcha).isEmpty(), "an Entropic Scar battle tile blocks all Space Cannon");
    }

    @Test
    void smotheredShooterTileSkipsInTileSpaceCannon() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile smotherTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);

        assertFalse(collect(harness, battleTile, xxcha).isEmpty(), "in-tile PDS fires before the smother");

        sol.addTech("tf-smotheringpresence");
        smotherTile.addUnit("vefutii", Units.getUnitKey(UnitType.Spacedock, sol.getColorID()), 1);
        assertTrue(collect(harness, battleTile, xxcha).isEmpty(), "a smothered shooter tile is skipped");
    }

    @Test
    void articlesOfWarStripsXxchaMechSpaceCannon() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Tile battleTile = harness.tile("19", "000");
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Mech, xxcha.getColorID()), 1);

        assertFalse(collect(harness, battleTile, xxcha).isEmpty(), "Indomitus fires SPACE CANNON without the law");

        harness.game.addLaw("articles_war", null);
        assertTrue(collect(harness, battleTile, xxcha).isEmpty(), "Articles of War strips the Xxcha mech");
    }
}
