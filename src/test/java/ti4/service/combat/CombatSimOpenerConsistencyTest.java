package ti4.service.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import ti4.contest.replay.core.CombatRollPayload;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.CombatModifierModel;
import ti4.model.TemporaryCombatModifierModel;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimVolleyGroup;
import ti4.service.combat.sim.SimVolleySpec;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Milestone 3 consistency oracle for the opener phases (docs/combat-odds/DESIGN.md): for a corpus
 * of game states, the volley specs produced by
 * {@link CombatSimStateMapper#mapSpaceCombatWithOpeners} must match exactly the per-group roll
 * specs — quantity, dice per unit, extra dice, effective hit threshold — that the production roll
 * path rolls with for the same {@link CombatRollType} phase, as captured in the structured
 * {@link CombatRollPayload} by {@link SpoofedRealRollDriver}. The mapper always runs first, both
 * because a sim request precedes any real roll and to prove the mapping is read-only (the real
 * path mutates temp-mod state, stored values, and Planet stats).
 *
 * <p>The sibling collector-equality oracle ({@code SimOpenerSelectionCollectorEqualityTest} in
 * the sim package) pins the shooter <i>selection</i> mirror against the production collector
 * directly; this suite pins the composed roll specs end to end.
 */
class CombatSimOpenerConsistencyTest extends BaseTi4Test {

    @Test
    void afbDestroyerVolleysMatchRealRollBothDirections() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        // Upgrade Sol's destroyers: the fully-kitted harness only grants faction techs, and
        // Destroyer II is generic.
        sol.removeOwnedUnitByID("destroyer");
        sol.addOwnedUnitByID("destroyer2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 3);
        CombatTestHarness.add(tile, mentak, UnitType.Fighter, 1);

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, sol, mentak);

        SimVolleySpec solAfb = findVolley(spec, SimPhase.ANTI_FIGHTER_BARRAGE, sol);
        SimVolleyGroup dd2 = solAfb.groups().getFirst();
        assertEquals("destroyer2", dd2.unitId(), "test premise: Sol rolls upgraded destroyers");
        assertEquals(3, dd2.dicePerUnit());
        assertEquals(6, dd2.hitsOn());
        assertVolleyMatchesRealRoll(harness.game, tile, sol, mentak, CombatRollType.AFB, solAfb);

        SimVolleySpec mentakAfb = findVolley(spec, SimPhase.ANTI_FIGHTER_BARRAGE, mentak);
        SimVolleyGroup dd = mentakAfb.groups().getFirst();
        assertEquals("destroyer", dd.unitId(), "test premise: Mentak rolls base destroyers");
        assertEquals(2, dd.dicePerUnit());
        assertEquals(9, dd.hitsOn());
        assertVolleyMatchesRealRoll(harness.game, tile, mentak, sol, CombatRollType.AFB, mentakAfb);
    }

    @Test
    void inTileScoPdsMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 2);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);
        assertFalse(mentak.hasTech("amd"), "test premise: no Antimass Deflectors shift in this case");

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, mentak, xxcha);

        SimVolleySpec xxchaSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        SimVolleyGroup pds = xxchaSco.groups().getFirst();
        assertEquals("pds2", pds.unitId());
        assertEquals(2, pds.quantity());
        assertEquals(1, pds.dicePerUnit());
        assertEquals(5, pds.hitsOn(), "printed PDS II threshold, unshifted");
        assertFalse(pds.boundToCombatUnits(), "planet-based PDS are not combat participants");
        assertVolleyMatchesRealRoll(harness.game, tile, xxcha, mentak, CombatRollType.SpaceCannonOffence, xxchaSco);
    }

    @Test
    void deepSpaceCannonAdjacencyMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile pdsTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        CombatTestHarness.add(battleTile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(battleTile, xxcha, UnitType.Cruiser, 1);
        pdsTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);

        SimBattleSpec spec = mapWithOpeners(harness.game, battleTile, mentak, xxcha);

        SimVolleySpec xxchaSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        SimVolleyGroup pds = xxchaSco.groups().getFirst();
        assertEquals("pds2", pds.unitId());
        assertEquals(2, pds.quantity(), "DEEP SPACE CANNON fires cross-edge uncapped");
        assertVolleyMatchesRealRoll(
                harness.game, battleTile, xxcha, mentak, CombatRollType.SpaceCannonOffence, xxchaSco);
    }

    @Test
    void xxchaFlagshipBoundInTileScoMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, xxcha, mentak);

        SimVolleySpec xxchaSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        assertEquals(1, xxchaSco.groups().size());
        SimVolleyGroup flagship = xxchaSco.groups().getFirst();
        assertEquals("xxcha_flagship", flagship.unitId());
        assertEquals(3, flagship.dicePerUnit(), "the Loncara Ssodu rolls SPACE CANNON 5 (x3)");
        assertTrue(flagship.boundToCombatUnits(), "the flagship fights and shoots");
        assertVolleyMatchesRealRoll(harness.game, tile, xxcha, mentak, CombatRollType.SpaceCannonOffence, xxchaSco);
    }

    @Test
    void antimassDeflectorsShiftScoThresholdMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);
        assertTrue(sol.hasTech("amd"), "test premise: the target owns Antimass Deflectors");
        // The opponent_tech modifier block in CombatModHelper.getModifiers only applies when the
        // shooter or its opponent is the game's active player — as is always true when SPACE
        // CANNON OFFENSE really fires (it happens during the active player's tactical action).
        harness.game.setActivePlayerID(sol.getUserID());

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, sol, xxcha);

        SimVolleySpec xxchaSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        SimVolleyGroup pds = xxchaSco.groups().getFirst();
        assertEquals(6, pds.hitsOn(), "Antimass Deflectors: -1 to SPACE CANNON against its owner");
        assertVolleyMatchesRealRoll(harness.game, tile, xxcha, sol, CombatRollType.SpaceCannonOffence, xxchaSco);
    }

    @Test
    void plasmaScoringBestExtraScoDieMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player mentak = harness.player("mentak");
        mentak.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, mentak.getColorID()), 1);
        assertTrue(mentak.hasTech("ps"), "test premise: the shooter owns Plasma Scoring");
        assertFalse(xxcha.hasTech("amd"), "test premise: no threshold shift mixed into this case");

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, xxcha, mentak);

        SimVolleySpec mentakSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, mentak);
        SimVolleyGroup pds = mentakSco.groups().getFirst();
        assertEquals(1, pds.quantity());
        assertEquals(1, pds.extraDice(), "Plasma Scoring grants one extra SPACE CANNON die (_best_ scope)");
        assertEquals(5, pds.hitsOn());
        assertVolleyMatchesRealRoll(harness.game, tile, mentak, xxcha, CombatRollType.SpaceCannonOffence, mentakSco);
    }

    @Test
    void metaliVoidArmamentsAfbSyntheticMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        sol.addRelic("metalivoidarmaments");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Fighter, 3);

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, sol, mentak);

        SimVolleySpec solAfb = findVolley(spec, SimPhase.ANTI_FIGHTER_BARRAGE, sol);
        Map<String, SimVolleyGroup> byId =
                solAfb.groups().stream().collect(Collectors.toMap(SimVolleyGroup::unitId, Function.identity()));
        SimVolleyGroup metali = byId.get("MetaliAFB");
        assertTrue(metali != null, "the Metali Void Armaments synthetic must join the AFB volley");
        assertEquals(1, metali.quantity());
        assertEquals(3, metali.dicePerUnit());
        assertEquals(6, metali.hitsOn());
        assertFalse(metali.boundToCombatUnits(), "the relic battery is not a combat participant");
        assertVolleyMatchesRealRoll(harness.game, tile, sol, mentak, CombatRollType.AFB, solAfb);
    }

    @Test
    void thirdPartyScoMatchesRealRollForThatParty() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 2);

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, sol, mentak);

        SimVolleySpec thirdParty = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        assertTrue(thirdParty.targetsAttacker(), "a non-allied third party fires at the attacker");
        SimVolleyGroup pds = thirdParty.groups().getFirst();
        assertEquals("pds2", pds.unitId());
        assertEquals(2, pds.quantity());
        // The real roll for the third party targets the attacker, as the mapper decided.
        assertVolleyMatchesRealRoll(harness.game, tile, xxcha, sol, CombatRollType.SpaceCannonOffence, thirdParty);
    }

    @Test
    void starfallGunneryAsActivePlayerMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player kolume = harness.player("kolume");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, kolume, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, kolume, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        // The real Starfall branch requires the shooter to be the game's active player (and NPEs
        // on the spoofed null event otherwise); the mapper's attacker side is always mapped as
        // active, so setting the attacker active keeps both paths on the same branch.
        harness.game.setActivePlayerID(kolume.getUserID());
        assertTrue(kolume.hasAbility("starfall_gunnery"), "test premise");

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, kolume, mentak);

        SimVolleySpec kolumeSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, kolume);
        assertEquals(1, kolumeSco.groups().size());
        SimVolleyGroup starfall = kolumeSco.groups().getFirst();
        assertEquals("starfallpds", starfall.unitId());
        assertEquals(3, starfall.quantity(), "4 non-fighter ships without SPACE CANNON, capped at 3");
        assertEquals(1, starfall.dicePerUnit());
        assertEquals(7, starfall.hitsOn(), "printed 8, improved by the unlocked Kolume commander's +1");
        assertFalse(starfall.boundToCombatUnits());
        assertVolleyMatchesRealRoll(harness.game, tile, kolume, mentak, CombatRollType.SpaceCannonOffence, kolumeSco);
    }

    @Test
    void declaredScoTempModIsIncludedWithoutConsumingIt() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        xxcha.addOwnedUnitByID("pds2");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, xxcha.getColorID()), 1);
        // No data-driven temporary modifier is scoped to an opener phase today, so declare a
        // synthetic one-round +1 SPACE CANNON OFFENSE modifier through the same temp-mod
        // machinery the real buttons use.
        CombatModifierModel plusOneSco = new CombatModifierModel();
        plusOneSco.setAlias("test_declared_sco_plus1");
        plusOneSco.setType(Constants.COMBAT_MODIFIERS);
        plusOneSco.setValue(1);
        plusOneSco.setPersistenceType((String) Constants.MOD_TEMP_ONE_ROUND);
        plusOneSco.setForCombatAbility(CombatRollType.SpaceCannonOffence);
        plusOneSco.setScope("");
        plusOneSco.setApplyToOpponent(false);
        plusOneSco.setRelated(List.of());
        xxcha.addNewTempCombatMod(
                new TemporaryCombatModifierModel(Constants.AC, "mb1", plusOneSco, xxcha.getNumberOfTurns()));

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, mentak, xxcha);

        // Mapping must see the declared +1 on the SPACE CANNON volley without consuming or
        // re-binding the declaration...
        SimVolleySpec xxchaSco = findVolley(spec, SimPhase.SPACE_CANNON_OFFENSE, xxcha);
        assertEquals(4, xxchaSco.groups().getFirst().hitsOn(), "PDS II 5 with the declared +1");
        assertEquals(1, xxcha.getNewTempCombatModifiers().size());
        assertTrue(xxcha.getTempCombatModifiers().isEmpty());
        // ...and must not leak it into the combat-round groups (it is scoped to the opener).
        assertEquals(
                7,
                spec.defenderGroups().getFirst().hitsOn(),
                "the cruiser's combat threshold must not see the SPACE CANNON mod");

        // The real roll path (which is allowed to consume) must agree with what was mapped.
        assertVolleyMatchesRealRoll(harness.game, tile, xxcha, mentak, CombatRollType.SpaceCannonOffence, xxchaSco);
    }

    /**
     * The Jol-Nar commander's opener miss-reroll (milestone 7): the mapper's per-volley
     * {@code rerollMisses} gate must match the real roll path's gate
     * ({@code CombatRollService.java:1555-1557}) — pinned in both directions, with the real
     * spoofed-dice payload (all-miss dice, so every primary die rerolls) proving the real path
     * actually took the reroll branch for the gated shooter and skipped it for the ungated one.
     */
    @Test
    void jolnarCommanderAfbMissRerollGateMatchesRealRoll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player jolnar = harness.player("jolnar");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, jolnar, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, jolnar, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 1);

        SimBattleSpec spec = mapWithOpeners(harness.game, tile, jolnar, sol);
        SimVolleySpec jolnarAfb = findVolley(spec, SimPhase.ANTI_FIGHTER_BARRAGE, jolnar);
        SimVolleySpec solAfb = findVolley(spec, SimPhase.ANTI_FIGHTER_BARRAGE, sol);
        assertTrue(jolnarAfb.rerollMisses(), "the harness unlocks Ta Zern: the mapped volley must reroll misses");
        assertFalse(solAfb.rerollMisses(), "sol has no reroll gate");
        assertVolleyMatchesRealRoll(harness.game, tile, jolnar, sol, CombatRollType.AFB, jolnarAfb);

        List<CombatRollPayload.UnitRoll> jolnarRolls =
                SpoofedRealRollDriver.runRealRoll(harness.game, tile, jolnar, sol, CombatRollType.AFB);
        assertTrue(
                jolnarRolls.stream()
                        .anyMatch(roll -> roll.segmentType()
                                == CombatRollPayload.RollSegmentType.JOL_NAR_COMMANDER_REROLL_MISSES),
                "the real path must have taken the Jol-Nar miss-reroll branch: " + jolnarRolls);
        List<CombatRollPayload.UnitRoll> solRolls =
                SpoofedRealRollDriver.runRealRoll(harness.game, tile, sol, jolnar, CombatRollType.AFB);
        assertTrue(
                solRolls.stream()
                        .noneMatch(roll -> roll.segmentType()
                                == CombatRollPayload.RollSegmentType.JOL_NAR_COMMANDER_REROLL_MISSES),
                "the ungated shooter must not reroll: " + solRolls);
    }

    private static SimBattleSpec mapWithOpeners(Game game, Tile tile, Player attacker, Player defender) {
        return CombatSimStateMapper.mapSpaceCombatWithOpeners(
                game, tile, SimSideInput.fromTile(tile, attacker), SimSideInput.fromTile(tile, defender));
    }

    /** The single volley spec of {@code phase} whose groups belong to {@code owner}. */
    private static SimVolleySpec findVolley(SimBattleSpec spec, SimPhase phase, Player owner) {
        List<SimVolleySpec> matches = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == phase)
                .filter(volley -> volley.groups().stream()
                        .allMatch(group -> owner.getFaction().equals(group.ownerName())))
                .toList();
        assertEquals(
                1,
                matches.size(),
                () -> "expected exactly one " + phase + " volley owned by " + owner.getFaction() + ", got "
                        + spec.volleySpecs());
        return matches.getFirst();
    }

    /**
     * Runs the production roll path for {@code shooter}'s {@code rollType} phase against
     * {@code target} and asserts the mapped volley groups carry exactly the specs it rolled with.
     */
    private static void assertVolleyMatchesRealRoll(
            Game game, Tile tile, Player shooter, Player target, CombatRollType rollType, SimVolleySpec volley) {
        List<CombatRollPayload.UnitRoll> unitRolls =
                SpoofedRealRollDriver.runRealRoll(game, tile, shooter, target, rollType);
        Map<String, CombatRollPayload.UnitRoll> realById = unitRolls.stream()
                .filter(roll -> roll.segmentType() == CombatRollPayload.RollSegmentType.PRIMARY)
                .collect(Collectors.toMap(CombatRollPayload.UnitRoll::unitId, Function.identity()));
        Map<String, SimVolleyGroup> mappedById =
                volley.groups().stream().collect(Collectors.toMap(SimVolleyGroup::unitId, Function.identity()));

        for (CombatRollPayload.UnitRoll real : realById.values()) {
            SimVolleyGroup mapped = mappedById.get(real.unitId());
            assertTrue(mapped != null, "real " + rollType + " roll had a group the mapper missed: " + real.unitId());
            assertEquals(real.quantity(), mapped.quantity(), "quantity for " + real.unitId());
            assertEquals(real.dicePerUnit(), mapped.dicePerUnit(), "dice per unit for " + real.unitId());
            assertEquals(real.extraDice(), mapped.extraDice(), "extra dice for " + real.unitId());
            assertEquals(
                    Math.clamp(real.effectiveThreshold(), 1, 11),
                    mapped.hitsOn(),
                    "effective hit threshold for " + real.unitId());
        }
        // Volley groups are pre-filtered to rollable dice, so every mapped group must have rolled.
        for (SimVolleyGroup mapped : mappedById.values()) {
            assertTrue(
                    realById.containsKey(mapped.unitId()),
                    "mapper volley group " + mapped.unitId() + " rolls dice but the real path skipped it");
        }
    }
}
