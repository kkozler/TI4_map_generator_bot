package ti4.service.combat.odds.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.Mapper;
import ti4.model.TechnologyModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.odds.whatif.WhatIfToggles.Resolution;
import ti4.service.combat.odds.whatif.WhatIfToggles.ToggleOption;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-6 toggle enumeration. Harness players come fully kitted
 * and may already hold toggleable resources, so assertions are membership-relative — an option
 * appears after granting its source and disappears after removing it — never about the exact
 * whole option set.
 */
class WhatIfTogglesTest extends BaseTi4Test {

    @Test
    void heldActionCardTogglesOnAndOffWithTheCard() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);

        assertTrue(findByToken(toggles(harness, tile, sol), "a.mb1").isEmpty(), "not held yet");

        sol.setActionCard("mb1");
        Optional<ToggleOption> option = findByToken(toggles(harness, tile, sol), "a.mb1");
        assertTrue(option.isPresent(), "held Morale Boost must be offered");
        assertEquals("Morale Boost", option.orElseThrow().label());
        assertEquals(
                "+1 to all your combat rolls, first round only",
                option.orElseThrow().description());
        assertEquals(WhatIfToggles.ToggleKind.ACTION_CARD, option.orElseThrow().kind());
        assertEquals(
                "plus1_1round_all", option.orElseThrow().mod().getModifier().getAlias());

        sol.removeActionCard(sol.getActionCards().get("mb1"));
        assertTrue(findByToken(toggles(harness, tile, sol), "a.mb1").isEmpty(), "played copies are not offered");
    }

    @Test
    void sameNamedActionCardCopiesCollapseToOneOption() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        sol.setActionCard("mb2");

        List<ToggleOption> moraleBoosts = toggles(harness, tile, sol).stream()
                .filter(option -> "Morale Boost".equals(option.label()))
                .toList();

        assertEquals(1, moraleBoosts.size(), "two copies are one legal play, so one option");
        assertEquals("a.mb1", moraleBoosts.getFirst().token(), "the first held alias in data order wins");
    }

    @Test
    void superchargeAndMoraleBoostAreTwoStackableOptions() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        sol.addTech("sc");

        List<ToggleOption> options = toggles(harness, tile, sol);

        ToggleOption moraleBoost = findByToken(options, "a.mb1").orElseThrow();
        ToggleOption supercharge = findByToken(options, "t.sc").orElseThrow();
        assertEquals("Supercharge", supercharge.label());
        assertEquals("+1 to all your combat rolls, first round only", supercharge.description());
        assertEquals(WhatIfToggles.ToggleKind.TECHNOLOGY, supercharge.kind());
        assertEquals(
                moraleBoost.mod().getModifier().getAlias(),
                supercharge.mod().getModifier().getAlias(),
                "same modifier, two sources — they stack like the real declarations");
    }

    @Test
    void fighterScopedSourcesAreOfferedCompositionIndependently() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        // No fighters anywhere: offering stays composition-independent by design.
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("f_prototype");
        sol.setPromissoryNote("dspnkjal");

        List<ToggleOption> options = toggles(harness, tile, sol);

        assertEquals(
                "+2 to your fighters' rolls, first round only",
                findByToken(options, "a.f_prototype").orElseThrow().description());
        ToggleOption vassalage = findByToken(options, "p.dspnkjal").orElseThrow();
        assertEquals("Vassalage", vassalage.label());
        assertEquals("+1 to your fighters' rolls, whole combat", vassalage.description());
        assertEquals(WhatIfToggles.ToggleKind.PROMISSORY_NOTE, vassalage.kind());
    }

    @Test
    void unlockedLeaderSourceTogglesOnAndOffWithTheLeader() {
        CombatTestHarness harness = new CombatTestHarness();
        Player vaylerian = harness.player("vaylerian");
        Tile tile = battleTile(harness, vaylerian);

        ToggleOption hero = findByToken(toggles(harness, tile, vaylerian), "l.vaylerianhero")
                .orElseThrow();
        assertEquals(Mapper.getLeader("vaylerianhero").getName(), hero.label());
        assertEquals("+1 to all your combat rolls, whole combat", hero.description());
        assertEquals(WhatIfToggles.ToggleKind.LEADER, hero.kind());

        vaylerian.removeLeader("vaylerianhero");
        assertTrue(findByToken(toggles(harness, tile, vaylerian), "l.vaylerianhero")
                .isEmpty());
    }

    @Test
    void declaredActionCardExcludesItsSameNamedCopies() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        sol.setActionCard("mb2");
        assertFalse(
                findByToken(toggles(harness, tile, sol), "a.mb1").isEmpty(), "test premise: offered before declaring");

        sol.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns()));

        List<ToggleOption> options = toggles(harness, tile, sol);
        assertTrue(
                options.stream().noneMatch(option -> "Morale Boost".equals(option.label())),
                "playing a second same-named copy beside the declared one is illegal, so mb2 is not offered");
    }

    @Test
    void superchargeStaysOfferedBesideADeclaredMoraleBoost() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.addTech("sc");
        sol.setActionCard("mb2");
        sol.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", sol.getNumberOfTurns()));

        List<ToggleOption> options = toggles(harness, tile, sol);

        assertTrue(
                findByToken(options, "t.sc").isPresent(),
                "\"I declared Morale Boost — what if I also Supercharge?\" legally stacks to +2");
        assertTrue(
                options.stream().noneMatch(option -> "Morale Boost".equals(option.label())),
                "only the same-named second copy is excluded by the declaration");
    }

    @Test
    void moraleBoostStaysOfferedBesideADeclaredSupercharge() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        // Declare Supercharge the way the real flow does: exhaust the tech, add its temp mod.
        sol.addTech("sc");
        sol.exhaustTech("sc");
        sol.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.TECH, "sc", sol.getNumberOfTurns()));

        List<ToggleOption> options = toggles(harness, tile, sol);

        assertTrue(
                findByToken(options, "a.mb1").isPresent(),
                "the held Morale Boost legally stacks on the declared Supercharge");
        assertTrue(findByToken(options, "t.sc").isEmpty(), "the exhausted tech is gated by hasTechReady alone");
    }

    @Test
    void groundAndOpponentTargetedDataModifiersAreNeverOffered() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setPromissoryNote("tekklar");
        sol.setActionCard("bunker");
        assertTrue(sol.hasPlayablePromissoryInHand("tekklar"), "test premise");
        assertTrue(sol.getPlayableActionCards().contains("bunker"), "test premise");

        List<ToggleOption> options = toggles(harness, tile, sol);

        assertTrue(options.stream().noneMatch(option -> "p.tekklar".equals(option.token())), "ground scope waits");
        assertTrue(
                options.stream().noneMatch(option -> "a.bunker".equals(option.token())),
                "bombardment-scoped opponent mods are not space-combat toggles");
    }

    @Test
    void syntheticHomebrewShapesAreFilteredByTheGate() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        CombatModifierModel control = synthetic("test_control", "DIE_MOD", false, "", CombatRollType.combatround);
        CombatModifierModel wrongType = synthetic("test_bonus", "bonus_hits", false, "", CombatRollType.combatround);
        CombatModifierModel opponentTargeted =
                synthetic("test_opponent", "DIE_MOD", true, "", CombatRollType.combatround);
        CombatModifierModel groundScoped =
                synthetic("test_ground", "DIE_MOD", false, "_groundforce_", CombatRollType.combatround);
        CombatModifierModel gfScoped = synthetic("test_gf", "DIE_MOD", false, "gf", CombatRollType.combatround);
        CombatModifierModel openerAbility = synthetic("test_afb", "DIE_MOD", false, "", CombatRollType.AFB);

        List<ToggleOption> options = WhatIfToggles.availableToggles(
                harness.game,
                tile,
                sol,
                true,
                List.of(control, wrongType, opponentTargeted, groundScoped, gfScoped, openerAbility));

        assertEquals(1, options.size(), "only the control shape passes the gate: " + options);
        assertEquals("a.mb1", options.getFirst().token());
        assertEquals("test_control", options.getFirst().mod().getModifier().getAlias());
    }

    @Test
    void gravitonRequiresEachOfItsFourGates() {
        assertTrue(gravitonOffered(true, harness -> {}), "test premise: gates pass on a plain setup");
        assertFalse(gravitonOffered(false, harness -> {}), "no openers, no Graviton toggle");
        assertFalse(gravitonOffered(true, harness -> harness.requester.exhaustTech("gls")), "tech must be ready");
        assertFalse(
                gravitonOffered(
                        true,
                        harness -> harness.harness.game.setStoredValue(
                                harness.requester.getFaction() + "graviton", "true")),
                "an already-declared Graviton is in the baseline");
        assertFalse(
                gravitonOffered(true, harness -> harness.requester.addOwnedUnitByID("tf-justicerrail")),
                "the Justicer Rail applies the reorder without declaring");
    }

    @Test
    void gravitonOptionCarriesNoModifierAndSortsLast() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.addTech("gls");
        sol.setActionCard("mb1");

        List<ToggleOption> options = toggles(harness, tile, sol);

        ToggleOption graviton = options.getLast();
        assertEquals("g", graviton.token());
        assertEquals("Graviton Laser System", graviton.label());
        assertEquals("Your Space Cannon hits must be assigned to non-fighter ships first", graviton.description());
        assertNull(graviton.mod(), "the Graviton toggle sets the flag, not a flat modifier");
        for (ToggleOption option : options) {
            assertTrue(option.label().length() <= 100, "select label cap: " + option.label());
            assertTrue(option.description().length() <= 100, "select description cap: " + option.description());
        }
    }

    @Test
    void resolveAppliesLiveTokensAndReportsTheRest() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        sol.addTech("sc");
        sol.addTech("gls");

        Resolution resolution = WhatIfToggles.resolve(
                harness.game, tile, sol, true, List.of("t.sc", "a.mb1", "g", "a.mb1", "junk", "p.tekklar"));

        assertEquals(
                List.of("t.sc", "a.mb1", "g"),
                resolution.applied().stream().map(ToggleOption::token).toList());
        assertEquals(2, resolution.hypotheticals().mods().size(), "Graviton carries no flat modifier");
        assertTrue(resolution.hypotheticals().gravitonDeclared());
        assertEquals(
                List.of("Morale Boost", "junk", "Tekklar Legion"),
                resolution.droppedLabels(),
                "duplicate, malformed, and not-in-universe tokens are dropped but reported");
    }

    @Test
    void resolveDropsStaleTokensAfterTheSourceIsGone() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.setActionCard("mb1");
        Resolution beforePlay = WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("a.mb1"));
        assertEquals(1, beforePlay.applied().size(), "test premise");

        sol.removeActionCard(sol.getActionCards().get("mb1"));
        Resolution afterPlay = WhatIfToggles.resolve(harness.game, tile, sol, true, List.of("a.mb1"));

        assertTrue(afterPlay.applied().isEmpty(), "a played card can never be simulated in");
        assertTrue(afterPlay.hypotheticals().mods().isEmpty());
        assertEquals(List.of("Morale Boost"), afterPlay.droppedLabels());
    }

    /**
     * The token codec is dot-delimited, so no source alias in the declarable temp-modifier data
     * (nor the Graviton tech alias) may contain a dot.
     */
    @Test
    void noDeclarableSourceAliasContainsADot() {
        List<String> aliases = new ArrayList<>();
        for (CombatModifierModel modifier : Mapper.getCombatModifiers().values()) {
            String persistence = modifier.getPersistenceType();
            boolean tempPersistence = Constants.MOD_TEMP_ONE_ROUND.equals(persistence)
                    || Constants.MOD_TEMP_ONE_COMBAT.equals(persistence)
                    || Constants.MOD_TEMP_ONE_TACTICAL_ACTION.equals(persistence);
            if (!tempPersistence) continue;
            for (CombatModifierRelatedModel related : modifier.getRelated()) {
                aliases.add(related.getAlias());
            }
        }
        aliases.add(WhatIfToggles.GRAVITON_TECH_ALIAS);

        assertFalse(aliases.isEmpty(), "test premise: the declarable universe is not empty");
        for (String alias : aliases) {
            assertFalse(alias.contains("."), "token codec breaks on dotted alias: " + alias);
        }
    }

    @Test
    void optionCountIsCappedAtTwentyFiveDeterministically() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        List<CombatModifierModel> universe = new ArrayList<>();
        List<String> techAliases = new ArrayList<>(new TreeMap<>(Mapper.getTechs()).keySet());
        int granted = 0;
        for (String techAlias : techAliases) {
            if (granted >= 30) break;
            TechnologyModel tech = Mapper.getTech(techAlias);
            if (tech == null || tech.getName() == null) continue;
            sol.addTech(techAlias);
            if (!sol.hasTechReady(techAlias)) continue;
            universe.add(syntheticForTech("test_cap_" + granted, techAlias));
            granted++;
        }
        assertEquals(30, granted, "test premise: 30 offerable synthetic sources");

        List<ToggleOption> first = WhatIfToggles.availableToggles(harness.game, tile, sol, true, universe);
        List<ToggleOption> second = WhatIfToggles.availableToggles(harness.game, tile, sol, true, universe);

        assertEquals(25, first.size(), "capped at a Discord select menu's 25 entries");
        assertEquals(first, second, "truncation must be deterministic");
        List<ToggleOption> sorted = new ArrayList<>(first);
        sorted.sort(java.util.Comparator.comparing(ToggleOption::label).thenComparing(ToggleOption::token));
        assertEquals(sorted, first, "the offered prefix is the sorted head of the universe");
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

    /** A plain-setup requester holding a ready Graviton Laser System, mutated by {@code adjust}. */
    private static boolean gravitonOffered(boolean openersIncluded, java.util.function.Consumer<GravitonSetup> adjust) {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Tile tile = battleTile(harness, sol);
        sol.addTech("gls");
        adjust.accept(new GravitonSetup(harness, sol));
        return findByToken(WhatIfToggles.availableToggles(harness.game, tile, sol, openersIncluded), "g")
                .isPresent();
    }

    private record GravitonSetup(CombatTestHarness harness, Player requester) {}

    private static CombatModifierModel synthetic(
            String alias, String type, boolean applyToOpponent, String scope, CombatRollType forAbility) {
        CombatModifierModel modifier = new CombatModifierModel();
        modifier.setAlias(alias);
        modifier.setType(type);
        modifier.setValue(1);
        modifier.setPersistenceType(Constants.MOD_TEMP_ONE_COMBAT);
        modifier.setForCombatAbility(forAbility);
        modifier.setScope(scope);
        modifier.setApplyToOpponent(applyToOpponent);
        CombatModifierRelatedModel related = new CombatModifierRelatedModel();
        related.setType(Constants.AC);
        related.setAlias("mb1");
        modifier.setRelated(List.of(related));
        return modifier;
    }

    private static CombatModifierModel syntheticForTech(String alias, String techAlias) {
        CombatModifierModel modifier = synthetic(alias, "DIE_MOD", false, "", CombatRollType.combatround);
        CombatModifierRelatedModel related = new CombatModifierRelatedModel();
        related.setType(Constants.TECH);
        related.setAlias(techAlias);
        modifier.setRelated(List.of(related));
        return modifier;
    }
}
