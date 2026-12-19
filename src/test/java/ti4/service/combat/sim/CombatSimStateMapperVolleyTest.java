package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-3 volley builders
 * ({@link CombatSimStateMapper#mapSpaceCombatWithOpeners}) and the spec-to-engine expansion
 * ({@code SimBattleSpec#volleys()}): volley ordering, shooter binding against the expanded combat
 * unit indices, the merged-per-target Graviton policy, the EBS cap, zero-dice filtering with
 * empty-volley omission, and hypothetical-vs-real equivalence including volleys. Statistical
 * behavior is covered by the engine suites; consistency with the production roll path by the
 * milestone's consistency suite.
 */
class CombatSimStateMapperVolleyTest extends BaseTi4Test {

    @Test
    void afbShootersBindToTheirExpandedCombatUnitIndices() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        // The defender is xxcha, not mentak: since the milestone-7 auto-detection a mentak
        // cruiser would add an Ambush START_OF_COMBAT volley, and this test pins the
        // single-AFB-volley shape.
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, xxcha, UnitType.Fighter, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Cruiser, 1);

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, xxcha));

        // Nobody has SPACE CANNON, and only the attacker's destroyers have AFB: a single volley,
        // with the fighter and cruiser groups filtered out at collection time.
        assertEquals(1, spec.volleySpecs().size());
        SimVolleySpec afbSpec = spec.volleySpecs().getFirst();
        assertEquals(SimPhase.ANTI_FIGHTER_BARRAGE, afbSpec.phase());
        assertFalse(afbSpec.targetsAttacker());
        assertEquals(SimAssignmentPolicy.AFB_FIGHTERS_ONLY, afbSpec.policy());
        assertEquals(1, afbSpec.groups().size());
        SimVolleyGroup destroyers = afbSpec.groups().getFirst();
        assertEquals("destroyer", destroyers.unitId());
        assertTrue(destroyers.boundToCombatUnits());
        assertEquals(2, destroyers.quantity());
        assertEquals(2, destroyers.dicePerUnit());
        assertEquals(9, destroyers.hitsOn());

        // Attacker combat groups are cost-ascending: fighters (0.5) expand to indices 0-1,
        // destroyers (1) to indices 2-3 — the bound AFB shooters must point at the destroyers.
        List<SimVolley> volleys = spec.volleys();
        assertEquals(1, volleys.size());
        SimVolley afb = volleys.getFirst();
        assertEquals(2, afb.shooters().size());
        assertEquals(2, afb.shooters().get(0).boundUnitIndex());
        assertEquals(3, afb.shooters().get(1).boundUnitIndex());
        assertEquals("ff", spec.attackerGroups().getFirst().asyncId(), "test premise: fighters expand first");
    }

    @Test
    void volleysAreOrderedAttackerScoDefenderScoThirdPartyThenAfb() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player sol = harness.player("sol");
        Player mirveda = harness.player("mirveda");
        Tile thirdPartyTile = harness.tile("20", "101");
        Tile battleTile = harness.tile("19", "000");
        CombatTestHarness.add(battleTile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(battleTile, xxcha, UnitType.Destroyer, 1);
        CombatTestHarness.add(battleTile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(battleTile, sol, UnitType.Cruiser, 1);
        battleTile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, sol.getColorID()), 1);
        thirdPartyTile.addUnit("vefutii", Units.getUnitKey(UnitType.Pds, mirveda.getColorID()), 1);

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game,
                battleTile,
                SimSideInput.fromTile(battleTile, xxcha),
                SimSideInput.fromTile(battleTile, sol));

        assertEquals(5, spec.volleySpecs().size());
        SimVolleySpec attackerSco = spec.volleySpecs().get(0);
        assertEquals(SimPhase.SPACE_CANNON_OFFENSE, attackerSco.phase());
        assertFalse(attackerSco.targetsAttacker());
        assertEquals(xxcha.getFaction(), attackerSco.groups().getFirst().ownerName());
        assertTrue(attackerSco.groups().getFirst().boundToCombatUnits(), "the Xxcha flagship fights and shoots");

        SimVolleySpec defenderSco = spec.volleySpecs().get(1);
        assertEquals(SimPhase.SPACE_CANNON_OFFENSE, defenderSco.phase());
        assertTrue(defenderSco.targetsAttacker());
        assertEquals(sol.getFaction(), defenderSco.groups().getFirst().ownerName());
        assertFalse(defenderSco.groups().getFirst().boundToCombatUnits());

        SimVolleySpec thirdPartySco = spec.volleySpecs().get(2);
        assertEquals(SimPhase.SPACE_CANNON_OFFENSE, thirdPartySco.phase());
        assertTrue(thirdPartySco.targetsAttacker());
        assertEquals(mirveda.getFaction(), thirdPartySco.groups().getFirst().ownerName());

        SimVolleySpec attackerAfb = spec.volleySpecs().get(3);
        assertEquals(SimPhase.ANTI_FIGHTER_BARRAGE, attackerAfb.phase());
        assertFalse(attackerAfb.targetsAttacker());
        assertEquals(xxcha.getFaction(), attackerAfb.groups().getFirst().ownerName());

        SimVolleySpec defenderAfb = spec.volleySpecs().get(4);
        assertEquals(SimPhase.ANTI_FIGHTER_BARRAGE, defenderAfb.phase());
        assertTrue(defenderAfb.targetsAttacker());
        assertEquals(sol.getFaction(), defenderAfb.groups().getFirst().ownerName());
    }

    @Test
    void gravitonAppliesFightersLastMergedPerTargetWithoutClearingTheStoredValue() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, sol.getColorID()), 1);
        harness.game.setStoredValue(sol.getFaction() + "graviton", "yes");

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, xxcha), SimSideInput.fromTile(tile, sol));

        List<SimVolleySpec> sco = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.SPACE_CANNON_OFFENSE)
                .toList();
        assertEquals(2, sco.size());
        SimVolleySpec attackerVolley = sco.get(0);
        assertFalse(attackerVolley.targetsAttacker());
        assertEquals(
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                attackerVolley.policy(),
                "the graviton holder itself gets no reorder: no other player holds graviton against sol");
        SimVolleySpec defenderVolley = sco.get(1);
        assertTrue(defenderVolley.targetsAttacker());
        assertEquals(
                SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST,
                defenderVolley.policy(),
                "sol holds graviton, so every SCO volley targeting xxcha reorders fighters-last");
        assertEquals(
                "yes",
                harness.game.getStoredValue(sol.getFaction() + "graviton"),
                "the real path clears graviton on assignment; the sim must not");
    }

    @Test
    void justicerrailShooterTriggersFightersLastAgainstItsTarget() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, sol.getColorID()), 1);
        xxcha.addOwnedUnitByID("tf-justicerrail");

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, xxcha), SimSideInput.fromTile(tile, sol));

        List<SimVolleySpec> sco = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.SPACE_CANNON_OFFENSE)
                .toList();
        assertEquals(2, sco.size());
        assertEquals(
                SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST,
                sco.get(0).policy(),
                "an SCO shooter owning tf-justicerrail counts as holding graviton against its target");
        assertEquals(
                SimAssignmentPolicy.SPACE_CANNON_SHIPS,
                sco.get(1).policy(),
                "nobody other than xxcha holds graviton, so volleys targeting xxcha stay in cost order");
        assertTrue(
                harness.game.getStoredValue(xxcha.getFaction() + "graviton").isEmpty(),
                "the real roll path sets the stored value here; the sim must not");
    }

    @Test
    void ebsSpaceDockFiresThreeDiceCappedAtOneDockWithoutClearingTheStoredValue() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Spacedock, mentak.getColorID()), 2);
        harness.game.setStoredValue("EBSFaction", mentak.getFaction());

        SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                harness.game, tile, SimSideInput.fromTile(tile, sol), SimSideInput.fromTile(tile, mentak));

        List<SimVolleySpec> sco = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.SPACE_CANNON_OFFENSE)
                .toList();
        assertEquals(1, sco.size());
        SimVolleySpec defenderVolley = sco.getFirst();
        assertTrue(defenderVolley.targetsAttacker());
        assertEquals(1, defenderVolley.groups().size());
        SimVolleyGroup dock = defenderVolley.groups().getFirst();
        assertEquals("spacedock", dock.unitId());
        assertEquals(1, dock.quantity(), "Experimental Battlestation: one dock fires, however many stand");
        assertEquals(3, dock.dicePerUnit());
        assertEquals(6, dock.hitsOn(), "EBS 5, and Sol's Antimass Deflectors apply: the attacker is the active player");
        assertFalse(dock.boundToCombatUnits());
        assertEquals(
                mentak.getFaction(),
                harness.game.getStoredValue("EBSFaction"),
                "the real roller clears EBSFaction when it fires; the sim must not");
    }

    @Test
    void hypotheticalAttackerMatchingRealTileMapsIdenticallyIncludingVolleys() {
        CombatTestHarness harness = new CombatTestHarness();
        Player xxcha = harness.player("xxcha");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, xxcha, UnitType.Flagship, 1);
        CombatTestHarness.add(tile, xxcha, UnitType.Destroyer, 2);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 2);
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        tile.addUnit("wellon", Units.getUnitKey(UnitType.Pds, sol.getColorID()), 1);

        SimSideInput real = SimSideInput.fromTile(tile, xxcha);
        SimSideInput hypothetical = SimSideInput.hypothetical(xxcha, Map.of("fs", 1, "dd", 2));
        SimSideInput defender = SimSideInput.fromTile(tile, sol);

        SimBattleSpec realSpec = CombatSimStateMapper.mapSpaceCombatWithOpeners(harness.game, tile, real, defender);
        SimBattleSpec hypotheticalSpec =
                CombatSimStateMapper.mapSpaceCombatWithOpeners(harness.game, tile, hypothetical, defender);

        assertEquals(realSpec, hypotheticalSpec);
        assertFalse(realSpec.volleySpecs().isEmpty(), "test premise: the battle has opener volleys");
    }
}
