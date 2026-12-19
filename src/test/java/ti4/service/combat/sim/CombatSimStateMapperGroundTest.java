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
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.TemporaryCombatModifierModel;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.CombatStatsService;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-8 stage-4 ground state mapping: planet-holder
 * parameterization of the modifier pipeline, ground side inputs ({@code fromPlanet},
 * {@code hypotheticalGround}), holder-local damage seeding, the verified structure story (no
 * fodder — see {@code CombatSimStateMapper.mapGroundCombat}'s javadoc), and the ground branch of
 * the sustain-denial replica. Space mappings are pinned byte-identical by construction (every
 * pre-existing entry point delegates with the space holder) and by the untouched space suites.
 */
class CombatSimStateMapperGroundTest extends BaseTi4Test {

    @Test
    void groundCompositionMapsCombatRoundProfilesAgainstThePlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 3);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimSideInput solSide = SimSideInput.fromPlanet(tile, wellon, sol);
        SimSideInput mentakSide = SimSideInput.fromPlanet(tile, wellon, mentak);
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, wellon, solSide, mentakSide, CombatRollType.combatround);

        assertEquals(2, groups.size());
        for (Map.Entry<UnitModel, Integer> entry : solSide.unitCounts().entrySet()) {
            CombatStatsService.CombatRoundProfile profile =
                    CombatStatsService.getCombatRoundProfile(true, entry.getKey(), sol, tile, mentak, false);
            SimUnitGroup group = findByUnitId(groups, entry.getKey().getId());
            assertEquals(profile.diceCount(), group.dicePerUnit());
            assertEquals(profile.hitsOn(), group.hitsOn());
            assertEquals(entry.getValue(), group.quantity());
        }
    }

    @Test
    void groundBoundTempModAppliesOnlyToThePlanetMapping() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);

        int planetBefore = mapWellonInfantryHitsOn(harness, tile, sol, mentak);
        int spaceBefore = mapSpaceCruiserHitsOn(harness, tile, sol, mentak);

        // Shock Troops declared for the ground combat on Wellon: ONE_COMBAT persistence binds by
        // system AND holder name, so the planet mapping applies it and the space mapping of the
        // very same tile must not — the holder-parameterization proof.
        TemporaryCombatModifierModel shockTroops =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "shock_troops", sol.getNumberOfTurns());
        shockTroops.setUseInSystem(tile.getTileModel().getId());
        shockTroops.setUseInUnitHolder("wellon");
        sol.addTempCombatMod(shockTroops);

        assertEquals(planetBefore - 1, mapWellonInfantryHitsOn(harness, tile, sol, mentak));
        assertEquals(spaceBefore, mapSpaceCruiserHitsOn(harness, tile, sol, mentak));
        assertEquals(1, sol.getTempCombatModifiers().size(), "mapping must not prune declared temp mods");
    }

    private static int mapWellonInfantryHitsOn(CombatTestHarness harness, Tile tile, Player sol, Player mentak) {
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromPlanet(tile, wellon, sol),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatRollType.combatround);
        return findByAsyncId(groups, "gf").hitsOn();
    }

    private static int mapSpaceCruiserHitsOn(CombatTestHarness harness, Tile tile, Player sol, Player mentak) {
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        return findByAsyncId(groups, "ca").hitsOn();
    }

    @Test
    void mechTagFlowsOnPlanetCompositions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromPlanet(tile, wellon, sol),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatRollType.combatround);

        assertTrue((findByAsyncId(groups, "mf").tags() & SimUnitTags.MECH) != 0);
        assertEquals(0, findByAsyncId(groups, "gf").tags() & SimUnitTags.MECH);
    }

    @Test
    void damagedSeedingIsHolderLocalOnPlanets() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("30"); // Mellon + Zohbat: two planets in one system
        CombatTestHarness.add(tile, "mellon", sol, UnitType.Mech, 2);
        CombatTestHarness.add(tile, "zohbat", sol, UnitType.Mech, 1);
        CombatTestHarness.damage(tile, "mellon", sol, UnitType.Mech, 1);
        Planet mellon = (Planet) tile.getUnitHolders().get("mellon");
        Planet zohbat = (Planet) tile.getUnitHolders().get("zohbat");

        SimSideInput mellonSide = SimSideInput.fromPlanet(tile, mellon, sol);
        SimSideInput zohbatSide = SimSideInput.fromPlanet(tile, zohbat, sol);

        assertEquals(1, mellonSide.damagedCounts().size());
        assertEquals(1, mellonSide.damagedCounts().values().iterator().next(), "only Mellon's own damage state seeds");
        assertTrue(zohbatSide.damagedCounts().isEmpty(), "damage on Mellon must not mark Zohbat");
        assertTrue(
                SimSideInput.fromTile(tile, sol).damagedCounts().isEmpty(),
                "a damaged mech on a planet is no space participant and must not seed the space mapping");
    }

    @Test
    void naaluCommittedFightersFlowThroughFromPlanet() {
        CombatTestHarness harness = new CombatTestHarness();
        Player naalu = harness.player("naalu");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        // Committed fighters live as real fighter units on the planet holder; the ground
        // selection filter (getIsGroundForce() || getIsShip()) admits them with no special case.
        CombatTestHarness.add(tile, "wellon", naalu, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, "wellon", naalu, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimSideInput naaluSide = SimSideInput.fromPlanet(tile, wellon, naalu);
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                wellon,
                naaluSide,
                SimSideInput.fromPlanet(tile, wellon, sol),
                CombatRollType.combatround);

        assertEquals(2, findByAsyncId(groups, "ff").quantity());
        assertTrue(findByAsyncId(groups, "ff").fighter());
        assertEquals(1, findByAsyncId(groups, "gf").quantity());
    }

    @Test
    void hypotheticalGroundKeepsOnlyGroundForces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");

        SimSideInput input = SimSideInput.hypotheticalGround(sol, Map.of("gf", 3, "mf", 1, "dn", 2, "pd", 1));

        assertEquals(2, input.unitCounts().size(), "ships and plain PDS are filtered out");
        assertTrue(input.unitCounts().keySet().stream().allMatch(UnitModel::getIsGroundForce));
    }

    @Test
    void helTitanCountsAsAGroundForceInHypotheticalGround() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");

        SimSideInput input = SimSideInput.hypotheticalGround(titans, Map.of("pd", 2));

        assertEquals(1, input.unitCounts().size(), "the Hel Titan is a ground force and stays");
        Map.Entry<UnitModel, Integer> entry =
                input.unitCounts().entrySet().iterator().next();
        assertEquals("pd", entry.getKey().getAsyncId());
        assertEquals(2, entry.getValue());
    }

    @Test
    void structuresTheBotNeverKillsStayOutOfTheGroundSpec() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Spacedock, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapGroundCombat(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromPlanet(tile, wellon, mentak),
                SimSideInput.fromPlanet(tile, wellon, sol));

        // The bot's auto-assign can only ever destroy pds belonging to a Hel-Titan owner
        // (ButtonHelperModifyUnits.shouldProcessUnit); sol's plain PDS and space dock are never
        // assigned a hit and stay out of the sim entirely — not as fodder, not at all.
        assertEquals(1, spec.defenderGroups().size());
        assertEquals("gf", spec.defenderGroups().getFirst().asyncId());
        assertTrue(
                spec.defenderGroups().stream().allMatch(group -> (group.tags() & SimUnitTags.STRUCTURE_FODDER) == 0),
                "the ground mapping never emits STRUCTURE_FODDER");
        assertTrue(
                spec.attackerGroups().stream().allMatch(group -> (group.tags() & SimUnitTags.STRUCTURE_FODDER) == 0));
    }

    @Test
    void helTitanMapsAsARealParticipantNotFodder() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimSideInput titansSide = SimSideInput.fromPlanet(tile, wellon, titans);
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapGroundCombat(
                harness.game, tile, wellon, SimSideInput.fromPlanet(tile, wellon, sol), titansSide);

        SimUnitGroup helTitan = findByAsyncId(spec.defenderGroups(), "pd");
        assertEquals(2, helTitan.quantity());
        assertEquals(1, helTitan.dicePerUnit(), "the Hel Titan rolls its printed ground-combat die");
        assertTrue(helTitan.sustainDamage());
        assertEquals(0, helTitan.tags() & SimUnitTags.STRUCTURE_FODDER, "a real participant, never fodder");
        UnitModel helTitanModel = titansSide.unitCounts().keySet().stream()
                .filter(unit -> "pd".equals(unit.getAsyncId()))
                .findFirst()
                .orElseThrow();
        assertEquals(
                CombatStatsService.getCombatRoundProfile(true, helTitanModel, titans, tile, sol, false)
                        .hitsOn(),
                helTitan.hitsOn());
    }

    @Test
    void opposingMentakMechDeniesGroundSustainUnlessArticlesOfWar() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Mech, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        assertFalse(
                mapWellonMechSustains(harness, tile, sol, mentak),
                "the opposing Mentak mech denies sol's ground sustains");
        assertTrue(mapWellonMechSustains(harness, tile, mentak, sol), "the Mentak side itself keeps its sustains");

        harness.game.addLaw("articles_war", null);
        assertTrue(
                mapWellonMechSustains(harness, tile, sol, mentak), "Articles of War disables the Mentak mech's denial");
    }

    private static boolean mapWellonMechSustains(CombatTestHarness harness, Tile tile, Player self, Player other) {
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromPlanet(tile, wellon, self),
                SimSideInput.fromPlanet(tile, wellon, other),
                CombatRollType.combatround);
        return findByAsyncId(groups, "mf").sustainDamage();
    }

    @Test
    void mentakMechDenialIsHolderLocalAndGroundOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("30");
        CombatTestHarness.add(tile, "mellon", mentak, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "zohbat", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "zohbat", mentak, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        Planet zohbat = (Planet) tile.getUnitHolders().get("zohbat");

        List<SimUnitGroup> zohbatGroups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                zohbat,
                SimSideInput.fromPlanet(tile, zohbat, sol),
                SimSideInput.fromPlanet(tile, zohbat, mentak),
                CombatRollType.combatround);
        List<SimUnitGroup> spaceGroups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertTrue(
                findByAsyncId(zohbatGroups, "mf").sustainDamage(),
                "the Mentak mech on Mellon has no reach onto Zohbat (the bot reads only the combat holder)");
        assertTrue(
                findByAsyncId(spaceGroups, "dn").sustainDamage(),
                "the Mentak mech never denies space sustains (the bot's gate is space=false only)");
    }

    @Test
    void opposingMentakFlagshipInSpaceDoesNotDenyGroundSustain() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        List<SimUnitGroup> groundGroups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromPlanet(tile, wellon, sol),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatRollType.combatround);
        List<SimUnitGroup> spaceGroups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        // The bot's flagship gate counts flagships on the combat holder itself
        // (ButtonHelperModifyUnits.java:84-89) — a flagship is never on a planet holder, so the
        // denial reaches the space combat below but not the ground combat.
        assertTrue(findByAsyncId(groundGroups, "mf").sustainDamage());
        assertFalse(findByAsyncId(spaceGroups, "dn").sustainDamage());
    }

    @Test
    void mapGroundCombatDetectsGroundAutoEffectsAndMergesHypotheticals() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        sol.addTech("da");

        SimSideInput attacker = SimSideInput.fromPlanet(tile, wellon, sol);
        SimSideInput defender = SimSideInput.fromPlanet(tile, wellon, mentak);
        CombatSimStateMapper.SimBattleSpec groundSpec =
                CombatSimStateMapper.mapGroundCombat(harness.game, tile, wellon, attacker, defender);

        assertEquals(SimCombatKind.GROUND, groundSpec.kind());
        assertTrue(groundSpec.volleySpecs().isEmpty(), "rounds only — invasion volleys are mapInvasion's job");
        // The milestone-8 stage-5 detector split: ground duration effects now auto-detect on the
        // rounds-only ground mapping too (this assertion was the stage-4 tripwire, deliberately
        // flipped when ground detection landed).
        assertEquals(
                List.of(new SimEffect.DuraniumArmor()),
                groundSpec.attackerEffects().effects());
        CombatSimStateMapper.SimBattleSpec spaceSpec = CombatSimStateMapper.mapSpaceCombat(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        assertEquals(SimCombatKind.SPACE, spaceSpec.kind());
        assertTrue(
                spaceSpec.attackerEffects().effects().contains(new SimEffect.DuraniumArmor()),
                "test premise: the same holding auto-detects on the space mapping");

        CombatSimStateMapper.SimBattleSpec withHypotheticals = CombatSimStateMapper.mapGroundCombat(
                harness.game,
                tile,
                wellon,
                attacker.withHypotheticals(new SimHypotheticals(
                        List.of(),
                        List.of(new SimEffect.DuraniumArmor(), new SimEffect.DuraniumArmor()),
                        SustainPolicy.AVOID_DIRECT_HIT,
                        false)),
                defender);
        assertEquals(
                List.of(new SimEffect.DuraniumArmor()),
                withHypotheticals.attackerEffects().effects(),
                "hypothetical effects flow, exact duplicates collapse");
        assertEquals(
                SustainPolicy.AVOID_DIRECT_HIT,
                withHypotheticals.attackerEffects().sustainPolicy(),
                "the hypothetical sustain policy threads through");
        assertEquals(
                SustainPolicy.RISK_DIRECT_HIT,
                withHypotheticals.defenderEffects().sustainPolicy());
    }

    private static SimUnitGroup findByUnitId(List<SimUnitGroup> groups, String unitId) {
        return groups.stream()
                .filter(group -> group.unitId().equals(unitId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no group with unitId " + unitId));
    }

    private static SimUnitGroup findByAsyncId(List<SimUnitGroup> groups, String asyncId) {
        return groups.stream()
                .filter(group -> group.asyncId().equals(asyncId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no group with asyncId " + asyncId));
    }
}
