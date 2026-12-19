package ti4.service.combat.odds.whatif;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.CombatTempModHelper;
import ti4.helpers.Constants;
import ti4.helpers.Units.UnitType;
import ti4.service.combat.odds.whatif.WhatIfToggles.Contribution;
import ti4.service.combat.odds.whatif.WhatIfToggles.Resolution;
import ti4.service.combat.odds.whatif.WhatIfToggles.ToggleOption;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SustainPolicy;
import ti4.testUtils.BaseTi4Test;
import ti4.testUtils.CombatTestHarness;

/**
 * Deterministic tests for the milestone-7 opponent-assumption catalog: fixed membership with
 * public-state gates only, hand-independence enforced, max-wins count resolution, and the
 * {@code o.<id>[.n]} token codec. Assertions are membership-relative like the toggle suites.
 */
class OpponentAssumptionsTest extends BaseTi4Test {

    private static final List<String> ALWAYS_OFFERED =
            List.of("o.mb", "o.dh.1", "o.dh.2", "o.sh.1", "o.sh.2", "o.er", "o.norisk");

    @Test
    void alwaysOfferedAssumptionsAppearForAPlainOpponent() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);

        List<ToggleOption> options = assumptions(harness, tile, sol, mentak);

        for (String token : ALWAYS_OFFERED) {
            assertTrue(findByToken(options, token).isPresent(), token + " must always be offered: " + options);
        }
        for (String gated : List.of("o.ta", "o.mr", "o.dev")) {
            assertTrue(findByToken(options, gated).isEmpty(), gated + " needs public opponent state Mentak lacks");
        }
        assertEquals("o.norisk", options.getLast().token(), "the policy assumption closes the catalog");
    }

    @Test
    void labelsNameTheSubjectAndDescriptionsCarryTheProvenanceStamp() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, sol);
        letnev.setTg(4);

        List<ToggleOption> options = assumptions(harness, tile, sol, letnev);

        assertEquals(
                "They play Direct Hit ×2",
                findByToken(options, "o.dh.2").orElseThrow().label());
        assertEquals(
                "They won't risk Direct Hit",
                findByToken(options, "o.norisk").orElseThrow().label());
        for (ToggleOption option : options) {
            assertTrue(option.label().length() <= 100, "select label cap: " + option.label());
            assertTrue(option.description().length() <= 100, "select description cap: " + option.description());
            assertTrue(
                    option.description().endsWith("your assumption, not read from their hand"),
                    "every assumption is stamped with its provenance: " + option.description());
        }
    }

    @Test
    void publicGatesFlipWithOpponentStateOnly() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Player titans = harness.player("titans");
        Player yin = harness.player("yin");
        Tile tile = battleTile(harness, sol);

        letnev.setTg(5);
        ToggleOption munitions =
                findByToken(assumptions(harness, tile, sol, letnev), "o.mr").orElseThrow();
        assertEquals(
                new Contribution.Effect(new SimEffect.SelfReroll(2)),
                munitions.contribution(),
                "their 5 trade goods buy ⌊5/2⌋ = 2 rerolled rounds");
        letnev.setTg(1);
        assertTrue(findByToken(assumptions(harness, tile, sol, letnev), "o.mr").isEmpty());

        ToggleOption agent =
                findByToken(assumptions(harness, tile, sol, titans), "o.ta").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.HitCancel(1)), agent.contribution());
        titans.getLeaderByID("titansagent").orElseThrow().setExhausted(true);
        assertTrue(
                findByToken(assumptions(harness, tile, sol, titans), "o.ta").isEmpty(),
                "their agent's exhaustion is public state");

        ToggleOption devotion =
                findByToken(assumptions(harness, tile, sol, yin), "o.dev").orElseThrow();
        assertEquals(new Contribution.Effect(new SimEffect.Devotion()), devotion.contribution());
    }

    @Test
    void assumedMoraleBoostIsExcludedByADeclaredOne() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);

        ToggleOption assumed =
                findByToken(assumptions(harness, tile, sol, mentak), "o.mb").orElseThrow();
        assertEquals(
                "plus1_1round_all",
                assumed.mod().getModifier().getAlias(),
                "the assumption injects the same modifier the declared path attaches");

        mentak.addNewTempCombatMod(
                CombatTempModHelper.getPossibleTempModifier(Constants.AC, "mb1", mentak.getNumberOfTurns()));
        assertTrue(
                findByToken(assumptions(harness, tile, sol, mentak), "o.mb").isEmpty(),
                "a declared Morale Boost is in the baseline — assuming a second same-named play is illegal");
    }

    @Test
    void maxWinsWhenBothCountsOfAFamilyAreSelected() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);

        Resolution resolution = OpponentAssumptions.resolve(
                harness.game, tile, sol, mentak, true, List.of("o.dh.1", "o.dh.2", "o.sh.2", "o.sh.1"));

        assertEquals(
                List.of("o.dh.2", "o.sh.2"),
                resolution.applied().stream().map(ToggleOption::token).toList(),
                "the smaller count folds into the larger — subsumed, not dropped");
        assertEquals(
                List.of(new SimEffect.DirectHit(2), new SimEffect.ShieldsHolding(2)),
                resolution.hypotheticals().effects(),
                "one count-carrying effect per family — two entries would sum at the engine");
        assertTrue(resolution.droppedLabels().isEmpty());
    }

    @Test
    void resolutionBuildsTheOpponentSideHypotheticals() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);

        Resolution resolution = OpponentAssumptions.resolve(
                harness.game, tile, sol, mentak, true, List.of("o.mb", "o.dh.1", "o.norisk"));

        assertEquals(1, resolution.hypotheticals().mods().size());
        assertEquals(
                List.of(new SimEffect.DirectHit(1)), resolution.hypotheticals().effects());
        assertEquals(SustainPolicy.AVOID_DIRECT_HIT, resolution.hypotheticals().sustainPolicy());
        assertFalse(resolution.hypotheticals().gravitonDeclared(), "no Graviton assumption exists");
    }

    @Test
    void staleAndForgedAssumptionTokensAreDroppedWithReadableLabels() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);

        Resolution resolution = OpponentAssumptions.resolve(
                harness.game, tile, sol, mentak, true, List.of("o.mr", "o.zz", "junk", "o.er"));

        assertEquals(
                List.of("o.er"),
                resolution.applied().stream().map(ToggleOption::token).toList());
        assertEquals(
                List.of("They use Munitions Reserves", "o.zz", "junk"),
                resolution.droppedLabels(),
                "catalog tokens report their labels even when gated off; unknown tokens fall back raw");
    }

    /**
     * The zero-footprint promise, test-enforced: the catalog and a resolution are identical for
     * an opponent with an empty and a stuffed hand, and unchanged by the requester's own hand.
     */
    @Test
    void catalogAndResolutionAreHandIndependent() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player mentak = harness.player("mentak");
        Tile tile = battleTile(harness, sol);
        List<String> selection = List.of("o.mb", "o.dh.2", "o.norisk");

        List<ToggleOption> emptyHand = assumptions(harness, tile, sol, mentak);
        Resolution emptyHandResolution = OpponentAssumptions.resolve(harness.game, tile, sol, mentak, true, selection);

        for (String alias : List.of("mb1", "mb2", "dh1", "dh2", "dh3", "dh4", "sh1", "emergency")) {
            mentak.setActionCard(alias);
        }
        mentak.setPromissoryNote("war_funding");
        sol.setActionCard("dh1");
        sol.setActionCard("mb3");

        assertEquals(emptyHand, assumptions(harness, tile, sol, mentak), "hands must never move the catalog");
        assertEquals(
                emptyHandResolution,
                OpponentAssumptions.resolve(harness.game, tile, sol, mentak, true, selection),
                "hands must never move a resolution");
    }

    @Test
    void catalogIsIdenticalOnBothSurfaces() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, sol);
        letnev.setTg(3);

        assertEquals(
                OpponentAssumptions.availableAssumptions(harness.game, tile, sol, letnev, true),
                OpponentAssumptions.availableAssumptions(harness.game, tile, sol, letnev, false),
                "no assumption is start-of-combat family, so openers do not gate the catalog");
    }

    @Test
    void tokenCodecIsDottedAndSortsCanonically() {
        CombatTestHarness harness = new CombatTestHarness();
        Player sol = harness.player("sol");
        Player letnev = harness.player("letnev");
        Tile tile = battleTile(harness, sol);
        letnev.setTg(2);

        List<String> tokens = assumptions(harness, tile, sol, letnev).stream()
                .map(ToggleOption::token)
                .sorted()
                .toList();

        assertEquals(
                List.of("o.dh.1", "o.dh.2", "o.er", "o.mb", "o.mr", "o.norisk", "o.sh.1", "o.sh.2"),
                tokens,
                "the canonical (sorted) form the cards embed is stable");

        Resolution dotted = OpponentAssumptions.resolve(harness.game, tile, sol, letnev, true, List.of("o.dh.2"));
        assertEquals(
                List.of(new SimEffect.DirectHit(2)),
                dotted.hypotheticals().effects(),
                "the two-dot token round-trips through resolve");
    }

    /** A tile with the requester's cruiser on it — the battle system the assumptions are asked for. */
    private static Tile battleTile(CombatTestHarness harness, Player requester) {
        Tile tile = harness.tile("19");
        CombatTestHarness.add(tile, requester, UnitType.Cruiser, 1);
        return tile;
    }

    private static List<ToggleOption> assumptions(
            CombatTestHarness harness, Tile tile, Player requester, Player opponent) {
        return OpponentAssumptions.availableAssumptions(harness.game, tile, requester, opponent, true);
    }

    private static Optional<ToggleOption> findByToken(List<ToggleOption> options, String token) {
        return options.stream().filter(option -> token.equals(option.token())).findFirst();
    }
}
