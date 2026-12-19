package ti4.service.combat.odds.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.TechnologyModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.odds.whatif.WhatIfToggles.Contribution;
import ti4.service.combat.odds.whatif.WhatIfToggles.Resolution;
import ti4.service.combat.odds.whatif.WhatIfToggles.ToggleOption;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SustainPolicy;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-7 own-effect toggles ({@code e.<id>}) and the provider
 * registry that carries them beside the milestone-6 modifier options (whose behavior
 * {@link WhatIfTogglesTest} pins unchanged). Harness players come fully kitted and may already
 * hold toggleable resources, so assertions are membership-relative — an option appears after
 * granting its source and disappears after removing it — never about the exact whole option set.
 */
class WhatIfEffectTogglesTest extends BaseTi4Test {

    @Test
    void directHitIsOneCountCarryingOptionAtTheLiveCopyCount() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "e.dh").isEmpty(), "no copies, no option");

        sol.setActionCard("dh1");
        sol.setActionCard("dh3");
        ToggleOption two = findByToken(toggles(harness, tile, sol), "e.dh").orElseThrow();
        assertEquals("Direct Hit ×2", two.label(), "the label carries the live copy count");
        assertEquals(new Contribution.Effect(new SimEffect.DirectHit(2)), two.contribution());

        sol.removeActionCard(sol.getActionCards().get("dh3"));
        ToggleOption one = findByToken(toggles(harness, tile, sol), "e.dh").orElseThrow();
        assertEquals("Direct Hit ×1", one.label());
        assertEquals(new Contribution.Effect(new SimEffect.DirectHit(1)), one.contribution());

        sol.removeActionCard(sol.getActionCards().get("dh1"));
        assertTrue(findByToken(toggles(harness, tile, sol), "e.dh").isEmpty(), "played copies are not offered");
    }

    @Test
    void shieldsHoldingIsOneCountCarryingOption() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("sh2");
        sol.setActionCard("sh4");

        ToggleOption option = findByToken(toggles(harness, tile, sol), "e.sh").orElseThrow();

        assertEquals("Shields Holding ×2", option.label());
        assertEquals(new Contribution.Effect(new SimEffect.ShieldsHolding(2)), option.contribution());
    }

    @Test
    void heldActionCardEffectTogglesFollowTheHand() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        record Family(String token, String alias, String label, SimEffect effect) {}
        List<Family> families = List.of(
                new Family("e.er", "emergency", "Emergency Repairs", new SimEffect.EmergencyRepairs()),
                new Family("e.rs", "reflective", "Reflective Shielding", new SimEffect.SustainRetaliation(2, 1, 0)),
                new Family("e.cte", "courageous", "Courageous to the End", new SimEffect.CourageousToTheEnd()));

        for (Family family : families) {
            assertTrue(
                    findByToken(toggles(harness, tile, sol), family.token()).isEmpty(),
                    family.token() + " must not be offered unheld");
            sol.setActionCard(family.alias());
            ToggleOption option =
                    findByToken(toggles(harness, tile, sol), family.token()).orElseThrow();
            assertEquals(family.label(), option.label());
            assertEquals(new Contribution.Effect(family.effect()), option.contribution());
            sol.removeActionCard(sol.getActionCards().get(family.alias()));
            assertTrue(findByToken(toggles(harness, tile, sol), family.token()).isEmpty());
        }
    }

    @Test
    void warFundingRequiresTheNoteInHandAndNotOwn() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "e.wf").isEmpty(), "not held yet");
        sol.setPromissoryNote("war_funding");
        ToggleOption option = findByToken(toggles(harness, tile, sol), "e.wf").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.WarFunding()), option.contribution());
        sol.removePromissoryNote("war_funding");
        assertTrue(findByToken(toggles(harness, tile, sol), "e.wf").isEmpty());

        // The harness skips the real faction setup's owned-notes seeding; seed it explicitly.
        letnev.setPromissoryNotesOwned(new java.util.HashSet<>(List.of("war_funding")));
        letnev.setPromissoryNote("war_funding");
        assertTrue(
                findByToken(toggles(harness, tile, letnev), "e.wf").isEmpty(),
                "a player can never play their own note — hasPlayablePromissoryInHand's rule");
    }

    @Test
    void munitionsReservesNeedsTheAbilityAndTwoTradeGoods() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, sol);

        sol.setTg(10);
        assertTrue(findByToken(toggles(harness, tile, sol), "e.mr").isEmpty(), "no munitions ability, no option");

        letnev.setTg(5);
        ToggleOption option =
                findByToken(toggles(harness, tile, letnev), "e.mr").orElseThrow();
        assertEquals("Munitions Reserves", option.label());
        assertEquals(
                new Contribution.Effect(new SimEffect.SelfReroll(2)),
                option.contribution(),
                "5 trade goods buy ⌊5/2⌋ = 2 rerolled rounds");

        letnev.setTg(1);
        assertTrue(
                findByToken(toggles(harness, tile, letnev), "e.mr").isEmpty(),
                "below 2 trade goods the real button refuses, and SelfReroll(0) must never be built");
    }

    @Test
    void munitionsReservesResolvesAtTheLiveTradeGoodSnapshot() {
        CombatTestHarness harness = new CombatTestHarness();
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, letnev);
        letnev.setTg(7);

        Resolution atSeven = WhatIfToggles.resolve(harness.game, tile, letnev, true, List.of("e.mr"));
        assertEquals(
                List.of(new SimEffect.SelfReroll(3)), atSeven.hypotheticals().effects());

        letnev.setTg(2);
        Resolution atTwo = WhatIfToggles.resolve(harness.game, tile, letnev, true, List.of("e.mr"));
        assertEquals(
                List.of(new SimEffect.SelfReroll(1)),
                atTwo.hypotheticals().effects(),
                "a trade-good change alone re-derives the count, it does not drop the token");
        assertTrue(atTwo.droppedLabels().isEmpty());

        letnev.setTg(1);
        Resolution atOne = WhatIfToggles.resolve(harness.game, tile, letnev, true, List.of("e.mr"));
        assertTrue(atOne.applied().isEmpty());
        assertEquals(List.of("Munitions Reserves"), atOne.droppedLabels());
    }

    @Test
    void impulseCoreNeedsTheTechAndTheOpenerSurface() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "e.ic").isEmpty(), "no tech, no option");
        sol.addTech("ic");
        ToggleOption option = findByToken(toggles(harness, tile, sol), "e.ic").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.ImpulseCore()), option.contribution());
        assertTrue(
                findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, false), "e.ic")
                        .isEmpty(),
                "start-of-combat family: meaningless on the combat-start surface, like Graviton");
    }

    @Test
    void devotionFollowsTheFactionAbility() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player yin = harness.player("yin");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "e.dev").isEmpty());
        ToggleOption option = findByToken(toggles(harness, tile, yin), "e.dev").orElseThrow();
        assertEquals("Devotion", option.label());
        assertEquals(new Contribution.Effect(new SimEffect.Devotion()), option.contribution());
    }

    @Test
    void titansAgentNeedsAnUnexhaustedUnlockedAgent() {
        CombatTestHarness harness = new CombatTestHarness();
        Player titans = harness.player("titans");
        Tile tile = battleTile(harness, titans);

        ToggleOption option =
                findByToken(toggles(harness, tile, titans), "e.ta").orElseThrow();
        assertEquals(Mapper.getLeader("titansagent").getName(), option.label());
        assertEquals(new Contribution.Effect(new SimEffect.HitCancel(1)), option.contribution());

        titans.getLeaderByID("titansagent").orElseThrow().setExhausted(true);
        assertTrue(findByToken(toggles(harness, tile, titans), "e.ta").isEmpty(), "an exhausted agent cannot be used");

        titans.getLeaderByID("titansagent").orElseThrow().setExhausted(false);
        titans.getLeaderByID("titansagent").orElseThrow().setLocked(true);
        assertTrue(findByToken(toggles(harness, tile, titans), "e.ta").isEmpty(), "a locked agent cannot be used");
    }

    @Test
    void noRiskIsAlwaysOfferedOnBothSurfacesAndFlipsThePolicy() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "e.norisk").isPresent());
        assertTrue(findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, false), "e.norisk")
                .isPresent());

        Resolution resolution = WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("e.norisk"));
        assertEquals(1, resolution.applied().size());
        assertEquals(SustainPolicy.AVOID_DIRECT_HIT, resolution.hypotheticals().sustainPolicy());
        assertTrue(resolution.hypotheticals().effects().isEmpty(), "the policy flip injects no effect");
        assertTrue(resolution.hypotheticals().mods().isEmpty());
        assertFalse(resolution.hypotheticals().gravitonDeclared());

        Resolution without = WhatIfToggles.resolve(harness.game, tile, sol, true, List.of());
        assertEquals(SustainPolicy.RISK_DIRECT_HIT, without.hypotheticals().sustainPolicy());
    }

    @Test
    void resolveCollectsModsEffectsAndPolicyIntoOneHypotheticals() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        sol.setActionCard("dh1");
        sol.addTech("gls");

        Resolution resolution =
                WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("a.mb1", "e.dh", "e.norisk", "g"));

        assertEquals(
                List.of("a.mb1", "e.dh", "e.norisk", "g"),
                resolution.applied().stream().map(ToggleOption::token).toList(),
                "selection order is preserved");
        assertEquals(1, resolution.hypotheticals().mods().size());
        assertEquals(
                List.of(new SimEffect.DirectHit(1)), resolution.hypotheticals().effects());
        assertEquals(SustainPolicy.AVOID_DIRECT_HIT, resolution.hypotheticals().sustainPolicy());
        assertTrue(resolution.hypotheticals().gravitonDeclared());
        assertTrue(resolution.droppedLabels().isEmpty());
    }

    @Test
    void staleAndForgedEffectTokensAreDroppedWithReadableLabels() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);

        Resolution resolution =
                WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("e.dh", "e.ta", "e.zzz", "e.norisk"));

        assertEquals(
                List.of("e.norisk"),
                resolution.applied().stream().map(ToggleOption::token).toList());
        assertEquals(
                List.of("Direct Hit", Mapper.getLeader("titansagent").getName(), "e.zzz"),
                resolution.droppedLabels(),
                "registry tokens report their count-free labels; unknown tokens fall back raw");
    }

    @Test
    void autoDetectedEffectsAreNeverOfferedAsToggles() {
        CombatTestHarness harness = new CombatTestHarness();
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, mentak);
        mentak.addTech("da");
        mentak.addTech("nes");
        mentak.addTech("asc");
        mentak.addTech("ds");
        assertTrue(mentak.hasAbility("ambush"), "test premise");

        List<ToggleOption> options = toggles(harness, tile, mentak);

        for (String autoName : List.of(
                "Duranium Armor", "Non-Euclidean Shielding", "Assault Cannon", "Dimensional Splicer", "Ambush")) {
            assertTrue(
                    options.stream().noneMatch(option -> option.label().contains(autoName)),
                    autoName + " is auto-modeled in the baseline, never a toggle: " + options);
        }
    }

    @Test
    void everyOfferedOptionRespectsTheSelectTextCaps() {
        CombatTestHarness harness = new CombatTestHarness();
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, letnev);
        letnev.setTg(9);
        letnev.setActionCard("dh1");
        letnev.setActionCard("dh2");
        letnev.setActionCard("sh1");
        letnev.setActionCard("emergency");
        letnev.setActionCard("reflective");
        letnev.setActionCard("courageous");
        letnev.addTech("ic");
        letnev.addTech("gls");

        List<ToggleOption> options = toggles(harness, tile, letnev);

        assertTrue(options.size() >= 8, "test premise: a rich universe, got " + options);
        for (ToggleOption option : options) {
            assertTrue(option.label().length() <= 100, "select label cap: " + option.label());
            assertTrue(option.description().length() <= 100, "select description cap: " + option.description());
        }
    }

    /**
     * The cap fix: modifier-derived options are truncated to {@code 25 - bespokeCount}
     * <b>before</b> the bespoke options append, so a synthetic 30-modifier universe can never
     * push a bespoke option (Direct Hit!) off the menu.
     */
    @Test
    void bespokeOptionsSurviveAThirtyModifierUniverse() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.addTech("gls");
        sol.setActionCard("dh1");
        List<CombatModifierModel> universe = new ArrayList<>();
        List<String> techAliases = new ArrayList<>(new TreeMap<>(Mapper.getTechs()).keySet());
        int granted = 0;
        for (String techAlias : techAliases) {
            if (granted >= 30) break;
            // Techs that would flip a bespoke gate stay out of the synthetic grant loop.
            if ("ic".equals(techAlias) || "gls".equals(techAlias) || techAlias.startsWith("tf-")) continue;
            TechnologyModel tech = Mapper.getTech(techAlias);
            if (tech == null || tech.getName() == null) continue;
            sol.addTech(techAlias);
            if (!sol.hasTechReady(techAlias)) continue;
            universe.add(syntheticForTech("test_cap_" + granted, techAlias));
            granted++;
        }
        assertEquals(30, granted, "test premise: 30 offerable synthetic sources");

        List<ToggleOption> options = WhatIfToggles.availableTogglesWithBespoke(harness.game, tile, sol, true, universe);

        assertEquals(25, options.size(), "capped at a Discord select menu's 25 entries");
        List<String> tokens = options.stream().map(ToggleOption::token).toList();
        assertTrue(tokens.contains("g"), "Graviton must survive the truncation: " + tokens);
        assertTrue(tokens.contains("e.dh"), "Direct Hit must survive the truncation: " + tokens);
        assertTrue(tokens.contains("e.norisk"), "the policy toggle must survive the truncation: " + tokens);
        List<ToggleOption> bespokeTail = options.subList(22, 25);
        assertEquals(
                List.of("e.dh", "e.norisk", "g"),
                bespokeTail.stream().map(ToggleOption::token).toList(),
                "bespoke options append after the capped modifier block, sorted by token, Graviton last");
        List<ToggleOption> modifierHead = options.subList(0, 22);
        List<ToggleOption> sorted = new ArrayList<>(modifierHead);
        sorted.sort(java.util.Comparator.comparing(ToggleOption::label).thenComparing(ToggleOption::token));
        assertEquals(sorted, modifierHead, "the modifier block is the sorted head of the universe");
    }

    /** A tile with the requester's cruiser on it — the battle system the toggles are asked for. */
    private static Tile battleTile(CombatTestHarness harness, Player requester) {
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, requester, UnitType.Cruiser, 1);
        return tile;
    }

    private static List<ToggleOption> toggles(CombatTestHarness harness, Tile tile, Player requester) {
        return WhatIfToggles.availableToggles(harness.game, tile, requester, true);
    }

    private static Optional<ToggleOption> findByToken(List<ToggleOption> options, String token) {
        return options.stream().filter(option -> token.equals(option.token())).findFirst();
    }

    private static CombatModifierModel syntheticForTech(String alias, String techAlias) {
        CombatModifierModel modifier = new CombatModifierModel();
        modifier.setAlias(alias);
        modifier.setType("DIE_MOD");
        modifier.setValue(1);
        modifier.setPersistenceType(Constants.MOD_TEMP_ONE_COMBAT);
        modifier.setForCombatAbility(CombatRollType.combatround);
        modifier.setScope("");
        modifier.setApplyToOpponent(false);
        CombatModifierRelatedModel related = new CombatModifierRelatedModel();
        related.setType(Constants.TECH);
        related.setAlias(techAlias);
        modifier.setRelated(List.of(related));
        return modifier;
    }
}
