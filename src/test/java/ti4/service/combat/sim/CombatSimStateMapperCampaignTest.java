package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Units.UnitType;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Real-state tests for {@code CombatSimStateMapper.mapCampaign}: it composes the two existing
 * mappings unchanged and derives the cross-binding table by unit identity — staged-fleet
 * bombarders bind to their space-leg units, shooters absent from the space fleet stay unbound,
 * non-bombardment volleys (Space Cannon Defence) carry no binding, and a Harrow volley shares
 * the bombardment binding.
 */
class CombatSimStateMapperCampaignTest extends BaseTi4Test {

    @Test
    void stagedFleetBombardersCrossBindToTheirSpaceLegUnits() {
        // The muaat war sun bypasses the PDS's Planetary Shield, so the bombardment and Space
        // Cannon Defence volleys coexist. The staged fleet: destroyer (cost 1), 2 dreadnoughts
        // (cost 4), war sun (highest cost) — mapSide orders groups cost-ascending, so the space
        // attacker expands to [destroyer, dread, dread, war sun] = indices 0..3.
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, muaat, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Pds, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromTile(tile, muaat),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(muaat, Map.of("gf", 3)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);

        assertNotNull(spec.spaceSpec());
        assertEquals(SimCombatKind.SPACE, spec.spaceSpec().kind());
        assertEquals(SimCombatKind.GROUND, spec.invasionSpec().kind());
        assertTrue(spec.spaceContested(), "the mentak cruisers make the space leg a battle");

        List<SimVolley> volleys = spec.invasionSpec().volleys();
        List<int[]> bindings = spec.invasionVolleyCrossBindings();
        assertEquals(volleys.size(), bindings.size(), "the binding table is parallel to the expanded volleys");

        int bombardmentIndex = phaseIndex(volleys, SimPhase.BOMBARDMENT);
        SimVolleySpec bombardmentSpec = findPhase(spec.invasionSpec(), SimPhase.BOMBARDMENT);
        assertEquals(
                2,
                bombardmentSpec.groups().size(),
                "the dreadnoughts and the war sun bombard — the destroyer contributes nothing");
        assertEquals(2, bombardmentSpec.groups().get(0).quantity(), "cost-ascending: the dreadnoughts first");
        assertEquals(1, bombardmentSpec.groups().get(1).quantity(), "then the war sun");

        // Each shooter binds to its space-leg unit at the space group's expansion offset — the
        // same first-match-by-unit-id convention the invasion's own bound groups use: shooters
        // [dread, dread, war sun] -> space units [1, 2, 3] (index 0 is the destroyer).
        assertArrayEquals(new int[] {1, 2, 3}, bindings.get(bombardmentIndex));

        // Space Cannon Defence is the defender's volley: never cross-bound.
        int scdIndex = phaseIndex(volleys, SimPhase.SPACE_CANNON_DEFENSE);
        assertEquals(0, bindings.get(scdIndex).length);
    }

