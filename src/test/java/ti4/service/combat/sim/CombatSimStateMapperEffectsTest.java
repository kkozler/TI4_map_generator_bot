package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Milestone-7 threading tests for the state mapper: auto-detected effects and hypothetical
 * effects merge into the battle spec's per-side {@link SimSideEffects}, the combat-start surface
 * excludes the start-of-combat family (the double-count trap, pinned), Ambush and Jol-Nar volley
 * content threads through the volley-spec machinery, per-unit {@link SimUnitTags} are wired from
 * unit data, and a mapped spec never depends on any player's hand. Detector gate membership is
 * covered by {@link SimEffectDetectorTest}.
 */
class CombatSimStateMapperEffectsTest extends BaseTi4Test {

    @Test
    void combatStartSurfaceMapsNothingFromTheStartOfCombatFamily() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile wormholeTile = harness.tile("26"); // Lodor: printed alpha wormhole, the Splicer gate
        CombatTestHarness.add(wormholeTile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(wormholeTile, mentak, UnitType.Cruiser, 3);
        mentak.addTech("asc");
        mentak.addTech("ds");
        mentak.addTech("da");

        SimBattleSpec combatStart = CombatSimStateMapper.mapSpaceCombat(
                harness.game,
                wormholeTile,
                SimSideInput.fromTile(wormholeTile, sol),
                SimSideInput.fromTile(wormholeTile, mentak));

        // The trap this test pins: mentak holds asc + ds + ambush with everything gated open,
        // and the combat-start surface must map NONE of it — those abilities have already fired
        // on the board this surface reads. Duration effects still map.
        List<SimEffect> defenderEffects = combatStart.defenderEffects().effects();
        assertFalse(defenderEffects.contains(new SimEffect.AssaultCannon()));
        assertFalse(defenderEffects.contains(new SimEffect.StartOfCombatHits(1, false)));
        assertTrue(combatStart.volleySpecs().isEmpty(), "no Ambush volley on the combat-start surface");
        assertTrue(
                defenderEffects.contains(new SimEffect.DuraniumArmor()),
                "duration effects still map on the combat-start surface");

        // Control: the openered mapping of the same battle carries the whole family.
        SimBattleSpec openered = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game,
                wormholeTile,
                SimSideInput.fromTile(wormholeTile, sol),
                SimSideInput.fromTile(wormholeTile, mentak));
        assertTrue(openered.defenderEffects().effects().contains(new SimEffect.AssaultCannon()));
        assertTrue(openered.defenderEffects().effects().contains(new SimEffect.StartOfCombatHits(1, false)));
        assertTrue(
                openered.volleySpecs().stream().anyMatch(spec -> spec.phase() == SimPhase.START_OF_COMBAT),
                "the openered mapping carries the Ambush volley");
    }

    @Test
    void ambushVolleyThreadsThroughTheSpecWithBoundShootersAndUnmodifiedThresholds() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        // A declared Morale Boost boosts mentak's combat rounds but must never shift Ambush.
        mentak.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", mentak.getNumberOfTurns()));

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        SimVolleySpec ambush = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.START_OF_COMBAT)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no Ambush volley in " + spec.volleySpecs()));
        assertTrue(ambush.targetsAttacker(), "the defending ambusher fires at the attacker");
        assertEquals(SimAssignmentPolicy.COMBAT_ALL, ambush.policy());
        assertEquals(
                List.of("cruiser", "destroyer"),
                ambush.groups().stream().map(SimVolleyGroup::unitId).toList(),
                "cruisers before destroyers");
        assertEquals(7, ambush.groups().get(0).hitsOn(), "printed cruiser 7 — the Morale Boost must not shift it");
        assertEquals(9, ambush.groups().get(1).hitsOn(), "printed destroyer 9");
        assertEquals(
                6,
                spec.defenderGroups().stream()
                        .filter(group -> "ca".equals(group.asyncId()))
                        .findFirst()
                        .orElseThrow()
                        .firstRoundHitsOn(),
                "control: the same Morale Boost does boost mentak's combat round");

        // Expansion binds the shooters to mentak's combat units: cost order is fighter (index
        // 0), destroyer (index 1), cruiser (index 2) — an Ambush cruiser killed by an opener
        // must roll nothing.
        SimVolley expanded = spec.volleys().stream()
                .filter(volley -> volley.phase() == SimPhase.START_OF_COMBAT)
                .findFirst()
                .orElseThrow();
        assertEquals(2, expanded.shooters().size());
        assertEquals(2, expanded.shooters().get(0).boundUnitIndex(), "the cruiser shooter binds to its combat unit");
        assertEquals(1, expanded.shooters().get(1).boundUnitIndex(), "the destroyer shooter binds to its combat unit");
        assertEquals("ff", spec.defenderGroups().getFirst().asyncId(), "test premise: fighters expand first");
    }

    @Test
    void ambushingAttackerFiresAtTheDefender() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, mentak), SimSideInput.fromTile(tile, sol));

        SimVolleySpec ambush = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.START_OF_COMBAT)
                .findFirst()
                .orElseThrow();
        assertFalse(ambush.targetsAttacker(), "the attacking ambusher fires at the defender");
    }

    @Test
    void jolnarVolleysCarryRerollMissesThroughTheSpecAndExpansion() {
        CombatTestHarness harness = new CombatTestHarness();
        Player jolnar = harness.player("jolnar");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, jolnar, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, jolnar, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 1);

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, jolnar), SimSideInput.fromTile(tile, sol));

        List<SimVolleySpec> afb = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.ANTI_FIGHTER_BARRAGE)
                .toList();
        assertEquals(2, afb.size(), "both sides' destroyers barrage");
        SimVolleySpec jolnarAfb = afb.stream()
                .filter(volley -> !volley.targetsAttacker())
                .findFirst()
                .orElseThrow();
        SimVolleySpec solAfb =
                afb.stream().filter(SimVolleySpec::targetsAttacker).findFirst().orElseThrow();
        assertTrue(jolnarAfb.rerollMisses(), "the unlocked Jol-Nar commander rerolls the volley's misses");
        assertFalse(solAfb.rerollMisses(), "sol has no reroll gate");

        List<SimVolley> volleys = spec.volleys();
        assertTrue(
                volleys.stream().anyMatch(volley -> !volley.targetsAttacker() && volley.rerollMisses()),
                "the flag survives expansion into the engine volley");
        assertTrue(
                volleys.stream().noneMatch(volley -> volley.targetsAttacker() && volley.rerollMisses()),
                "sol's volley expands without the flag");
    }

    @Test
    void hypotheticalEffectsMergeAfterAutoEffectsWithExactDuplicatesCollapsed() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);
        sol.addTech("da");
        SimHypotheticals whatIfs = new SimHypotheticals(
                List.of(),
                List.of(new SimEffect.DuraniumArmor(), new SimEffect.HitCancel(1)),
                SustainPolicy.AVOID_DIRECT_HIT,
                false);

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombat(
                harness.game,
                tile,
                SimSideInput.fromTile(tile, sol).withHypotheticals(whatIfs),
                SimSideInput.fromTile(tile, xxcha));

        assertEquals(
                List.of(new SimEffect.DuraniumArmor(), new SimEffect.HitCancel(1)),
                spec.attackerEffects().effects(),
                "auto-detected first, hypotheticals appended, the duplicate Duranium collapsed");
        assertEquals(
                SustainPolicy.AVOID_DIRECT_HIT,
                spec.attackerEffects().sustainPolicy(),
                "the hypothetical sustain policy threads through");
        assertEquals(SimSideEffects.NONE, spec.defenderEffects(), "the other side is untouched");
    }

    @Test
    void mappedSpecIsIdenticalWhetherTheOpponentsHandIsEmptyOrFull() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Destroyer, 1);

        SimBattleSpec emptyHand = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        mentak.setActionCard("mb1");
        mentak.setActionCard("sh1"); // Shields Holding
        mentak.setActionCard("dh1"); // Direct Hit
        mentak.setActionCard("emergency"); // Emergency Repairs

        SimBattleSpec fullHand = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        assertEquals(
                emptyHand,
                fullHand,
                "the mapping must never read a player's hand or hand size — undeclared cards are invisible");
    }

    @Test
    void hypotheticalsCompatConstructorKeepsTheMilestone6Shape() {
        assertEquals(
                new SimHypotheticals(List.of(), List.of(), SustainPolicy.RISK_DIRECT_HIT, false),
                SimHypotheticals.NONE,
                "NONE keeps its milestone-6 meaning: no mods, no effects, default policy, no graviton");
        assertEquals(
                new SimHypotheticals(List.of(), List.of(), SustainPolicy.RISK_DIRECT_HIT, true),
                new SimHypotheticals(List.of(), true),
                "the 2-argument shape delegates with no effects and the default policy");
    }

    @Test
    void directHitImmunityTagFollowsUnitData() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);

        // The base dreadnought's data says canBeDirectHit: no immunity tag.
        assertEquals(0, mapSolGroup(harness, tile, sol, xxcha, "dn").tags() & SimUnitTags.DIRECT_HIT_IMMUNE);

        // Dreadnought II's data says it cannot: the tag appears, and expansion threads it.
        sol.removeOwnedUnitByID("dreadnought");
        sol.addOwnedUnitByID("dreadnought2");
        SimUnitGroup upgraded = mapSolGroup(harness, tile, sol, xxcha, "dn");
        assertEquals("dreadnought2", upgraded.unitId(), "test premise");
        assertTrue((upgraded.tags() & SimUnitTags.DIRECT_HIT_IMMUNE) != 0);
        assertTrue((upgraded.expand().getFirst().tags() & SimUnitTags.DIRECT_HIT_IMMUNE) != 0);
    }

    @Test
    void devotionFodderTagMarksCruisersAndDestroyersOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);

        assertTrue((mapSolGroup(harness, tile, sol, xxcha, "ca").tags() & SimUnitTags.DEVOTION_FODDER) != 0);
        assertTrue((mapSolGroup(harness, tile, sol, xxcha, "dd").tags() & SimUnitTags.DEVOTION_FODDER) != 0);
        assertEquals(0, mapSolGroup(harness, tile, sol, xxcha, "dn").tags() & SimUnitTags.DEVOTION_FODDER);
        assertEquals(0, mapSolGroup(harness, tile, sol, xxcha, "ff").tags() & SimUnitTags.DEVOTION_FODDER);
    }

    @Test
    void wipeTagMarksTheYinFlagshipAndItsSigmaVariant() {
        CombatTestHarness harness = new CombatTestHarness();
        Player yin = harness.player("yin");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, yin, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);

        SimUnitGroup vanHauge = mapSolGroup(harness, tile, yin, xxcha, "fs");
        assertEquals("yin_flagship", vanHauge.unitId(), "test premise");
        assertTrue((vanHauge.tags() & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0);

        yin.removeOwnedUnitByID("yin_flagship");
        yin.addOwnedUnitByID("sigma_yin_flagship_2");
        SimUnitGroup sigma = mapSolGroup(harness, tile, yin, xxcha, "fs");
        assertEquals("sigma_yin_flagship_2", sigma.unitId(), "test premise");
        assertTrue((sigma.tags() & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0);

        SimUnitGroup cruiser = mapSolGroup(harness, tile, xxcha, yin, "ca");
        assertEquals(0, cruiser.tags() & SimUnitTags.WIPES_SIDES_ON_DEATH);
    }

    @Test
    void mechTagMarksMechCompositionMembers() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);
        UnitModel mech = sol.getPriorityUnitByAsyncID("mf", null);
        assertEquals("mech", mech.getBaseType(), "test premise");

        // A mech can enter a space-combat composition (Nekro-flagship pulls, Naaz space mechs);
        // the tag wiring is unconditional, so a directly composed side pins it.
        List<SimUnitGroup> groups = CombatSimStateMapper.mapSide(
                harness.game,
                tile,
                new SimSideInput(sol, Map.of(mech, 1), Map.of()),
                SimSideInput.fromTile(tile, xxcha));

        assertEquals(1, groups.size());
        assertTrue((groups.getFirst().tags() & SimUnitTags.MECH) != 0);
    }

    private static SimUnitGroup mapSolGroup(
            CombatTestHarness harness, Tile tile, Player player, Player opponent, String asyncId) {
        return CombatSimStateMapper.mapSide(
                        harness.game, tile, SimSideInput.fromTile(tile, player), SimSideInput.fromTile(tile, opponent))
                .stream()
                .filter(group -> group.asyncId().equals(asyncId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no group with asyncId " + asyncId));
    }
}
