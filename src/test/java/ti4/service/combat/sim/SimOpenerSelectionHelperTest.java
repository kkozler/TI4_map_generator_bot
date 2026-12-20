package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ShooterCollection;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ThirdPartyScoShooters;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the opener shooter selection ({@link SimOpenerSelectionHelper}), which
 * runs the production collectors on a {@link SimBoard} copy: adjacency reach and the cross-edge
 * cap, planet-carried cannons (the IIHQ Custodia override must not touch the real planet),
 * Starfall counting from a staged fleet, third-party participation with alliance targeting, and
 * the scar/smother/Articles participation gates.
 */
class SimOpenerSelectionHelperTest extends BaseTi4Test {

    private static SimSideInput noComposition(Player player) {
        return new SimSideInput(player, Map.of(), Map.of());
    }

    /** The player's Space Cannon Offence collection on a board copy, without the participation gate. */
    private static ShooterCollection collect(CombatTestHarness harness, Tile tile, Player player) {
        SimBoard board = SimBoard.copyOf(harness.game, tile, player);
        return SimOpenerSelectionHelper.collectRollingUnits(
                board, board.space(), noComposition(board.player(player)), CombatRollType.SpaceCannonOffence);
    }

    /** The shooter's collection with the participation gate for a combat {@code attacker} starts. */
    private static ShooterCollection collectAgainst(
            CombatTestHarness harness, Tile tile, Player shooter, Player attacker) {
        SimBoard board = SimBoard.copyOf(harness.game, tile, attacker);
        List<Player> participants =
                SimOpenerSelectionHelper.spaceCannonOffenceParticipants(board, board.player(attacker));
        return SimOpenerSelectionHelper.collectScoShooters(board, noComposition(board.player(shooter)), participants);
    }

    private static List<ThirdPartyScoShooters> thirdParties(
            CombatTestHarness harness, Tile tile, Player attacker, Player defender) {
        SimBoard board = SimBoard.copyOf(harness.game, tile, attacker);
        List<Player> participants =
                SimOpenerSelectionHelper.spaceCannonOffenceParticipants(board, board.player(attacker));
        return SimOpenerSelectionHelper.collectThirdPartyScoShooters(
                board, board.player(attacker), board.player(defender), participants);
    }

    private static Map.Entry<UnitModel, Integer> onlyUnbound(ShooterCollection shooters) {
        assertTrue(shooters.bound().isEmpty(), "expected no bound shooters");
        assertEquals(1, shooters.unbound().size(), "expected exactly one unbound shooter entry");
        return shooters.unbound().entrySet().iterator().next();
    }

    // Elysium with the Titans hero attached has SPACE CANNON 5 (x3) and no unit carries it, so no
    // PDS cover check sees it; the planet's own cannon still brings its controller into the step.
    @Test
    void aPlanetWithItsOwnSpaceCannonBringsItsControllerIntoSpaceCannonOffence() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player titans = harness.player("titans");
        Tile elysium = harness.tile("55");
        elysium.getUnitHolderFromPlanet("elysium").addControl(Mapper.getControlID(titans.getColor()));
        CombatTestHarness.add(elysium, titans, UnitType.Cruiser, 1);
        CombatTestHarness.add(elysium, sol, UnitType.Destroyer, 1);

        assertTrue(collectAgainst(harness, elysium, titans, sol).isEmpty(), "Elysium has no cannon yet");

