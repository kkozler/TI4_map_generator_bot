package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.CombatModifierModel;
import ti4.model.NamedCombatModifierModel;
import ti4.model.TemporaryCombatModifierModel;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-2 state mapping (docs/combat-odds/DESIGN.md): damaged
 * seeding, mapping-time sustain strips, hypothetical-vs-real equivalence, and read-only
 * temp-modifier scoping. Statistical behavior is covered by the engine's own tests; consistency
 * with the production roll path is covered by {@code CombatSimStateMapperConsistencyTest}.
 */
class CombatSimStateMapperTest extends BaseTi4Test {

    @Test
    void hypotheticalCompositionMatchingRealTileMapsIdentically() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(tile, sol, UnitType.Carrier, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);

        SimSideInput real = SimSideInput.fromTile(tile, sol);
        SimSideInput hypothetical = SimSideInput.hypothetical(sol, Map.of("dn", 2, "ff", 3, "cv", 1));
        SimSideInput defender = SimSideInput.fromTile(tile, mentak);

        assertEquals(
                CombatSimStateMapper.mapSide(harness.game, tile, real, defender),
                CombatSimStateMapper.mapSide(harness.game, tile, hypothetical, defender));
    }

    @Test
    void hypotheticalCompositionResolvesOwnedUnitUpgrades() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        sol.addOwnedUnitByID("dreadnought2");

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                SimSideInput.hypothetical(sol, Map.of("dn", 2)),
                SimSideInput.fromTile(tile, mentak));

        assertEquals(1, groups.size());
        assertEquals("dreadnought2", groups.getFirst().unitId());
    }

    @Test
    void hypotheticalCompositionKeepsOnlyShips() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);

        SimSideInput input = SimSideInput.hypothetical(sol, Map.of("dn", 1, "gf", 5, "pd", 1));

        assertEquals(1, input.unitCounts().size());
        assertEquals("dn", input.unitCounts().keySet().iterator().next().getAsyncId());
    }

    @Test
    void damagedSeedingCountsOnlySustainersAndCapsAtQuantity() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        // More damage markers than participating dreadnoughts, plus damage on a non-sustainer.
        tile.addUnitDamage(Constants.SPACE, Units.getUnitKey(UnitType.Dreadnought, sol.getColorID()), 2);
        tile.addUnitDamage(Constants.SPACE, Units.getUnitKey(UnitType.Destroyer, sol.getColorID()), 1);

        SimSideInput input = SimSideInput.fromTile(tile, sol);

        assertEquals(1, input.damagedCounts().size());
        Map.Entry<UnitModel, Integer> seeded =
                input.damagedCounts().entrySet().iterator().next();
        assertEquals("dn", seeded.getKey().getAsyncId());
        assertEquals(1, seeded.getValue());
    }

    @Test
    void opposingMentakFlagshipDeniesSustainOnlyForTheOtherSide() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);

        SimSideInput solInput = SimSideInput.fromTile(tile, sol);
        SimSideInput mentakInput = SimSideInput.fromTile(tile, mentak);
        List<SimUnitGroup> solGroups = CombatSimStateMapper.mapSide(harness.game, tile, solInput, mentakInput);
        List<SimUnitGroup> mentakGroups = CombatSimStateMapper.mapSide(harness.game, tile, mentakInput, solInput);

        assertFalse(findByAsyncId(solGroups, "dn").sustainDamage());
        assertTrue(findByAsyncId(mentakGroups, "dn").sustainDamage());
    }

    @Test
    void publicizeWeaponSchematicsStripsWarSunSustainOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        sol.addOwnedUnitByID("warsun");
        CombatTestHarness.add(tile, sol, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        harness.game.addLaw("schematics", null);

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertFalse(findByAsyncId(groups, "ws").sustainDamage());
        assertTrue(findByAsyncId(groups, "dn").sustainDamage());
    }

    @Test
    void oneCombatTempModOnlyAppliesToItsBoundSystem() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile boundTile = harness.tile("19");
        Tile otherTile = harness.tile("20");
        CombatTestHarness.add(boundTile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(otherTile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(boundTile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(otherTile, mentak, UnitType.Cruiser, 1);

        TemporaryCombatModifierModel shockTroops =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "shock_troops", sol.getNumberOfTurns());
        shockTroops.setUseInSystem(boundTile.getTileModel().getId());
        shockTroops.setUseInUnitHolder(Constants.SPACE);
        sol.addTempCombatMod(shockTroops);

        assertEquals(6, mapSolCruiserHitsOn(harness, boundTile, sol, mentak));
        assertEquals(7, mapSolCruiserHitsOn(harness, otherTile, sol, mentak));
        assertEquals(1, sol.getTempCombatModifiers().size(), "mapping must not prune declared temp mods");
    }

    private static int mapSolCruiserHitsOn(CombatTestHarness harness, Tile tile, Player sol, Player mentak) {
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        return findByAsyncId(groups, "ca").hitsOn();
    }

    private static SimUnitGroup findByAsyncId(List<SimUnitGroup> groups, String asyncId) {
        return groups.stream()
                .filter(group -> group.asyncId().equals(asyncId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no group with asyncId " + asyncId));
    }

    @Test
    void declaredOneRoundModShapesOnlyTheFirstRoundThreshold() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        TemporaryCombatModifierModel moraleBoost =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns());
        sol.addNewTempCombatMod(moraleBoost);

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        // Morale Boost is ONE_ROUND: the real path consumes it after one combat round, so it
        // partitions into the first-round-only modifier list and leaves the steady threshold.
        assertEquals(6, findByAsyncId(groups, "ca").firstRoundHitsOn());
        assertEquals(7, findByAsyncId(groups, "ca").hitsOn());
    }

    @Test
    void declaredOneCombatModShapesBothThresholds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        // Shock Troops (+1, ONE_COMBAT persistence) lasts the whole combat: it must land in the
        // persistent modifier list and move the steady and first-round thresholds together.
        TemporaryCombatModifierModel shockTroops =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "shock_troops", sol.getNumberOfTurns());
        sol.addNewTempCombatMod(shockTroops);

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertEquals(6, findByAsyncId(groups, "ca").hitsOn());
        assertEquals(6, findByAsyncId(groups, "ca").firstRoundHitsOn());
    }

    @Test
    void declaredCombatRoundTempModsNeverReachOpenerVolleyThresholds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);

        CombatSimStateMapper.SimBattleSpec withoutMod = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        TemporaryCombatModifierModel moraleBoost =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns());
        sol.addNewTempCombatMod(moraleBoost);
        CombatSimStateMapper.SimBattleSpec withMod = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        // The declared combat-round mod boosts the combat groups' first round...
        assertFalse(withoutMod.attackerGroups().equals(withMod.attackerGroups()), "test premise: the mod must apply");
        assertEquals(
                findByAsyncId(withoutMod.attackerGroups(), "dd").firstRoundHitsOn() - 1,
                findByAsyncId(withMod.attackerGroups(), "dd").firstRoundHitsOn());
        // ...but the AFB volley (and any opener volley) is scoped by forCombatAbility and must
        // be untouched by combat-round temp mods.
        assertFalse(withMod.volleySpecs().isEmpty(), "test premise: the battle has opener volleys");
        assertEquals(withoutMod.volleySpecs(), withMod.volleySpecs());
    }

    @Test
    void expandedBattleSpecFeedsTheEngine() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);
        tile.addUnitDamage(Constants.SPACE, Units.getUnitKey(UnitType.Dreadnought, sol.getColorID()), 1);

        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombat(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        List<SimUnit> attackerUnits = spec.attackerUnits();

        assertEquals(2, attackerUnits.size());
        assertEquals(1, attackerUnits.stream().filter(SimUnit::startsDamaged).count());
        CombatSimResult result =
                CombatSimulator.simulate(attackerUnits, spec.defenderUnits(), 1000, new java.util.SplittableRandom(42));
        assertEquals(1000, result.iterations());
    }

    @Test
    void readDeclaredTempModsFiltersByRollTypeAndOpponentFlag() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);
        TemporaryCombatModifierModel moraleBoost =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns());
        sol.addNewTempCombatMod(moraleBoost);

        assertEquals(
                1,
                CombatSimStateMapper.readDeclaredTempMods(
                                sol, tile.getTileModel(), space, false, CombatRollType.combatround)
                        .size());
        assertTrue(CombatSimStateMapper.readDeclaredTempMods(
                        sol, tile.getTileModel(), space, true, CombatRollType.combatround)
                .isEmpty());
        assertTrue(CombatSimStateMapper.readDeclaredTempMods(sol, tile.getTileModel(), space, false, CombatRollType.AFB)
                .isEmpty());
        assertEquals(1, sol.getNewTempCombatModifiers().size(), "reading must not consume the declaration");
    }

    @Test
    void hypotheticalMoraleBoostMapsIdenticallyToDeclaringIt() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        TemporaryCombatModifierModel declaration =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns());
        NamedCombatModifierModel moraleBoostNamed =
                new NamedCombatModifierModel(declaration.getModifier(), Mapper.getRelatedName("mb1", Constants.AC));

        // The what-if leg runs first, against a player with no declaration at all — whatever it
        // maps cannot come from Player state.
        List<SimUnitGroup> hypotheticalGroups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                SimSideInput.fromTile(tile, sol)
                        .withHypotheticals(new SimHypotheticals(List.of(moraleBoostNamed), false)),
                SimSideInput.fromTile(tile, mentak));
        assertTrue(sol.getTempCombatModifiers().isEmpty(), "the what-if leg must not declare anything");
        assertTrue(sol.getNewTempCombatModifiers().isEmpty(), "the what-if leg must not declare anything");

        sol.addNewTempCombatMod(declaration);
        List<SimUnitGroup> declaredGroups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertEquals(declaredGroups, hypotheticalGroups);
        assertEquals(6, findByAsyncId(hypotheticalGroups, "ca").firstRoundHitsOn());
        assertEquals(7, findByAsyncId(hypotheticalGroups, "ca").hitsOn());
        assertEquals(1, sol.getNewTempCombatModifiers().size(), "mapping must not consume the declaration");
    }

    @Test
    void opponentTargetedHypotheticalModLandsOnTheOtherSidesThresholds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        // No data-driven combat-round temp mod targets the opponent today, so pin the routing
        // with a synthetic -1 built the way the temp-mod machinery would carry it.
        CombatModifierModel minusOne = new CombatModifierModel();
        minusOne.setAlias("test_whatif_minus1_opponent");
        minusOne.setType("DIE_MOD");
        minusOne.setValue(-1);
        minusOne.setPersistenceType((String) Constants.MOD_TEMP_ONE_COMBAT);
        minusOne.setForCombatAbility(CombatRollType.combatround);
        minusOne.setScope("");
        minusOne.setApplyToOpponent(true);
        minusOne.setRelated(List.of());
        SimSideInput solSide = SimSideInput.fromTile(tile, sol)
                .withHypotheticals(new SimHypotheticals(
                        List.of(new NamedCombatModifierModel(minusOne, "test opponent-targeted what-if")), false));
        SimSideInput mentakSide = SimSideInput.fromTile(tile, mentak);

        List<SimUnitGroup> mentakGroups = CombatSimStateMapper.mapSide(harness.game, tile, mentakSide, solSide);
        List<SimUnitGroup> solGroups = CombatSimStateMapper.mapSide(harness.game, tile, solSide, mentakSide);

        assertEquals(8, findByAsyncId(mentakGroups, "ca").hitsOn(), "sol's -1 what-if lands on mentak");
        assertEquals(8, findByAsyncId(mentakGroups, "ca").firstRoundHitsOn(), "ONE_COMBAT shapes both thresholds");
        assertEquals(7, findByAsyncId(solGroups, "ca").hitsOn(), "the carrier's own side is untouched");
    }

    @Test
    void combatRoundHypotheticalsNeverShiftVolleyGroupThresholds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        NamedCombatModifierModel moraleBoostNamed = new NamedCombatModifierModel(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns())
                        .getModifier(),
                Mapper.getRelatedName("mb1", Constants.AC));

        CombatSimStateMapper.SimBattleSpec without = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));
        CombatSimStateMapper.SimBattleSpec with = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game,
                tile,
                SimSideInput.fromTile(tile, sol)
                        .withHypotheticals(new SimHypotheticals(List.of(moraleBoostNamed), false)),
                SimSideInput.fromTile(tile, mentak));

        assertFalse(without.attackerGroups().equals(with.attackerGroups()), "test premise: the what-if applies");
        assertEquals(
                findByAsyncId(without.attackerGroups(), "dd").firstRoundHitsOn() - 1,
                findByAsyncId(with.attackerGroups(), "dd").firstRoundHitsOn());
        assertFalse(with.volleySpecs().isEmpty(), "test premise: the battle has opener volleys");
        assertEquals(without.volleySpecs(), with.volleySpecs());
    }

    @Test
    void gravitonHypotheticalFlipsScoAssignmentWithoutTouchingState() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);

        SimSideInput attacker = SimSideInput.fromTile(tile, xxcha);
        SimSideInput defender = SimSideInput.fromTile(tile, sol);
        CombatSimStateMapper.SimBattleSpec without =
                CombatSimStateMapper.mapSpaceCombatWithOpeners(harness.game, tile, attacker, defender);
        CombatSimStateMapper.SimBattleSpec with = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, attacker.withHypotheticals(new SimHypotheticals(List.of(), true)), defender);

        // The Xxcha flagship's SPACE CANNON volley targets sol: the hypothetical Graviton
        // declaration must flip its assignment policy to fighters-last.
        SimVolleySpec withoutSco = findScoVolleyTargetingDefender(without);
        SimVolleySpec withSco = findScoVolleyTargetingDefender(with);
        assertEquals(SimAssignmentPolicy.SPACE_CANNON_SHIPS, withoutSco.policy());
        assertEquals(SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST, withSco.policy());
        assertEquals(withoutSco.groups(), withSco.groups(), "only the policy flips, not the shooters");
        assertTrue(
                harness.game.getStoredValue(xxcha.getFaction() + "graviton").isEmpty(),
                "the real declaration writes the stored value; the what-if must not");
        assertTrue(xxcha.getExhaustedTechs().isEmpty(), "the real declaration exhausts the tech; the what-if must not");
    }

    private static SimVolleySpec findScoVolleyTargetingDefender(CombatSimStateMapper.SimBattleSpec spec) {
        return spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.SPACE_CANNON_OFFENSE)
                .filter(volley -> !volley.targetsAttacker())
                .findFirst()
                .orElseThrow(() -> new AssertionError("no SPACE CANNON volley targeting the defender"));
    }

    @Test
    void mappedGroupsCarryTargetClassFlags() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertTrue(findByAsyncId(groups, "ff").fighter());
        assertTrue(findByAsyncId(groups, "ff").ship());
        assertFalse(findByAsyncId(groups, "dn").fighter());
        assertTrue(findByAsyncId(groups, "dn").ship());
    }
}
