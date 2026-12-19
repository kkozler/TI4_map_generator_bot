package ti4.service.combat.odds.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.odds.whatif.WhatIfToggles.Contribution;
import ti4.service.combat.odds.whatif.WhatIfToggles.Resolution;
import ti4.service.combat.odds.whatif.WhatIfToggles.ToggleOption;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SimSideInput;
import ti4.service.combat.sim.SimVolleySpec;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-8 ground opponent-assumption catalog: pinned membership
 * per surface flavor, the {@code o.bunker} data-modifier carriage all the way into the mapped
 * Bombardment volley threshold, hand-independence, the space-only entries' absence, and space
 * invariance through the {@link CombatScope} parameter (the milestone-7 suite
 * {@link OpponentAssumptionsTest} runs unmodified beside this file as the other half of that
 * pin).
 */
class GroundOpponentAssumptionsTest extends BaseTi4Test {

    @Test
    void groundCatalogIsPinnedPerSurfaceFlavor() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);

        assertEquals(
                List.of("o.mb", "o.ft", "o.er", "o.bunker"),
                tokens(OpponentAssumptions.availableAssumptions(
                        harness.game, tile, sol, mentak, CombatScope.groundAttacker(true, wellon))),
                "the invader-openered ground catalog for a plain opponent");
        assertEquals(
                List.of("o.mb", "o.ft", "o.er", "o.ta", "o.bunker"),
                tokens(OpponentAssumptions.availableAssumptions(
                        harness.game, tile, sol, titans, CombatScope.groundAttacker(true, wellon))),
                "their ready Titans agent joins through its public gate");
        assertEquals(
                List.of("o.mb", "o.ft", "o.er"),
                tokens(OpponentAssumptions.availableAssumptions(
                        harness.game, tile, sol, mentak, CombatScope.groundAttacker(false, wellon))),
                "no simulated Bombardment volley, no Bunker to assume");
        assertEquals(
                List.of("o.mb", "o.ft", "o.er"),
                tokens(OpponentAssumptions.availableAssumptions(
                        harness.game, tile, mentak, sol, CombatScope.groundDefender(true, wellon))),
                "a defending requester is not bombarding — their opponent's Bunker has nothing to dim");

        for (ToggleOption option : OpponentAssumptions.availableAssumptions(
                harness.game, tile, sol, titans, CombatScope.groundAttacker(true, wellon))) {
            assertTrue(option.label().length() <= 100, "select label cap: " + option.label());
            assertTrue(option.description().length() <= 100, "select description cap: " + option.description());
            assertTrue(
                    option.description().endsWith("your assumption, not read from their hand"),
                    "every assumption is stamped with its provenance: " + option.description());
        }
    }

    @Test
    void spaceOnlyAssumptionsStayAbsentOnGroundAndDropWithLabels() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Player yin = harness.player("yin");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        letnev.setTg(5);
        CombatScope scope = CombatScope.groundAttacker(true, wellon);

        for (Player opponent : List.of(letnev, yin)) {
            List<String> offered =
                    tokens(OpponentAssumptions.availableAssumptions(harness.game, tile, sol, opponent, scope));
            for (String absent : List.of("o.dh.1", "o.dh.2", "o.sh.1", "o.sh.2", "o.mr", "o.dev", "o.norisk")) {
                assertTrue(!offered.contains(absent), absent + " must be absent on ground: " + offered);
            }
        }

        Resolution resolution = OpponentAssumptions.resolve(
                harness.game, tile, sol, letnev, scope, List.of("o.dh.2", "o.norisk", "o.ft"));
        assertEquals(List.of("o.ft"), tokens(resolution.applied()));
        assertEquals(
                List.of("They play Direct Hit ×2", "They won't risk Direct Hit"),
                resolution.droppedLabels(),
                "space tokens on a ground resolution drop with their catalog labels");
    }

    @Test
    void groundAssumptionsCarryTheExpectedContributions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatScope scope = CombatScope.groundAttacker(true, wellon);

        List<ToggleOption> options = OpponentAssumptions.availableAssumptions(harness.game, tile, sol, mentak, scope);

        ToggleOption fireTeam = findByToken(options, "o.ft").orElseThrow();
        assertEquals("They play Fire Team", fireTeam.label());
        assertEquals(new Contribution.Effect(new SimEffect.SelfReroll(1)), fireTeam.contribution());

        ToggleOption repairs = findByToken(options, "o.er").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.EmergencyRepairs()), repairs.contribution());
        assertTrue(
                repairs.description().startsWith("Repairs all their damaged units once"),
                "the ground wording says units, not ships: " + repairs.description());

        ToggleOption bunker = findByToken(options, "o.bunker").orElseThrow();
        assertEquals("They play Bunker", bunker.label());
        assertEquals(
                "minus4_bombard",
                bunker.mod().getModifier().getAlias(),
                "the assumption injects Bunker's data modifier, name-paired like a declared play");
        assertEquals(Boolean.TRUE, bunker.mod().getModifier().getApplyToOpponent());
        assertEquals(CombatRollType.bombardment, bunker.mod().getModifier().getForCombatAbility());
    }

    /**
     * The load-bearing {@code o.bunker} verification: the opponent-side hypothetical mod must
     * actually reach the mapper's Bombardment volley composition — a −4 on the attacker's
     * bombardment threshold — and nothing else (the ground combat rounds are untouched).
     */
    @Test
    void bunkerShiftsTheMappedBombardmentThresholdByFour() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatTestHarness.add(tile, sol, UnitType.Dreadnought, 1);
        CombatTestHarness.add(tile, "wellon", sol, UnitType.Infantry, 2);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 2);
        SimSideInput attacker = SimSideInput.fromPlanet(tile, wellon, sol);
        SimSideInput defender = SimSideInput.fromPlanet(tile, wellon, mentak);

        SimBattleSpec plain = CombatSimStateMapper.mapInvasion(
                harness.game, tile, wellon, attacker, defender, CombatSimStateMapper.InvasionOptions.NONE);
        Resolution bunker = OpponentAssumptions.resolve(
                harness.game, tile, sol, mentak, CombatScope.groundAttacker(true, wellon), List.of("o.bunker"));
        assertEquals(List.of("o.bunker"), tokens(bunker.applied()), "test premise");
        SimBattleSpec assumed = CombatSimStateMapper.mapInvasion(
                harness.game,
                tile,
                wellon,
                attacker,
                defender.withHypotheticals(bunker.hypotheticals()),
                CombatSimStateMapper.InvasionOptions.NONE);

        int plainHitsOn = bombardmentHitsOn(plain);
        int assumedHitsOn = bombardmentHitsOn(assumed);
        assertEquals(
                Math.min(11, plainHitsOn + 4),
                assumedHitsOn,
                "the assumed Bunker applies -4 to the bombardment threshold (clamped at never-hits)");
        assertEquals(
                plain.attackerGroups(),
                assumed.attackerGroups(),
                "a bombardment-scoped opponent mod never leaks into the ground combat rounds");
        assertEquals(plain.defenderGroups(), assumed.defenderGroups());
    }

    @Test
    void assumedMoraleBoostIsExcludedByADeclaredOneOnGroundToo() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatScope scope = CombatScope.groundAttacker(true, wellon);

        assertTrue(findByToken(OpponentAssumptions.availableAssumptions(harness.game, tile, sol, mentak, scope), "o.mb")
                .isPresent());

        mentak.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", mentak.getNumberOfTurns()));
        assertTrue(
                findByToken(OpponentAssumptions.availableAssumptions(harness.game, tile, sol, mentak, scope), "o.mb")
                        .isEmpty(),
                "the ONE_ROUND declared Morale Boost is visible to the same-name read on any holder");
    }

    /** The zero-footprint promise, ground edition: hands never move the catalog or a resolution. */
    @Test
    void groundCatalogAndResolutionAreHandIndependent() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatScope scope = CombatScope.groundAttacker(true, wellon);
        List<String> selection = List.of("o.mb", "o.ft", "o.bunker");

        List<ToggleOption> emptyHand = OpponentAssumptions.availableAssumptions(harness.game, tile, sol, mentak, scope);
        Resolution emptyHandResolution = OpponentAssumptions.resolve(harness.game, tile, sol, mentak, scope, selection);

        for (String alias : List.of("mb1", "mb2", "fire_team", "blitz", "disable", "bunker", "emergency", "mjets1")) {
            mentak.setActionCard(alias);
        }
        mentak.setPromissoryNote("war_funding");
        sol.setActionCard("bunker");
        sol.setActionCard("fire_team");

        assertEquals(
                emptyHand,
                OpponentAssumptions.availableAssumptions(harness.game, tile, sol, mentak, scope),
                "hands must never move the ground catalog");
        assertEquals(
                emptyHandResolution,
                OpponentAssumptions.resolve(harness.game, tile, sol, mentak, scope, selection),
                "hands must never move a ground resolution");
    }

    @Test
    void spaceAssumptionsAreByteIdenticalThroughTheScopeParameter() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        letnev.setTg(3);
        List<String> selection = List.of("o.mb", "o.dh.1", "o.dh.2", "o.norisk", "junk");

        for (boolean openersIncluded : List.of(true, false)) {
            assertEquals(
                    OpponentAssumptions.availableAssumptions(harness.game, tile, sol, letnev, openersIncluded),
                    OpponentAssumptions.availableAssumptions(
                            harness.game, tile, sol, letnev, CombatScope.space(openersIncluded)),
                    "the boolean signature and the space scope must enumerate identically");
            assertEquals(
                    OpponentAssumptions.resolve(harness.game, tile, sol, letnev, openersIncluded, selection),
                    OpponentAssumptions.resolve(
                            harness.game, tile, sol, letnev, CombatScope.space(openersIncluded), selection),
                    "and resolve identically");
        }
    }

    private static Planet planet(Tile tile) {
        return (Planet) tile.getUnitHolders().get("wellon");
    }

    private static int bombardmentHitsOn(SimBattleSpec spec) {
        SimVolleySpec bombardment = spec.volleySpecs().stream()
                .filter(volley -> volley.phase() == SimPhase.BOMBARDMENT)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no Bombardment volley mapped: " + spec.volleySpecs()));
        return bombardment.groups().getFirst().hitsOn();
    }

    private static List<String> tokens(List<ToggleOption> options) {
        return options.stream().map(ToggleOption::token).toList();
    }

    private static Optional<ToggleOption> findByToken(List<ToggleOption> options, String token) {
        return options.stream().filter(option -> token.equals(option.token())).findFirst();
    }
}