    /**
     * Milestone-8 decision 4 (the stage-9 mapper fix): a STAGED space attacker's bombardment
     * shooters derive from the staged composition, never the real board. Real dreadnoughts stand
     * in the tile, but the staged fleet holds only a destroyer — so no bombardment volley maps at
     * all (a destroyer has no bombardment dice), and by extension an empty staged fleet is the
     * planner's pure-invasion-without-bombardment degenerate.
     */
    @Test
    void stagedFleetWithoutBombardersMapsNoBombardmentVolley() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2); // real board bombarders, ignored
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypothetical(sol, Map.of("dd", 1)),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);

        assertTrue(
                spec.invasionSpec().volleySpecs().stream().noneMatch(v -> v.phase() == SimPhase.BOMBARDMENT),
                "the staged fleet has no bombard-capable ship, so the board's dreadnoughts must not bombard");

        SimCampaignSpec emptyStaged = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypothetical(sol, Map.of()),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);
        assertTrue(
                emptyStaged.invasionSpec().volleySpecs().stream().noneMatch(v -> v.phase() == SimPhase.BOMBARDMENT),
                "an empty staged fleet bombards with nothing — the pure-invasion degenerate");
    }

    /**
     * The staged twin of the tile scan: a staged war sun bombards a system where the player has
     * no board units at all, its shooters cross-bind to the staged space leg, and its
     * {@code disablesPlanetaryShield} lowers the defending PDS's shield (the settled
     * staged-bombardment rule end to end). A staged fleet without the war sun stays
     * shield-blocked on the same board.
     */
    @Test
    void stagedWarSunBombardsADistantTileAndBypassesTheShield() {
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Pds, 1); // Planetary Shield source
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypothetical(muaat, Map.of("ws", 1, "dd", 1)),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(muaat, Map.of("gf", 3)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);

        assertFalse(
                spec.invasionSpec().bombardmentBlock().blocked(),
                "the staged war sun's disablesPlanetaryShield bypasses the PDS shield");
        SimVolleySpec bombardment = findPhase(spec.invasionSpec(), SimPhase.BOMBARDMENT);
        assertEquals(1, bombardment.groups().size(), "only the war sun bombards — the destroyer cannot");
        assertEquals("ws", bombardment.groups().getFirst().asyncId());

        // The staged war sun IS a space participant, so its shooters cross-bind by unit id.
        List<SimVolley> volleys = spec.invasionSpec().volleys();
        int bombardmentIndex = phaseIndex(volleys, SimPhase.BOMBARDMENT);
        int[] binding = spec.invasionVolleyCrossBindings().get(bombardmentIndex);
        assertEquals(volleys.get(bombardmentIndex).shooters().size(), binding.length);
        for (int index : binding) {
            assertTrue(index >= 0, "a staged bombarder must bind to its own space-leg unit");
        }

        // Control: without the war sun the same board stays shield-blocked — no bombardment.
        SimCampaignSpec blockedSpec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypothetical(muaat, Map.of("dd", 2)),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(muaat, Map.of("gf", 3)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);
        assertTrue(blockedSpec.invasionSpec().bombardmentBlock().planetaryShield());
        assertTrue(blockedSpec.invasionSpec().volleySpecs().stream().noneMatch(v -> v.phase() == SimPhase.BOMBARDMENT));
    }

    /** Declared Blitz over a staged fleet: non-fighter bombard-less staged ships gain B6 synthetics. */
    @Test
    void stagedBlitzSyntheticsComeFromTheStagedComposition() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypothetical(sol, Map.of("dd", 2, "ff", 3)),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                new CombatSimStateMapper.InvasionOptions(false, true));

        SimVolleySpec bombardment = findPhase(spec.invasionSpec(), SimPhase.BOMBARDMENT);
        assertEquals(1, bombardment.groups().size(), "the destroyers gain Blitz bombardment; fighters never do");
        SimVolleyGroup blitzGroup = bombardment.groups().getFirst();
        assertEquals("dd", blitzGroup.asyncId());
        assertEquals(2, blitzGroup.quantity());
        assertEquals(1, blitzGroup.dicePerUnit());
        assertEquals(6, blitzGroup.hitsOn());
    }

    /**
     * The board-read path keeps the tile scan: a bombarder that is not a space participant (the
     * L1Z1X mech bombarding from a planet) has no space-leg carrier, so its cross-binding stays
     * {@code -1} and it fires unconditionally.
     */
    @Test
    void boardReadBombardersAbsentFromTheSpaceFleetFightUnbound() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        // A mech standing on the contested planet: the tile scan picks it up as a bombarder,
        // but the space leg (fromTile) holds no mechs — no unit-id match, binding -1.
        CombatTestHarness.add(tile, "wellon", l1z1x, UnitType.Mech, 1);
        CombatTestHarness.add(tile, l1z1x, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromTile(tile, l1z1x),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(l1z1x, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);

        List<SimVolley> volleys = spec.invasionSpec().volleys();
        int bombardmentIndex = phaseIndex(volleys, SimPhase.BOMBARDMENT);
        int[] binding = spec.invasionVolleyCrossBindings().get(bombardmentIndex);
        assertEquals(volleys.get(bombardmentIndex).shooters().size(), binding.length);
        for (int index : binding) {
            assertEquals(-1, index, "a bombarder outside the space battle fires unbound");
        }
    }

    @Test
    void harrowVolleySharesTheBombardmentCrossBinding() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, mentak, UnitType.Cruiser, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                harness.game,
                tile,
                wellon,
                SimSideInput.fromTile(tile, l1z1x),
                SimSideInput.fromTile(tile, mentak),
                SimSideInput.hypotheticalGround(l1z1x, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                CombatSimStateMapper.InvasionOptions.NONE);

        List<SimVolley> volleys = spec.invasionSpec().volleys();
        int bombardmentIndex = phaseIndex(volleys, SimPhase.BOMBARDMENT);
        int harrowIndex = phaseIndex(volleys, SimPhase.END_OF_GROUND_ROUND);
        List<int[]> bindings = spec.invasionVolleyCrossBindings();
        assertTrue(bindings.get(bombardmentIndex).length > 0, "the L1Z1X bombardment is cross-bound");
        assertArrayEquals(
                bindings.get(bombardmentIndex),
                bindings.get(harrowIndex),
                "Harrow re-rolls the same bombardment shooters, so it carries the same binding");
    }

    private static int phaseIndex(List<SimVolley> volleys, SimPhase phase) {
        for (int v = 0; v < volleys.size(); v++) {
            if (volleys.get(v).phase() == phase) {
                return v;
            }
        }
        throw new AssertionError("no volley in phase " + phase);
    }

    private static SimVolleySpec findPhase(CombatSimStateMapper.SimBattleSpec spec, SimPhase phase) {
        return spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == phase)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no volley spec in phase " + phase));
    }
}
