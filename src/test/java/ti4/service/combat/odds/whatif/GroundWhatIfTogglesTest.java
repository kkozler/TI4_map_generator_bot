package ti4.service.combat.odds.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.Mapper;
import ti4.model.TechnologyModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.odds.whatif.WhatIfToggles.Contribution;
import ti4.service.combat.odds.whatif.WhatIfToggles.Resolution;
import ti4.service.combat.odds.whatif.WhatIfToggles.ToggleOption;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SustainPolicy;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-8 ground side of the what-if toggle layer: the
 * {@link CombatScope} parameter, the ground modifier-scope gate, the ground bespoke providers
 * ({@code e.ft}, {@code e.blitz}, {@code e.disable}, {@code e.mjets}, {@code e.proxima}), the
 * space-only providers' absence on ground, cap arithmetic, and — load-bearing for every
 * milestone-6/7 surface — space-enumeration invariance through the new parameter. The space
 * suites ({@link WhatIfTogglesTest}, {@link WhatIfEffectTogglesTest}) run unmodified beside this
 * file as the other half of that pin.
 */
class GroundWhatIfTogglesTest extends BaseTi4Test {

    /** Every space-only token, pinned absent on ground even with all of its sources granted. */
    private static final List<String> ABSENT_ON_GROUND =
            List.of("e.dh", "e.sh", "e.rs", "e.cte", "e.wf", "e.mr", "e.ic", "e.dev", "g", "e.norisk");

    @Test
    void invasionCatalogIsPinnedForAKittedInvader() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        titans.setActionCard("mb1");
        titans.setPromissoryNote("tekklar");
        titans.setActionCard("fire_team");
        titans.setActionCard("blitz");
        titans.setActionCard("disable");
        titans.setActionCard("mjets1");
        titans.setActionCard("emergency");

        List<ToggleOption> options =
                WhatIfToggles.availableToggles(harness.game, tile, titans, CombatScope.groundAttacker(true, wellon));

        assertEquals(
                List.of("a.mb1", "p.tekklar", "e.blitz", "e.disable", "e.er", "e.ft", "e.mjets", "e.ta"),
                tokens(options),
                "the pinned invader catalog: sorted modifier options, then bespoke sorted by token");
        for (ToggleOption option : options) {
            assertTrue(option.label().length() <= 100, "select label cap: " + option.label());
            assertTrue(option.description().length() <= 100, "select description cap: " + option.description());
        }

