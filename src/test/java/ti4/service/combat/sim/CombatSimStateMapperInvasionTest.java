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
import ti4.helpers.Units.UnitType;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-8 stage-5 invasion mapping
 * ({@code CombatSimStateMapper.mapInvasion}): the bombardment and Space Cannon Defence shooter
 * mirrors, the Planetary Shield / Conventions-of-War predicate, Harrow, the Blitz and Disable
 * invasion options, ground auto-effect merging, and the mapping's zero game-state footprint.
 */
class CombatSimStateMapperInvasionTest extends BaseTi4Test {

    @Test
    void bombardmentVolleyCollectsTileWideBombardersWithTheirRollTypeProfile() {
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness, tile, wellon, muaat, mentak);

        SimVolleySpec bombardment = findPhase(spec, SimPhase.BOMBARDMENT);
        assertFalse(bombardment.targetsAttacker(), "bombardment hits the defender's ground forces");
        assertEquals(SimAssignmentPolicy.GROUND_ALL, bombardment.policy());
        assertEquals(2, bombardment.groups().size());
        assertTrue(
                bombardment.groups().stream().noneMatch(SimVolleyGroup::boundToCombatUnits),
                "bombarding ships are never ground participants");
        for (SimVolleyGroup group : bombardment.groups()) {
            UnitModel model = muaat.getPriorityUnitByAsyncID(group.asyncId(), null);
            assertEquals(
                    model.getCombatDieCountForAbility(CombatRollType.bombardment, muaat),
                    group.dicePerUnit(),
                    "the volley profile is the real roller's bombardment profile");
            assertEquals(
                    Math.clamp(model.getCombatDieHitsOnForAbility(CombatRollType.bombardment, muaat), 1, 11),
                    group.hitsOn());
        }
    }

    @Test
    void plasmaScoringFlowsThroughTheBombardmentRollTypePipeline() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        int extraBefore =
                totalExtraDice(findPhase(mapInvasion(harness, tile, wellon, sol, mentak), SimPhase.BOMBARDMENT));
        sol.addTech("ps");
        int extraAfter =
                totalExtraDice(findPhase(mapInvasion(harness, tile, wellon, sol, mentak), SimPhase.BOMBARDMENT));

        // The sim assumes Plasma Scoring's die is assigned to the simulated planet (the real bot
        // only rolls it if the assignment UI allotted it there) — documented divergence.
        assertEquals(extraBefore + 1, extraAfter, "Plasma Scoring adds one _best_-scoped bombardment die");
    }

    @Test
    void articlesOfWarStripsTheAnnihilatorFromTheBombardmentVolley() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", l1z1x, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimVolleySpec before = findPhase(mapInvasion(harness, tile, wellon, l1z1x, mentak), SimPhase.BOMBARDMENT);
        assertTrue(
                before.groups().stream().anyMatch(group -> "mf".equals(group.asyncId())),
                "the L1Z1X mech bombards from the planet (tile-wide scan)");

        harness.game.addLaw("articles_war", null);
        SimVolleySpec after = findPhase(mapInvasion(harness, tile, wellon, l1z1x, mentak), SimPhase.BOMBARDMENT);
        assertTrue(
                after.groups().stream().noneMatch(group -> "mf".equals(group.asyncId())),
                "Articles of War strips the Annihilator's bombardment (CombatRollService:330-339)");
    }

    @Test
    void spaceCannonDefenceBindsCompositionShootersAndLeavesPlainPdsUnbound() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Pds, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness, tile, wellon, sol, xxcha);

        SimVolleySpec scd = findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE);
        assertTrue(scd.targetsAttacker(), "Space Cannon Defence hits the attacker's landing party");
        assertEquals(SimAssignmentPolicy.GROUND_ALL, scd.policy());
        SimVolleyGroup mech = findGroup(scd, "mf");
        assertTrue(
                mech.boundToCombatUnits(), "the Xxcha mech is a ground participant — killed by bombardment, no roll");
        SimVolleyGroup pds = findGroup(scd, "pd");
        assertFalse(pds.boundToCombatUnits(), "plain PDS is no participant and always fires");

        harness.game.addLaw("articles_war", null);
        SimVolleySpec stripped =
                findPhase(mapInvasion(harness, tile, wellon, sol, xxcha), SimPhase.SPACE_CANNON_DEFENSE);
        assertTrue(
                stripped.groups().stream().noneMatch(group -> "mf".equals(group.asyncId())),
                "Articles of War silences Indomitus (CombatRollService:318-329)");
        assertTrue(stripped.groups().stream().anyMatch(group -> "pd".equals(group.asyncId())));
    }

    @Test
    void helTitansBindToTheirCombatGroupAsScdShooters() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Pds, 2);
        CombatTestHarness.add(tile, "wellon", titans, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        // The Hel Titans carry PLANETARY SHIELD, so bombardment is blocked — the Space Cannon
        // Defence volley is the assertion target here.
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);

        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 3)),
                SimSideInput.fromPlanet(tile, wellon, titans),
                CombatSimStateMapper.InvasionOptions.NONE);

        assertTrue(spec.bombardmentBlock().planetaryShield(), "the Hel Titans shield their planet");
        SimVolleyGroup helTitan = findGroup(findPhase(spec, SimPhase.SPACE_CANNON_DEFENSE), "pd");
        assertEquals(2, helTitan.quantity());
        assertTrue(helTitan.boundToCombatUnits(), "Hel Titans are real ground participants");
    }

    @Test
    void planetaryShieldBlocksEveryBombardmentClassSource() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(mentak, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, sol),
                new CombatSimStateMapper.InvasionOptions(false, true));

        assertTrue(spec.bombardmentBlock().planetaryShield());
        assertFalse(spec.bombardmentBlock().conventionsOfWar());
        assertTrue(spec.bombardmentBlock().blocked());
        assertTrue(
                spec.volleySpecs().stream()
                        .noneMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT
                                || volley.phase() == SimPhase.END_OF_GROUND_ROUND),
                "shield up: no bombardment volley, no Harrow — and no Blitz shooters despite the option");
        assertTrue(
                spec.volleySpecs().stream().anyMatch(volley -> volley.phase() == SimPhase.SPACE_CANNON_DEFENSE),
                "the defender's PDS still fires Space Cannon Defence");
    }

    @Test
    void warSunAndTwoRamBypassThePlanetaryShield() {
        CombatTestHarness harness = new CombatTestHarness();
        Player muaat = harness.player("muaat");
        Player l1z1x = harness.player("l1z1x");
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, muaat, UnitType.Warsun, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        assertTrue(
                muaat.getPriorityUnitByAsyncID("ws", null).getDisablesPlanetaryShield(),
                "test premise: the Prototype War Sun lowers shields");

        CombatSimStateMapper.SimBattleSpec warSunSpec = mapInvasion(harness, tile, wellon, muaat, sol);
        assertFalse(warSunSpec.bombardmentBlock().blocked(), "one war sun lowers the whole shield");
        assertTrue(warSunSpec.volleySpecs().stream().anyMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT));

        // 2RAM is an "At any time" passive on public commander state — auto-derived.
        Tile l1z1xTile = harness.tile("19", "101");
        CombatTestHarness.add(l1z1xTile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(l1z1xTile, "wellon", sol, UnitType.Pds, 1);
        CombatTestHarness.add(l1z1xTile, "wellon", sol, UnitType.Infantry, 1);
        Planet l1z1xWellon = (Planet) l1z1xTile.getUnitHolders().get("wellon");
        assertFalse(
                mapInvasion(harness, l1z1xTile, l1z1xWellon, l1z1x, sol)
                        .bombardmentBlock()
                        .blocked(),
                "an unlocked 2RAM ignores PLANETARY SHIELD");

        l1z1x.getLeader("l1z1xcommander").ifPresent(leader -> leader.setLocked(true));
        assertTrue(
                mapInvasion(harness, l1z1xTile, l1z1xWellon, l1z1x, sol)
                        .bombardmentBlock()
                        .blocked(),
                "a locked commander is no bypass");
    }

    @Test
    void conventionsOfWarBlocksBombardingCulturalPlanets() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("25"); // Quann — cultural
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "quann", mentak, UnitType.Infantry, 2);
        Planet quann = (Planet) tile.getUnitHolders().get("quann");

        assertFalse(
                mapInvasion(harness, tile, quann, sol, mentak)
                        .bombardmentBlock()
                        .blocked(),
                "no law, no block");
        harness.game.addLaw("conventions", null);
        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness, tile, quann, sol, mentak);
        assertTrue(spec.bombardmentBlock().conventionsOfWar());
        assertFalse(spec.bombardmentBlock().planetaryShield());
        assertTrue(spec.volleySpecs().stream().noneMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT));
    }

    @Test
    void disableStripsPdsShieldAndPdsSpaceCannonButNotTheMech() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, mentak, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec plain = mapInvasion(harness, tile, wellon, mentak, xxcha);
        assertTrue(plain.bombardmentBlock().planetaryShield(), "the plain PDS shields the planet");

        CombatSimStateMapper.SimBattleSpec disabled = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(mentak, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, xxcha),
                new CombatSimStateMapper.InvasionOptions(true, false));
        assertFalse(disabled.bombardmentBlock().blocked(), "Disable strips the PDS shield");
        assertTrue(disabled.volleySpecs().stream().anyMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT));
        SimVolleySpec scd = findPhase(disabled, SimPhase.SPACE_CANNON_DEFENSE);
        assertTrue(
                scd.groups().stream().noneMatch(group -> "pd".equals(group.asyncId())),
                "Disable strips PDS SPACE CANNON");
        assertTrue(
                scd.groups().stream().anyMatch(group -> "mf".equals(group.asyncId())),
                "Indomitus is a mech, not a PDS unit — it keeps firing");
    }

    @Test
    void l4DisruptorsSuppressSpaceCannonDefenceEntirely() {
        CombatTestHarness harness = new CombatTestHarness();
        Player letnev = harness.player("letnev");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, letnev, UnitType.Dreadnought, 1);
        // Mech only — no PDS, so no shield: the assertion isolates the L4 strip.
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        assertTrue(letnev.hasTech("l4"), "test premise: the Barony carry L4 Disruptors");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness, tile, wellon, letnev, xxcha);
        assertTrue(
                spec.volleySpecs().stream().noneMatch(volley -> volley.phase() == SimPhase.SPACE_CANNON_DEFENSE),
                "units cannot use SPACE CANNON against an L4 invasion");
        assertTrue(spec.volleySpecs().stream().anyMatch(volley -> volley.phase() == SimPhase.BOMBARDMENT));
    }

    @Test
    void harrowAddsTheRecurringVolleyForTheL1z1xAttacker() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        CombatSimStateMapper.SimBattleSpec spec = mapInvasion(harness, tile, wellon, l1z1x, mentak);
        SimVolleySpec harrow = findPhase(spec, SimPhase.END_OF_GROUND_ROUND);
        assertFalse(harrow.targetsAttacker());
        assertEquals(SimAssignmentPolicy.GROUND_ALL, harrow.policy());
        assertEquals(
                findPhase(spec, SimPhase.BOMBARDMENT).groups(),
                harrow.groups(),
                "Harrow re-makes the same bombardment rolls at each round's end");

        // A non-L1Z1X attacker with the same board maps no Harrow.
        Tile solTile = harness.tile("19", "102");
        CombatTestHarness.add(solTile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(solTile, "wellon", mentak, UnitType.Infantry, 2);
        Planet solWellon = (Planet) solTile.getUnitHolders().get("wellon");
        assertTrue(mapInvasion(harness, solTile, solWellon, sol, mentak).volleySpecs().stream()
                .noneMatch(volley -> volley.phase() == SimPhase.END_OF_GROUND_ROUND));
    }

    @Test
    void blitzAddsSyntheticShootersForBombardlessNonFighterShips() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, sol, UnitType.Destroyer, 1);
        CombatTestHarness.add(tile, sol, UnitType.Fighter, 3);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");

        SimVolleySpec plain = findPhase(mapInvasion(harness, tile, wellon, sol, mentak), SimPhase.BOMBARDMENT);
        assertEquals(1, plain.groups().size(), "without Blitz only the dreadnought bombards");

        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                SimSideInput.hypotheticalGround(sol, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, wellon, mentak),
                new CombatSimStateMapper.InvasionOptions(false, true));
        SimVolleySpec blitz = findPhase(spec, SimPhase.BOMBARDMENT);

        assertEquals(3, blitz.groups().size(), "dreadnought + Blitz cruisers + Blitz destroyer");
        assertTrue(blitz.groups().stream().noneMatch(group -> "ff".equals(group.asyncId())), "fighters never Blitz");
        SimVolleyGroup cruisers = findGroup(blitz, "ca");
        assertEquals(2, cruisers.quantity());
        assertEquals(1, cruisers.dicePerUnit());
        assertEquals(6, cruisers.hitsOn(), "BOMBARDMENT 6 (UnitModel:346-351, :373-378)");
        assertEquals(1, findGroup(blitz, "dd").quantity());
        SimVolleyGroup dreadnought = findGroup(blitz, "dn");
        assertEquals(1, dreadnought.quantity());
        assertEquals(1, dreadnought.dicePerUnit(), "a ship with printed bombardment is never doubled by Blitz");
    }

    @Test
    void mapInvasionBuildsAGroundSpecInPhaseOrderWithMergedEffects() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 1);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        l1z1x.addTech("da");

        SimSideInput attacker = SimSideInput.hypotheticalGround(l1z1x, Map.of("gf", 3, "mf", 1))
                .withHypotheticals(new SimHypotheticals(
                        List.of(), List.of(new SimEffect.DuraniumArmor()), SustainPolicy.AVOID_DIRECT_HIT, false));
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                attacker,
                SimSideInput.fromPlanet(tile, wellon, xxcha),
                CombatSimStateMapper.InvasionOptions.NONE);

        assertEquals(SimCombatKind.GROUND, spec.kind());
        assertEquals(SimBombardmentBlock.NONE, spec.bombardmentBlock(), "2RAM bypasses the PDS shield");
        assertEquals(
                List.of(SimPhase.BOMBARDMENT, SimPhase.SPACE_CANNON_DEFENSE, SimPhase.END_OF_GROUND_ROUND),
                spec.volleySpecs().stream().map(SimVolleySpec::phase).toList(),
                "printed invasion phase order");
        assertEquals(
                List.of(new SimEffect.DuraniumArmor()),
                spec.attackerEffects().effects(),
                "the detected Duranium and its hypothetical duplicate collapse to one");
        assertEquals(SustainPolicy.AVOID_DIRECT_HIT, spec.attackerEffects().sustainPolicy());
        assertFalse(spec.attackerGroups().isEmpty(), "the ground rounds still run on the attacker's landing party");
    }

    @Test
    void mapInvasionLeavesNoGameStateFootprint() {
        CombatTestHarness harness = new CombatTestHarness();
        Player l1z1x = harness.player("l1z1x");
        Player xxcha = harness.player("xxcha");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, l1z1x, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, l1z1x, UnitType.Cruiser, 2);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Mech, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Pds, 1);
        CombatTestHarness.add(tile, "wellon", xxcha, UnitType.Infantry, 2);
        Planet wellon = (Planet) tile.getUnitHolders().get("wellon");
        l1z1x.addTech("ps");
        int planetScDice = wellon.getSpaceCannonDieCount();
        int planetScHitsOn = wellon.getSpaceCannonHitsOn();

        SimSideInput attacker = SimSideInput.hypotheticalGround(l1z1x, Map.of("gf", 3));
        SimSideInput defender = SimSideInput.fromPlanet(tile, wellon, xxcha);
        CombatSimStateMapper.InvasionOptions options = new CombatSimStateMapper.InvasionOptions(false, true);
        CombatSimStateMapper.SimBattleSpec first =
                CombatSimStateMapper.mapInvasion(harness.game, tile, wellon, attacker, defender, options);
        CombatSimStateMapper.SimBattleSpec second =
                CombatSimStateMapper.mapInvasion(harness.game, tile, wellon, attacker, defender, options);

        assertEquals(first, second, "mapping twice from unchanged state yields identical specs");
        assertEquals(planetScDice, wellon.getSpaceCannonDieCount(), "no Planet mutation");
        assertEquals(planetScHitsOn, wellon.getSpaceCannonHitsOn());
        assertTrue(
                harness.game.getStoredValue("BlitzFaction").isEmpty(),
                "the Blitz option never writes the stored value");
        assertTrue(l1z1x.getTempCombatModifiers().isEmpty());
        assertTrue(xxcha.getExhaustedPlanets().isEmpty());
    }

    private static CombatSimStateMapper.SimBattleSpec mapInvasion(
            CombatTestHarness harness, Tile tile, Planet planet, Player attacker, Player defender) {
        return CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                planet,
                SimSideInput.hypotheticalGround(attacker, Map.of("gf", 2)),
                SimSideInput.fromPlanet(tile, planet, defender),
                CombatSimStateMapper.InvasionOptions.NONE);
    }

    private static SimVolleySpec findPhase(CombatSimStateMapper.SimBattleSpec spec, SimPhase phase) {
        return spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == phase)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no volley in phase " + phase));
    }

    private static SimVolleyGroup findGroup(SimVolleySpec volley, String asyncId) {
        return volley.groups().stream()
                .filter(group -> asyncId.equals(group.asyncId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no volley group with asyncId " + asyncId));
    }

    private static int totalExtraDice(SimVolleySpec volley) {
        return volley.groups().stream().mapToInt(SimVolleyGroup::extraDice).sum();
    }
}
