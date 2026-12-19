package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.model.UnitModel;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Membership-relative tests for {@link SimEffectDetector}: every auto-detected effect must appear
 * and disappear with the public state that gates it (tech grant/removal, leader lock,
 * composition), on the right surfaces (duration effects everywhere, the start-of-combat family
 * only when openers are included). The mapper-level threading of the detector output is covered
 * by {@code CombatSimStateMapperEffectsTest}.
 */
class SimEffectDetectorTest extends BaseTi4Test {

    @Test
    void duraniumArmorFollowsTechMembershipOnBothSurfaces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Map<UnitModel, Integer> fleet =
                SimSideInput.hypothetical(sol, Map.of("dn", 2)).unitCounts();

        assertFalse(detect(harness, tile, sol, fleet, true).contains(new SimEffect.DuraniumArmor()));
        sol.addTech("da");
        assertTrue(detect(harness, tile, sol, fleet, true).contains(new SimEffect.DuraniumArmor()));
        assertTrue(
                detect(harness, tile, sol, fleet, false).contains(new SimEffect.DuraniumArmor()),
                "duration effects are detected on the combat-start surface too");
        sol.removeTech("da");
        assertFalse(detect(harness, tile, sol, fleet, true).contains(new SimEffect.DuraniumArmor()));
    }

    @Test
    void nonEuclideanFollowsTechMembershipOnBothSurfaces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Map<UnitModel, Integer> fleet =
                SimSideInput.hypothetical(sol, Map.of("dn", 2)).unitCounts();

        assertFalse(detect(harness, tile, sol, fleet, false).contains(new SimEffect.NonEuclidean()));
        sol.addTech("nes");
        assertTrue(detect(harness, tile, sol, fleet, true).contains(new SimEffect.NonEuclidean()));
        assertTrue(detect(harness, tile, sol, fleet, false).contains(new SimEffect.NonEuclidean()));
        sol.removeTech("nes");
        assertFalse(detect(harness, tile, sol, fleet, true).contains(new SimEffect.NonEuclidean()));
    }

    @Test
    void assaultCannonGatesOnThreeNonFighterShipsInTheComposition() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        sol.addTech("asc");

        // The tile is empty — the gate must count the hypothetical composition, so planner
        // fleets that would satisfy Assault Cannon detect it even before any ship moves.
        Map<UnitModel, Integer> twoShips =
                SimSideInput.hypothetical(sol, Map.of("dn", 2, "ff", 5)).unitCounts();
        Map<UnitModel, Integer> threeShips = SimSideInput.hypothetical(sol, Map.of("dn", 2, "ca", 1, "ff", 5))
                .unitCounts();

        assertFalse(
                detect(harness, tile, sol, twoShips, true).contains(new SimEffect.AssaultCannon()),
                "two non-fighter ships (fighters never count) must not gate Assault Cannon");
        assertTrue(detect(harness, tile, sol, threeShips, true).contains(new SimEffect.AssaultCannon()));
    }

    @Test
    void assaultCannonNekroFlagshipCountsRegardlessOfShipCount() {
        CombatTestHarness harness = new CombatTestHarness();
        Player nekro = harness.player("nekro");
        Tile tile = harness.tile("19");
        nekro.addTech("asc");

        Map<UnitModel, Integer> flagshipOnly =
                SimSideInput.hypothetical(nekro, Map.of("fs", 1)).unitCounts();
        assertEquals("nekro_flagship", flagshipOnly.keySet().iterator().next().getId(), "test premise: the Alastor");

        assertTrue(
                detect(harness, tile, nekro, flagshipOnly, true).contains(new SimEffect.AssaultCannon()),
                "the Nekro flagship branch gates Assault Cannon below three ships");
    }

    @Test
    void assaultCannonRequiresTheTech() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Map<UnitModel, Integer> threeShips =
                SimSideInput.hypothetical(sol, Map.of("dn", 3)).unitCounts();

        assertFalse(detect(harness, tile, sol, threeShips, true).contains(new SimEffect.AssaultCannon()));
    }

    @Test
    void dimensionalSplicerRequiresTheTechAndAWormholeTile() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile plainTile = harness.tile("19");
        Tile wormholeTile = harness.tile("26"); // Lodor: printed alpha wormhole
        Map<UnitModel, Integer> fleet =
                SimSideInput.hypothetical(sol, Map.of("dn", 2)).unitCounts();
        SimEffect splicer = new SimEffect.StartOfCombatHits(1, false);

        assertFalse(detect(harness, wormholeTile, sol, fleet, true).contains(splicer), "no tech, no Splicer");
        sol.addTech("ds");
        assertTrue(detect(harness, wormholeTile, sol, fleet, true).contains(splicer));
        assertFalse(detect(harness, plainTile, sol, fleet, true).contains(splicer), "no wormhole, no Splicer");
    }

    @Test
    void startOfCombatFamilyIsNeverDetectedOnTheCombatStartSurface() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile wormholeTile = harness.tile("26");
        sol.addTech("asc");
        sol.addTech("ds");
        Map<UnitModel, Integer> threeShips =
                SimSideInput.hypothetical(sol, Map.of("dn", 3)).unitCounts();

        List<SimEffect> combatStart = detect(harness, wormholeTile, sol, threeShips, false);

        assertFalse(combatStart.contains(new SimEffect.AssaultCannon()));
        assertFalse(combatStart.contains(new SimEffect.StartOfCombatHits(1, false)));
        List<SimEffect> openered = detect(harness, wormholeTile, sol, threeShips, true);
        assertTrue(openered.contains(new SimEffect.AssaultCannon()), "control: the openered surface detects both");
        assertTrue(openered.contains(new SimEffect.StartOfCombatHits(1, false)));
    }

    @Test
    void ambushPicksCruisersBeforeDestroyersCappedAtTwo() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");

        SimVolleySpec cruisersFill = SimEffectDetector.ambushVolleySpec(
                mentak,
                SimSideInput.hypothetical(mentak, Map.of("ca", 3, "dd", 2)).unitCounts(),
                true);
        assertEquals(SimPhase.START_OF_COMBAT, cruisersFill.phase());
        assertEquals(SimAssignmentPolicy.COMBAT_ALL, cruisersFill.policy());
        assertTrue(cruisersFill.targetsAttacker());
        assertFalse(cruisersFill.rerollMisses(), "the real Ambush roller has no Jol-Nar reroll branch");
        assertEquals(1, cruisersFill.groups().size(), "three cruisers fill both slots — no destroyer rolls");
        SimVolleyGroup cruisers = cruisersFill.groups().getFirst();
        assertEquals("cruiser", cruisers.unitId());
        assertEquals(2, cruisers.quantity());
        assertEquals(1, cruisers.dicePerUnit());
        assertTrue(cruisers.boundToCombatUnits(), "SCO/AFB casualties must silence Ambush shooters");

        SimVolleySpec mixed = SimEffectDetector.ambushVolleySpec(
                mentak,
                SimSideInput.hypothetical(mentak, Map.of("ca", 1, "dd", 2)).unitCounts(),
                false);
        assertEquals(2, mixed.groups().size(), "one cruiser, then one destroyer fills the second slot");
        assertEquals("cruiser", mixed.groups().get(0).unitId());
        assertEquals(1, mixed.groups().get(0).quantity());
        assertEquals("destroyer", mixed.groups().get(1).unitId());
        assertEquals(1, mixed.groups().get(1).quantity());
    }

    @Test
    void ambushRollsUnmodifiedPrintedCombatValuesEvenWithADeclaredMoraleBoost() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        mentak.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", mentak.getNumberOfTurns()));

        SimVolleySpec ambush = SimEffectDetector.ambushVolleySpec(
                mentak,
                SimSideInput.hypothetical(mentak, Map.of("ca", 1, "dd", 1)).unitCounts(),
                true);

        assertEquals(7, ambush.groups().get(0).hitsOn(), "printed cruiser 7, unshifted by the declared Morale Boost");
        assertEquals(9, ambush.groups().get(1).hitsOn(), "printed destroyer 9, unshifted");
    }

    @Test
    void ambushRequiresTheAbilityAndAmbushableUnits() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");

        assertNull(
                SimEffectDetector.ambushVolleySpec(
                        sol, SimSideInput.hypothetical(sol, Map.of("ca", 2)).unitCounts(), true),
                "no ambush ability, no volley");
        assertNull(
                SimEffectDetector.ambushVolleySpec(
                        mentak,
                        SimSideInput.hypothetical(mentak, Map.of("dn", 2, "ff", 3))
                                .unitCounts(),
                        true),
                "no cruisers or destroyers in the composition, no volley");
    }

    @Test
    void jolnarRerollGateFollowsTheCommanderAndTheTacticalBrillianceTech() {
        CombatTestHarness harness = new CombatTestHarness();
        Player jolnar = harness.player("jolnar");
        Player sol = harness.player("sol");

        assertTrue(
                SimEffectDetector.rerollsVolleyMisses(harness.game, jolnar),
                "the harness unlocks Ta Zern, the Jol-Nar commander");
        jolnar.getLeaderByID("jolnarcommander").orElseThrow().setLocked(true);
        assertFalse(SimEffectDetector.rerollsVolleyMisses(harness.game, jolnar), "locking the commander closes it");
        jolnar.addTech("tf-tacticalbrilliance");
        assertTrue(
                SimEffectDetector.rerollsVolleyMisses(harness.game, jolnar),
                "tf-tacticalbrilliance reopens the gate without the commander");

        assertFalse(SimEffectDetector.rerollsVolleyMisses(harness.game, sol));
    }

    private static List<SimEffect> detect(
            CombatTestHarness harness,
            Tile tile,
            Player player,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        return SimEffectDetector.detectAutoEffects(harness.game, tile, player, composition, openersIncluded);
    }
}