        elysium.addToken("attachment_titanshero.png", "elysium");

        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collectAgainst(harness, elysium, titans, sol));
        assertEquals(3, shooter.getKey().getSpaceCannonDieCount());
        assertEquals(5, shooter.getKey().getSpaceCannonHitsOn());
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
    void controlledPlanetWithSpaceCannonBecomesUnboundSyntheticShooter() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile battleTile = harness.tile("19", "000");
        Planet wellon = (Planet) battleTile.getUnitHolders().get("wellon");
        // Geoform grants the planet SPACE CANNON 5 (x3); attachments survive the board copy.
        battleTile.addToken("attachment_titanshero.png", "wellon");

        assertTrue(collect(harness, battleTile, sol).isEmpty(), "uncontrolled planet cannons must not fire");

        wellon.addControl(Mapper.getControlID(sol.getColor()));
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(collect(harness, battleTile, sol));
        assertEquals("wellonpds", shooter.getKey().getId());
        assertEquals(3, shooter.getKey().getSpaceCannonDieCount());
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
                "the collector mutates the board copy's planet, never the real one");
        assertEquals(hitsOnBefore, mecatol.getSpaceCannonHitsOn());
    }

    @Test
    void starfallSyntheticCountsTheStagedFleetAndOnlyForTheActivePlayer() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kolume = harness.player("kolume");
        Player sol = harness.player("sol");
        Tile battleTile = harness.tile("19", "000");
        // Staged fleet that is not on the real board: 2 dreadnoughts count (non-fighter ships
        // without SPACE CANNON), 4 fighters do not.
        SimSideInput composition = SimSideInput.hypothetical(kolume, Map.of("dn", 2, "ff", 4));

        SimBoard activeBoard = SimBoard.copyOf(harness.game, battleTile, kolume);
        activeBoard.placeShips(composition);
        Map.Entry<UnitModel, Integer> shooter = onlyUnbound(SimOpenerSelectionHelper.collectRollingUnits(
                activeBoard, activeBoard.space(), activeBoard.side(composition), CombatRollType.SpaceCannonOffence));
        assertEquals("starfallpds", shooter.getKey().getId());
        assertEquals(8, shooter.getKey().getSpaceCannonHitsOn());
        assertEquals(2, shooter.getValue(), "one Starfall die per non-fighter ship without SPACE CANNON, max 3");
        assertEquals(0, battleTile.getSpaceUnitHolder().getUnitCount(), "staged ships land on the copy only");

        SimBoard otherActiveBoard = SimBoard.copyOf(harness.game, battleTile, sol);
        otherActiveBoard.placeShips(composition);
        ShooterCollection notActive = SimOpenerSelectionHelper.collectRollingUnits(
                otherActiveBoard,
                otherActiveBoard.space(),
                otherActiveBoard.side(composition),
                CombatRollType.SpaceCannonOffence);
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
        // An ally of the attacker only fires when an opponent of the attacker has ships there.
        CombatTestHarness.add(battleTile, mentak, UnitType.Cruiser, 1);

        List<ThirdPartyScoShooters> thirdParties = thirdParties(harness, battleTile, sol, mentak);
        assertEquals(1, thirdParties.size());
        assertEquals(xxcha.getFaction(), thirdParties.getFirst().shooter().getFaction());
        assertTrue(thirdParties.getFirst().targetsAttacker(), "non-allied third parties fire at the attacker");
        assertTrue(thirdParties.getFirst().shooters().bound().isEmpty(), "third-party shooters are always unbound");

        sol.setAllianceMembers(xxcha.getFaction());
        thirdParties = thirdParties(harness, battleTile, sol, mentak);
        assertEquals(1, thirdParties.size());
        assertFalse(thirdParties.getFirst().targetsAttacker(), "the attacker's ally fires at the defender instead");
    }

    @Test
    void entropicScarBattleTileBlocksAllSpaceCannon() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile battleTile = harness.tile("19", "000");
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);
        CombatTestHarness.add(battleTile, sol, UnitType.Cruiser, 1);

        assertFalse(collectAgainst(harness, battleTile, xxcha, sol).isEmpty(), "in-tile PDS fires without the scar");

        battleTile.addToken("token_entropicscar_async.png", Constants.SPACE);
        assertTrue(
                collectAgainst(harness, battleTile, xxcha, sol).isEmpty(),
                "an Entropic Scar battle tile blocks all Space Cannon");
    }

    @Test
    void smotheredShooterTileSkipsInTileSpaceCannon() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile smotherTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);

        CombatTestHarness.add(battleTile, sol, UnitType.Cruiser, 1);

        assertFalse(collectAgainst(harness, battleTile, xxcha, sol).isEmpty(), "in-tile PDS fires before the smother");

        sol.addTech("tf-smotheringpresence");
        smotherTile.addUnit("vefutii", Units.getUnitKey(UnitType.Spacedock, sol.getColorID()), 1);
        assertTrue(collectAgainst(harness, battleTile, xxcha, sol).isEmpty(), "a smothered shooter tile is skipped");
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
