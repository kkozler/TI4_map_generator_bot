package ti4.service.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ti4.contest.replay.core.CombatRollPayload;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.TemporaryCombatModifierModel;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimUnitGroup;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Milestone 8 consistency oracle for ground combat rounds (docs/combat-odds/DESIGN.md): for a
 * corpus of planet fixtures, the groups produced by
 * {@link CombatSimStateMapper#mapGroundCombat} must carry exactly the per-group roll specs —
 * quantity, dice per unit, extra dice, effective hit threshold — that the production roll path
 * rolls with for a {@code combatround} roll on the same planet holder, as captured in the
 * structured {@link CombatRollPayload} by the holder-parameterized {@link SpoofedRealRollDriver}.
 * The mapper always runs first, both because a sim request precedes any real roll and to prove
 * the mapping is read-only (the real path mutates temp-mod state and stored values).
 */
class CombatSimGroundConsistencyTest extends BaseTi4Test {

    @Test
    void infantryMechMixesWithDamageMatchTheRealGroundRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 3);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 2);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.damage(tile, "wellon", sol, UnitType.Mech, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, sol, xxcha);
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, sol, xxcha, spec.attackerGroups());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, xxcha, sol, spec.defenderGroups());

        SimUnitGroup solMechs = groupByAsyncId(spec.attackerGroups()).get("mf");
        assertTrue(solMechs.sustainDamage(), "the ZS Thunderbolt sustains");
        assertEquals(1, solMechs.startsDamagedCount(), "holder-local damage seeding");
    }

    @Test
    void mentakMechDenialStripsTheOpposingMechSustainOnGround() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Mech, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, sol, mentak);

        // Moll Terminus: units opposing a Mentak mech on the planet lose SUSTAIN DAMAGE — the
        // ground branch of the mapping-time sustain strip. Sustain is sim-only state the real
        // payload does not carry; the roll-spec comparison below still pins dice and thresholds.
        assertFalse(
                groupByAsyncId(spec.attackerGroups()).get("mf").sustainDamage(),
                "the opposing mech's sustain is denied by Moll Terminus");
        assertTrue(
                groupByAsyncId(spec.defenderGroups()).get("mf").sustainDamage(),
                "Mentak's own Moll Terminus keeps its sustain");
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, sol, mentak, spec.attackerGroups());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, mentak, sol, spec.defenderGroups());
    }

    @Test
    void helTitanDefenderRollsAsARealGroundParticipant() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, sol, titans);

        SimUnitGroup helTitans = groupByAsyncId(spec.defenderGroups()).get("pd");
        assertTrue(helTitans != null, "Hel Titans are ground-force units and real participants");
        assertEquals(2, helTitans.quantity());
        assertTrue(helTitans.dicePerUnit() >= 1, "test premise: the Hel Titan rolls ground combat dice");
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, titans, sol, spec.defenderGroups());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, sol, titans, spec.attackerGroups());
    }

    @Test
    void naaluCommittedFightersFlowThroughTheGroundSelection() {
        CombatTestHarness harness = new CombatTestHarness();
        Player naalu = harness.player("naalu");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        // The Matriarch commits fighters to the invasion as real fighter units on the planet
        // holder — the live-board state this fixture reproduces directly.
        CombatTestHarness.add(tile, "wellon", naalu, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, "wellon", naalu, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, naalu, sol);

        SimUnitGroup fighters = groupByAsyncId(spec.attackerGroups()).get("ff");
        assertTrue(fighters != null, "committed fighters flow through the ship half of the ground filter");
        assertEquals(2, fighters.quantity());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, naalu, sol, spec.attackerGroups());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, sol, naalu, spec.defenderGroups());
    }

    @Test
    void declaredTekklarPnGroundModIsIncludedWithoutConsumingIt() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        // Mentak declares: their infantry keep the printed 8, so the +1 is assertable exactly
        // (Sol's fully-kitted Spec Ops II would obscure it).
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        // Tekklar Legion declared for this invasion combat: a _groundforce_-scoped ONE_COMBAT
        // temp mod, declared through the same machinery the real PN-play button uses.
        TemporaryCombatModifierModel tekklar = CombatTempModHelper.getPossibleTempModifier(
                Constants.PROMISSORY_NOTES, "tekklar", mentak.getNumberOfTurns());
        assertTrue(tekklar != null, "test premise: the Tekklar PN declares a combat modifier");
        mentak.addNewTempCombatMod(tekklar);

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, mentak, sol);

        // Mapping must see the declared +1 without consuming or re-binding the declaration —
        // and, because ONE_COMBAT persists for the whole combat, it lands on the steady
        // threshold, not just the first round.
        SimUnitGroup infantry = groupByAsyncId(spec.attackerGroups()).get("gf");
        assertEquals(7, infantry.hitsOn(), "printed 8 with the declared Tekklar +1");
        assertEquals(7, infantry.firstRoundHitsOn());
        assertEquals(1, mentak.getNewTempCombatModifiers().size());
        assertTrue(mentak.getTempCombatModifiers().isEmpty());

        // The real roll path (which is allowed to mutate) must agree with what was mapped.
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, mentak, sol, spec.attackerGroups());
        assertGroundSideMatchesRealRoll(harness.game, tile, wellon, sol, mentak, spec.defenderGroups());
    }

    @Test
    void solAgentBestScopeExtraDieMatchesTheRealGroundRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        // Evelyn Delouis: +1 die on the best ground force, a _best_-scoped CONDITIONAL modifier
        // keyed on the "solagent" stored value the real agent-exhaust flow writes.
        harness.game.setStoredValue("solagent", sol.getFaction());

        CombatSimStateMapper.SimBattleSpec spec = mapGroundCombat(harness.game, tile, wellon, sol, mentak);

        // WHICH group receives a _best_-scoped extra die is unspecified: the real roller
        // resolves "best" in map-iteration order, which varies with per-JVM identity hashes
        // (the divergence the mapper javadoc documents), so this case compares everything
        // placement-independently — per-group specs minus extraDice, plus the extra-dice TOTAL.
        int mappedExtraDice =
                spec.attackerGroups().stream().mapToInt(SimUnitGroup::extraDice).sum();
        assertEquals(1, mappedExtraDice, "the Sol agent grants exactly one extra ground die (_best_ scope)");
        assertEquals(
                1,
                spec.attackerGroups().stream()
                        .filter(group -> group.extraDice() > 0)
                        .count(),
                "the die lands whole on a single ground group of the agent's player");
        assertTrue(
                spec.attackerGroups().stream()
                        .filter(group -> group.extraDice() > 0)
                        .allMatch(group -> group.dicePerUnit() >= 1),
                "the carrier is a rollable ground-combat group");

        List<CombatRollPayload.UnitRoll> realPrimaries =
                SpoofedRealRollDriver.runRealRoll(harness.game, tile, wellon, sol, mentak, CombatRollType.combatround)
                        .stream()
                        .filter(roll -> roll.segmentType() == CombatRollPayload.RollSegmentType.PRIMARY)
                        .toList();
        Map<String, CombatRollPayload.UnitRoll> realByAsyncId = realPrimaries.stream()
                .collect(Collectors.toMap(CombatRollPayload.UnitRoll::asyncId, Function.identity()));
        Map<String, SimUnitGroup> mappedByAsyncId = groupByAsyncId(spec.attackerGroups());
        assertEquals(realByAsyncId.keySet(), mappedByAsyncId.keySet(), "both paths roll the same groups");
        for (CombatRollPayload.UnitRoll real : realByAsyncId.values()) {
            SimUnitGroup mapped = mappedByAsyncId.get(real.asyncId());
            assertEquals(real.quantity(), mapped.quantity(), "quantity for " + real.asyncId());
            assertEquals(real.dicePerUnit(), mapped.dicePerUnit(), "dice per unit for " + real.asyncId());
            assertEquals(
                    Math.clamp(real.effectiveThreshold(), 1, 11),
                    mapped.firstRoundHitsOn(),
                    "first-round effective hit threshold for " + real.asyncId());
        }
        int realExtraDice = realPrimaries.stream()
                .mapToInt(CombatRollPayload.UnitRoll::extraDice)
                .sum();
        assertEquals(
                mappedExtraDice,
                realExtraDice,
                "total _best_ extra dice must match the real roll, wherever each path placed the die");
    }

    private static CombatSimStateMapper.SimBattleSpec mapGroundCombat(
            Game game, Tile tile, Planet planet, Player attacker, Player defender) {
        return CombatSimStateMapper.mapGroundCombat(
                game,
                tile,
                planet,
                SimSideInput.fromPlanet(tile, planet, attacker),
                SimSideInput.fromPlanet(tile, planet, defender));
    }

    /**
     * Runs the production {@code combatround} roll on the planet holder for {@code player}
     * against {@code opponent} and asserts the mapped groups carry exactly the specs it rolled
     * with — the milestone-2 comparison, holder-parameterized.
     */
    private static void assertGroundSideMatchesRealRoll(
            Game game, Tile tile, Planet planet, Player player, Player opponent, List<SimUnitGroup> groups) {
        List<CombatRollPayload.UnitRoll> unitRolls =
                SpoofedRealRollDriver.runRealRoll(game, tile, planet, player, opponent, CombatRollType.combatround);
        Map<String, CombatRollPayload.UnitRoll> realByAsyncId = unitRolls.stream()
                .filter(roll -> roll.segmentType() == CombatRollPayload.RollSegmentType.PRIMARY)
                .collect(Collectors.toMap(CombatRollPayload.UnitRoll::asyncId, Function.identity()));
        Map<String, SimUnitGroup> mappedByAsyncId = groupByAsyncId(groups);

        for (CombatRollPayload.UnitRoll real : realByAsyncId.values()) {
            SimUnitGroup mapped = mappedByAsyncId.get(real.asyncId());
            assertTrue(mapped != null, "real ground roll had a group the mapper missed: " + real.asyncId());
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
