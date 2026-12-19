package ti4.service.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ti4.contest.replay.core.CombatRollPayload;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.TemporaryCombatModifierModel;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimUnitGroup;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Milestone 2 consistency test (docs/combat-odds/DESIGN.md): for a corpus of game states, the
 * simulator's state mapping must produce exactly the per-group roll specs — quantity, dice per
 * unit, extra dice, effective hit threshold — that {@code CombatRollService.rollForUnitsWithResult}
 * rolls with. The real roll path runs with spoofed dice and its structured
 * {@link CombatRollPayload} is compared group-by-group against {@link CombatSimStateMapper}
 * output. The mapper always runs first, both because a sim request precedes any real roll and to
 * prove the mapping is read-only (the real path mutates temp-mod state, stored values, etc.).
 */
class CombatSimStateMapperConsistencyTest extends BaseTi4Test {

    @Test
    void mixedFleetsWithDamageMatchRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(tile, sol, UnitType.Carrier, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);
        tile.addUnitDamage(Constants.SPACE, Units.getUnitKey(UnitType.Dreadnought, sol.getColorID()), 1);

        List<SimUnitGroup> solGroups = assertSideMatchesRealRoll(harness.game, tile, sol, mentak);
        assertSideMatchesRealRoll(harness.game, tile, mentak, sol);

        SimUnitGroup dreadnoughts = groupByAsyncId(solGroups).get("dn");
        assertEquals(1, dreadnoughts.startsDamagedCount());
        assertTrue(dreadnoughts.sustainDamage());
    }

    @Test
    void sardakkUnrelentingAbilityModifierMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sardakk = harness.player("sardakk");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sardakk, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, sardakk, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);

        List<SimUnitGroup> groups = assertSideMatchesRealRoll(harness.game, tile, sardakk, sol);

        // Unrelenting: +1 on every roll, so the dreadnoughts' printed 5 becomes an effective 4.
        assertEquals(4, groupByAsyncId(groups).get("dn").hitsOn());
    }

    @Test
    void gheminaRuleOfTwoConditionalHomebrewModifierMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player ghemina = harness.player("ghemina");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, ghemina, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, ghemina, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);

        List<SimUnitGroup> groups = assertSideMatchesRealRoll(harness.game, tile, ghemina, sol);

        // Rule of Two: with exactly two matching non-fighter ships those ships get +2, so the
        // printed 7 cruisers hit on 5; the fighters keep their printed 9.
        Map<String, SimUnitGroup> byId = groupByAsyncId(groups);
        assertEquals(5, byId.get("ca").hitsOn());
        assertEquals(9, byId.get("ff").hitsOn());
    }

    @Test
    void winnuFlagshipExtraRollScalingMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player winnu = harness.player("winnu");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, winnu, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 4);

        List<SimUnitGroup> groups = assertSideMatchesRealRoll(harness.game, tile, winnu, sol);

        // The Salai Sai Corian rolls one die per opposing non-fighter ship (0 printed dice).
        SimUnitGroup flagship = groupByAsyncId(groups).get("fs");
        assertEquals(0, flagship.dicePerUnit());
        assertEquals(3, flagship.extraDice());
    }

    @Test
    void declaredMoraleBoostIsIncludedWithoutConsumingIt() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        TemporaryCombatModifierModel moraleBoost =
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns());
        sol.addNewTempCombatMod(moraleBoost);

        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        // Mapping must see the declared +1 without consuming or re-binding the declaration —
        // and, because the real path consumes ONE_ROUND mods after one combat round, only the
        // first-round threshold may carry it: the steady-state threshold stays printed.
        assertEquals(6, groupByAsyncId(groups).get("ca").firstRoundHitsOn());
        assertEquals(7, groupByAsyncId(groups).get("ca").hitsOn());
        assertEquals(1, sol.getNewTempCombatModifiers().size());
        assertTrue(sol.getTempCombatModifiers().isEmpty());

        // The real roll path (which is allowed to mutate) must agree with what was mapped.
        assertSideMatchesRealRollAgainstGroups(harness.game, tile, sol, mentak, groups);
    }

    @Test
    void winnuCommanderConditionalModifierOnMecatolMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player winnu = harness.player("winnu");
        Player sol = harness.player("sol");
        Tile mecatol = harness.tile("112");
        CombatTestHarness.add(mecatol, winnu, UnitType.Cruiser, 1);
        CombatTestHarness.add(mecatol, sol, UnitType.Carrier, 1);

        List<SimUnitGroup> groups = assertSideMatchesRealRoll(harness.game, mecatol, winnu, sol);

        // Rickar Rickani: +2 in the Mecatol Rex system.
        assertEquals(5, groupByAsyncId(groups).get("ca").hitsOn());
    }

    private static List<SimUnitGroup> assertSideMatchesRealRoll(Game game, Tile tile, Player player, Player opponent) {
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                game, tile, SimSideInput.fromTile(tile, player), SimSideInput.fromTile(tile, opponent));
        assertSideMatchesRealRollAgainstGroups(game, tile, player, opponent, groups);
        return groups;
    }

    private static void assertSideMatchesRealRollAgainstGroups(
            Game game, Tile tile, Player player, Player opponent, List<SimUnitGroup> groups) {
        List<CombatRollPayload.UnitRoll> unitRolls =
                SpoofedRealRollDriver.runRealRoll(game, tile, player, opponent, CombatRollType.combatround);
        Map<String, CombatRollPayload.UnitRoll> realByAsyncId = unitRolls.stream()
                .filter(roll -> roll.segmentType() == CombatRollPayload.RollSegmentType.PRIMARY)
                .collect(Collectors.toMap(CombatRollPayload.UnitRoll::asyncId, Function.identity()));
        Map<String, SimUnitGroup> mappedByAsyncId = groupByAsyncId(groups);

        for (CombatRollPayload.UnitRoll real : realByAsyncId.values()) {
            SimUnitGroup mapped = mappedByAsyncId.get(real.asyncId());
            assertTrue(mapped != null, "real roll had a group the mapper missed: " + real.asyncId());
            assertEquals(real.quantity(), mapped.quantity(), "quantity for " + real.asyncId());
            assertEquals(real.dicePerUnit(), mapped.dicePerUnit(), "dice per unit for " + real.asyncId());
            assertEquals(real.extraDice(), mapped.extraDice(), "extra dice for " + real.asyncId());
            // The real path's effective threshold is a ROUND-1 number: it folds in declared
            // ONE_ROUND temp mods, which it consumes after the round it just rolled.
            assertEquals(
                    Math.clamp(real.effectiveThreshold(), 1, 11),
                    mapped.firstRoundHitsOn(),
                    "first-round effective hit threshold for " + real.asyncId());
        }
        for (SimUnitGroup mapped : mappedByAsyncId.values()) {
            if (!realByAsyncId.containsKey(mapped.asyncId())) {
                assertEquals(
                        0,
                        mapped.totalDice(),
                        "mapper group " + mapped.asyncId() + " rolls dice but the real path skipped it");
            }
        }
    }

    private static Map<String, SimUnitGroup> groupByAsyncId(List<SimUnitGroup> groups) {
        Map<String, SimUnitGroup> byId = new HashMap<>();
        for (SimUnitGroup group : groups) {
            byId.put(group.asyncId(), group);
        }
        return byId;
    }
}