        Resolution all = WhatIfToggles.resolve(
                harness.game, tile, titans, CombatScope.groundAttacker(true, wellon), tokens(options));
        assertEquals(tokens(options), tokens(all.applied()), "every offered token round-trips through resolve");
        assertTrue(all.droppedLabels().isEmpty());
    }

    @Test
    void roundsOnlyAndDefenderFlavorsShedTheOpenerOptions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        titans.setActionCard("mb1");
        titans.setPromissoryNote("tekklar");
        titans.setActionCard("fire_team");
        titans.setActionCard("blitz");
        titans.setActionCard("disable");
        titans.setActionCard("mjets1");
        titans.setActionCard("emergency");
        List<String> roundsOnly = List.of("a.mb1", "p.tekklar", "e.er", "e.ft", "e.ta");

        assertEquals(
                roundsOnly,
                tokens(WhatIfToggles.availableToggles(
                        harness.game, tile, titans, CombatScope.groundAttacker(false, wellon))),
                "the ground-combat-start surface simulates no Bombardment or Space Cannon Defense");
        assertEquals(
                roundsOnly,
                tokens(WhatIfToggles.availableToggles(
                        harness.game, tile, titans, CombatScope.groundDefender(true, wellon))),
                "Blitz, Disable and Maneuvering Jets belong to the invader; Proxima needs the tech");
    }

    @Test
    void spaceOnlyTokensStayAbsentOnGroundWithEverySourceGranted() {
        CombatTestHarness harness = new CombatTestHarness();
        Player letnev = harness.player("letnev");
        Player yin = harness.player("yin");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        letnev.setTg(9);
        letnev.setActionCard("dh1");
        letnev.setActionCard("sh1");
        letnev.setActionCard("reflective");
        letnev.setActionCard("courageous");
        letnev.setPromissoryNote("war_funding");
        letnev.addTech("ic");
        letnev.addTech("gls");
        assertTrue(letnev.hasAbility("munitions"), "test premise");
        assertTrue(yin.hasAbility("devotion"), "test premise");

        for (CombatScope scope :
                List.of(CombatScope.groundAttacker(true, wellon), CombatScope.groundDefender(true, wellon))) {
            List<String> letnevTokens = tokens(WhatIfToggles.availableToggles(harness.game, tile, letnev, scope));
            List<String> yinTokens = tokens(WhatIfToggles.availableToggles(harness.game, tile, yin, scope));
            for (String token : ABSENT_ON_GROUND) {
                assertTrue(!letnevTokens.contains(token), token + " must be absent on ground: " + letnevTokens);
                assertTrue(!yinTokens.contains(token), token + " must be absent on ground: " + yinTokens);
            }
        }
    }

    @Test
    void groundModifierGateAdmitsExactlyTheGroundScopes() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        record Shape(String scope, boolean opponentTargeted, String type, CombatRollType ability, boolean admitted) {}
        List<Shape> shapes = List.of(
                new Shape("", false, "DIE_MOD", CombatRollType.combatround, true),
                new Shape("all", false, "DIE_MOD", CombatRollType.combatround, true),
                new Shape("_groundforce_", false, "DIE_MOD", CombatRollType.combatround, true),
                new Shape("gf", false, "DIE_MOD", CombatRollType.combatround, true),
                new Shape("mf", false, "DIE_MOD", CombatRollType.combatround, true),
                new Shape("ff", false, "DIE_MOD", CombatRollType.combatround, false),
                new Shape("", true, "DIE_MOD", CombatRollType.combatround, false),
                new Shape("", false, "bonus_hits", CombatRollType.combatround, false),
                new Shape("", false, "DIE_MOD", CombatRollType.AFB, false));

        List<CombatModifierModel> universe = new ArrayList<>();
        List<String> grantedTechs = grantReadyTechs(sol, shapes.size());
        for (int i = 0; i < shapes.size(); i++) {
            Shape shape = shapes.get(i);
            universe.add(synthetic(
                    "test_ground_gate_" + i,
                    shape.type(),
                    shape.opponentTargeted(),
                    shape.scope(),
                    shape.ability(),
                    grantedTechs.get(i)));
        }

        List<String> offered = tokens(WhatIfToggles.availableToggles(
                harness.game, tile, sol, CombatScope.groundAttacker(true, wellon), universe));

        for (int i = 0; i < shapes.size(); i++) {
            Shape shape = shapes.get(i);
            assertEquals(
                    shape.admitted(),
                    offered.contains("t." + grantedTechs.get(i)),
                    "scope " + shape + " admission mismatch: " + offered);
        }
    }

    @Test
    void realDataFighterScopedSourcesAreExcludedFromGround() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        sol.setActionCard("f_prototype");
        sol.setPromissoryNote("tekklar");
        sol.setActionCard("bunker");
        assertTrue(sol.getPlayableActionCards().contains("f_prototype"), "test premise");

        List<String> offered = tokens(
                WhatIfToggles.availableToggles(harness.game, tile, sol, CombatScope.groundAttacker(true, wellon)));

        assertTrue(offered.contains("p.tekklar"), "the _groundforce_ Tekklar note is a ground toggle: " + offered);
        assertTrue(
                !offered.contains("a.f_prototype"),
                "Fighter Prototype's ff scope is space-facing — the documented Naalu-committed-fighters divergence");
        assertTrue(!offered.contains("a.bunker"), "opponent-targeted bombardment mods are never own toggles");
    }

    @Test
    void fireTeamCarriesTheLiveCountButAlwaysOneReroll() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatScope scope = CombatScope.groundAttacker(true, wellon);

        assertTrue(
                findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, scope), "e.ft")
                        .isEmpty(),
                "no held copy, no option");

        sol.setActionCard("fire_team");
        ToggleOption option = findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, scope), "e.ft")
                .orElseThrow();
        assertEquals("Fire Team ×1", option.label(), "the count-carrying label pattern");
        assertEquals(
                new Contribution.Effect(new SimEffect.SelfReroll(1)),
                option.contribution(),
                "one Fire Team play covers one round of rerolls; the count never scales the effect");

        sol.removeActionCard(sol.getActionCards().get("fire_team"));
        assertTrue(findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, scope), "e.ft")
                .isEmpty());
    }

    @Test
    void blitzAndDisableResolveIntoMapperInvasionOptions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        sol.setActionCard("blitz");
        sol.setActionCard("disable");
        sol.setActionCard("fire_team");
        CombatScope invader = CombatScope.groundAttacker(true, wellon);

        Resolution resolution =
                WhatIfToggles.resolve(harness.game, tile, sol, invader, List.of("e.blitz", "e.disable", "e.ft"));

        assertEquals(List.of("e.blitz", "e.disable", "e.ft"), tokens(resolution.applied()));
        assertEquals(
                new CombatSimStateMapper.InvasionOptions(true, true),
                resolution.invasionOptions(),
                "both flags set for the mapInvasion call");
        assertEquals(
                List.of(new SimEffect.SelfReroll(1)),
                resolution.hypotheticals().effects(),
                "invasion flags never enter the side hypotheticals");
        assertTrue(resolution.hypotheticals().mods().isEmpty());
        assertEquals(SustainPolicy.RISK_DIRECT_HIT, resolution.hypotheticals().sustainPolicy());

        Resolution blitzOnly = WhatIfToggles.resolve(harness.game, tile, sol, invader, List.of("e.blitz"));
        assertEquals(new CombatSimStateMapper.InvasionOptions(false, true), blitzOnly.invasionOptions());

        // Gates: the invader-openered surface is the only home of either flag.
        assertTrue(findByToken(
                        WhatIfToggles.availableToggles(
                                harness.game, tile, sol, CombatScope.groundDefender(true, wellon)),
                        "e.blitz")
                .isEmpty());
        assertTrue(findByToken(
                        WhatIfToggles.availableToggles(
                                harness.game, tile, sol, CombatScope.groundAttacker(false, wellon)),
                        "e.disable")
                .isEmpty());
    }

    @Test
    void spaceResolutionsCarryNoInvasionOptions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, sol, UnitType.Cruiser, 1);
        sol.setActionCard("blitz");
        sol.setActionCard("mb1");

        Resolution resolution = WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("a.mb1", "e.blitz"));

        assertEquals(CombatSimStateMapper.InvasionOptions.NONE, resolution.invasionOptions());
        assertEquals(List.of("a.mb1"), tokens(resolution.applied()));
        assertEquals(List.of("Blitz"), resolution.droppedLabels(), "a ground token on space drops with its label");
    }

    @Test
    void maneuveringJetsIsTheInvadersFixedSingleCancel() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        sol.setActionCard("mjets1");
        sol.setActionCard("mjets2");

        ToggleOption option = findByToken(
                        WhatIfToggles.availableToggles(
                                harness.game, tile, sol, CombatScope.groundAttacker(true, wellon)),
                        "e.mjets")
                .orElseThrow();

        assertEquals("Maneuvering Jets", option.label(), "flat label — the cancel never scales with copies");
        assertEquals(
                new Contribution.Effect(new SimEffect.VolleyHitCancel(1, SimPhase.SPACE_CANNON_DEFENSE)),
                option.contribution());
        assertTrue(
                findByToken(
                                WhatIfToggles.availableToggles(
                                        harness.game, tile, sol, CombatScope.groundDefender(true, wellon)),
                                "e.mjets")
                        .isEmpty(),
                "Space Cannon Defense targets the lander — the defender has nothing to cancel");
        assertTrue(
                findByToken(
                                WhatIfToggles.availableToggles(
                                        harness.game, tile, sol, CombatScope.groundAttacker(false, wellon)),
                                "e.mjets")
                        .isEmpty(),
                "no simulated Space Cannon Defense volley, no cancel to offer");
    }

    @Test
    void proximaDerivesItsBudgetFromTheDefendersGalvanizedUnits() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        CombatScope defender = CombatScope.groundDefender(true, wellon);
        CombatTestHarness.add(tile, "wellon", mentak, UnitType.Infantry, 3);

        assertTrue(
                findByToken(WhatIfToggles.availableToggles(harness.game, tile, mentak, defender), "e.proxima")
                        .isEmpty(),
                "no Proxima tech, no option");

        mentak.addTech("proxima");
        assertTrue(
                findByToken(WhatIfToggles.availableToggles(harness.game, tile, mentak, defender), "e.proxima")
                        .isEmpty(),
                "the base tech cancels one hit per galvanized unit — zero galvanized, no option");

        wellon.addGalvanizedUnit(Units.getUnitKey(UnitType.Infantry, mentak.getColorID()), 2);
        ToggleOption base = findByToken(
                        WhatIfToggles.availableToggles(harness.game, tile, mentak, defender), "e.proxima")
                .orElseThrow();
        assertEquals(Mapper.getTech("proxima").getName(), base.label());
        assertEquals(
                new Contribution.Effect(new SimEffect.VolleyHitCancel(2, SimPhase.BOMBARDMENT)),
                base.contribution(),
                "the PRINTED rule: one cancel per DEFENDING galvanized unit on the planet "
                        + "(the bot counts the attacker's — documented divergence)");

        // The live re-derivation: losing the galvanized units drops a stale selection outright.
        wellon.removeGalvanizedUnit(Units.getUnitKey(UnitType.Infantry, mentak.getColorID()), 2);
        Resolution stale = WhatIfToggles.resolve(harness.game, tile, mentak, defender, List.of("e.proxima"));
        assertTrue(stale.applied().isEmpty());
        assertEquals(List.of(Mapper.getTech("proxima").getName()), stale.droppedLabels());

        // The twilights-fall variant cancels a flat 1, galvanized or not, and wins over base.
        mentak.addTech("tf-proxima");
        ToggleOption tf = findByToken(WhatIfToggles.availableToggles(harness.game, tile, mentak, defender), "e.proxima")
                .orElseThrow();
        assertEquals(
                new Contribution.Effect(new SimEffect.VolleyHitCancel(1, SimPhase.BOMBARDMENT)), tf.contribution());

        // Side and surface gates: never for the invader, never without the Bombardment volley.
        wellon.addGalvanizedUnit(Units.getUnitKey(UnitType.Infantry, mentak.getColorID()), 2);
        assertTrue(findByToken(
                        WhatIfToggles.availableToggles(
                                harness.game, tile, mentak, CombatScope.groundAttacker(true, wellon)),
                        "e.proxima")
                .isEmpty());
        assertTrue(findByToken(
                        WhatIfToggles.availableToggles(
                                harness.game, tile, mentak, CombatScope.groundDefender(false, wellon)),
                        "e.proxima")
                .isEmpty());
    }

    @Test
    void emergencyRepairsAndTitansAgentCarryToGroundWithGroundWording() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        titans.setActionCard("emergency");
        CombatScope scope = CombatScope.groundAttacker(false, wellon);

        List<ToggleOption> options = WhatIfToggles.availableToggles(harness.game, tile, titans, scope);

        ToggleOption repairs = findByToken(options, "e.er").orElseThrow();
        assertEquals(
                "Repairs all your damaged units at the first moment any are damaged (Action Card)",
                repairs.description(),
                "mechs sustain — the ground wording says units, not ships");
        assertEquals(new Contribution.Effect(new SimEffect.EmergencyRepairs()), repairs.contribution());
        ToggleOption agent = findByToken(options, "e.ta").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.HitCancel(1)), agent.contribution());
    }

    @Test
    void spaceEnumerationIsByteIdenticalThroughTheScopeParameter() {
        CombatTestHarness harness = new CombatTestHarness();
        Player letnev = harness.player("letnev");
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, letnev, UnitType.Cruiser, 1);
        letnev.setTg(5);
        letnev.setActionCard("dh1");
        letnev.setActionCard("sh1");
        letnev.setActionCard("emergency");
        letnev.setActionCard("mb1");
        letnev.addTech("gls");
        letnev.addTech("ic");
        List<String> selection = List.of("a.mb1", "e.dh", "g", "e.norisk", "junk");

        for (boolean openersIncluded : List.of(true, false)) {
            assertEquals(
                    WhatIfToggles.availableToggles(harness.game, tile, letnev, openersIncluded),
                    WhatIfToggles.availableToggles(harness.game, tile, letnev, CombatScope.space(openersIncluded)),
                    "the boolean signature and the space scope must enumerate identically");
            assertEquals(
                    WhatIfToggles.resolve(harness.game, tile, letnev, openersIncluded, selection),
                    WhatIfToggles.resolve(harness.game, tile, letnev, CombatScope.space(openersIncluded), selection),
                    "and resolve identically");
        }
    }

    /**
     * The ground cap arithmetic pin: with the full invader bespoke set gated on (6 options) a
     * synthetic 30-modifier universe truncates to 25 − 6 = 19 modifier options, and no bespoke
     * option is ever the one dropped.
     */
    @Test
    void groundBespokeOptionsSurviveAThirtyModifierUniverse() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Tile tile = harness.tile("19");
        Planet wellon = planet(tile);
        titans.setActionCard("fire_team");
        titans.setActionCard("blitz");
        titans.setActionCard("disable");
        titans.setActionCard("mjets1");
        titans.setActionCard("emergency");
        List<CombatModifierModel> universe = new ArrayList<>();
        List<String> grantedTechs = grantReadyTechs(titans, 30);
        for (int i = 0; i < grantedTechs.size(); i++) {
            universe.add(synthetic(
                    "test_ground_cap_" + i, "DIE_MOD", false, "", CombatRollType.combatround, grantedTechs.get(i)));
        }

        List<ToggleOption> options = WhatIfToggles.availableTogglesWithBespoke(
                harness.game, tile, titans, CombatScope.groundAttacker(true, wellon), universe);

        assertEquals(25, options.size(), "capped at a Discord select menu's 25 entries");
        assertEquals(
                List.of("e.blitz", "e.disable", "e.er", "e.ft", "e.mjets", "e.ta"),
                tokens(options.subList(19, 25)),
                "the full invader bespoke set appends after the capped modifier block, sorted by token");
        List<ToggleOption> modifierHead = options.subList(0, 19);
        List<ToggleOption> sorted = new ArrayList<>(modifierHead);
        sorted.sort(java.util.Comparator.comparing(ToggleOption::label).thenComparing(ToggleOption::token));
        assertEquals(sorted, modifierHead, "the modifier block is the sorted head of the universe");
    }

    private static Planet planet(Tile tile) {
        return (Planet) tile.getUnitHolders().get("wellon");
    }

    private static List<String> tokens(List<ToggleOption> options) {
        return options.stream().map(ToggleOption::token).toList();
    }

    private static Optional<ToggleOption> findByToken(List<ToggleOption> options, String token) {
        return options.stream().filter(option -> token.equals(option.token())).findFirst();
    }

    /**
     * Grants {@code count} researchable techs to the player and returns their aliases — the
     * milestone-7 cap-test pattern. Techs that would flip a bespoke gate stay out.
     */
    private static List<String> grantReadyTechs(Player player, int count) {
        List<String> granted = new ArrayList<>();
        for (String techAlias : new TreeMap<>(Mapper.getTechs()).keySet()) {
            if (granted.size() >= count) break;
            if ("ic".equals(techAlias)
                    || "gls".equals(techAlias)
                    || "proxima".equals(techAlias)
                    || techAlias.startsWith("tf-")) {
                continue;
            }
            TechnologyModel tech = Mapper.getTech(techAlias);
            if (tech == null || tech.getName() == null) continue;
            player.addTech(techAlias);
            if (!player.hasTechReady(techAlias)) continue;
            granted.add(techAlias);
        }
        assertEquals(count, granted.size(), "test premise: " + count + " offerable synthetic sources");
        return granted;
    }

    private static CombatModifierModel synthetic(
            String alias,
            String type,
            boolean opponentTargeted,
            String scope,
            CombatRollType ability,
            String techAlias) {
        CombatModifierModel modifier = new CombatModifierModel();
        modifier.setAlias(alias);
        modifier.setType(type);
        modifier.setValue(1);
        modifier.setPersistenceType(Constants.MOD_TEMP_ONE_COMBAT);
        modifier.setForCombatAbility(ability);
        modifier.setScope(scope);
        modifier.setApplyToOpponent(opponentTargeted);
        CombatModifierRelatedModel related = new CombatModifierRelatedModel();
        related.setType(Constants.TECH);
        related.setAlias(techAlias);
        modifier.setRelated(List.of(related));
        return modifier;
    }
}
