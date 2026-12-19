package ti4.service.combat.odds.whatif;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.model.Mapper;
import ti4.model.ActionCardModel;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.LeaderModel;
import ti4.model.NamedCombatModifierModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SustainPolicy;

/**
 * The requester's fixed catalog of opponent assumptions (milestone 7 of
 * docs/combat-odds/DESIGN.md): "what if <b>they</b> have..." options targeting the opponent's
 * side of a simulated combat. Deliberately <b>never</b> derived from the opponent's hand — or
 * even its size — the catalog is requester-set speculation. Gates read only public opponent
 * state: faction abilities, trade goods, leader exhaustion, and declared temporary modifiers
 * (the real bot's public declarations). A resolution builds the opponent-side
 * {@link SimHypotheticals} that {@code SimSideInput.withHypotheticals} attaches; the same
 * {@link WhatIfToggles.Resolution} shape carries it, so surfaces handle both selects uniformly.
 *
 * <p>The SPACE catalog ({@link CombatScope#space}): always offered — {@code o.mb} (assumed Morale
 * Boost, excluded only when the opponent has <i>declared</i> one, milestone 6's same-name rule),
 * {@code o.dh.1}/{@code o.dh.2}, {@code o.sh.1}/{@code o.sh.2}, {@code o.er}, {@code o.norisk};
 * public-state-gated — {@code o.ta} (their Titans agent unlocked and ready), {@code o.mr} (their
 * {@code munitions} ability and 2+ trade goods), {@code o.dev} (their {@code devotion} ability).
 * Counts above 2 and self-triggered marginal cards (Reflective Shielding, Courageous to the End,
 * War Funding) are deliberately out — the model-scope disclaimer covers them.
 *
 * <p>The GROUND catalog (milestone 8): {@code o.mb} (same rule — Morale Boost's universal-scope
 * modifier applies to ground rounds, and its ONE_ROUND declared twin is visible to the same-name
 * read regardless of combat holder), {@code o.ft} (always — assumed Fire Team, their ground-dice
 * reroll), {@code o.er} (always — mechs sustain), {@code o.ta} (public gate, offered in ground
 * combats by the real bot too), and {@code o.bunker} on opener-including surfaces where the
 * <b>opponent defends</b> ({@code requesterAttacks}): the Bunker action card's data modifier
 * ({@code minus4_bombard}: opponent-targeted, {@code forCombatAbility == bombardment}), carried
 * on the opponent's side so the mapper's hypothetical-mod pipeline composes it into the
 * Bombardment volley threshold — verified to move the mapped numbers. Excluded with reasons:
 * {@code o.dh}/{@code o.sh}/{@code o.norisk} (Direct Hit and Shields Holding are space-combat
 * cards), {@code o.mr}/{@code o.dev} (space-combat mechanics), an assumed Tekklar note (pure
 * promissory speculation, the {@code o.wf} precedent), and Parley/Ghost Squad (decision-level
 * cards — disclaimer, not simulation). A Bunker the opponent already <i>declared</i> is not
 * excluded (the same-name read covers combat-round own-mods only); assuming it then dedups
 * against the declared baseline copy in the mapper — an exactly-equal arrow, never a double
 * apply.
 *
 * <p>Selecting both counts of a family is not an error: the larger count wins and the smaller
 * option folds into it (it is neither applied nor reported dropped — {@code ×2} subsumes
 * {@code ×1}).
 *
 * <p>Token codec: {@code o.<id>[.n]}, dot-delimited like every what-if token; canonical selection
 * form is the selected tokens sorted lexicographically.
 */
public final class OpponentAssumptions {

    /** Token prefix of every opponent-assumption option. */
    public static final String TOKEN_PREFIX = "o.";

    /** The opponent sustain-policy assumption's token. */
    public static final String NO_RISK_TOKEN = "o.norisk";

    /** The Morale Boost alias whose modifier the {@code o.mb} assumption injects. */
    private static final String MORALE_BOOST_ALIAS = "mb1";

    /** The Bunker alias whose opponent-targeted bombardment modifier {@code o.bunker} injects. */
    private static final String BUNKER_ALIAS = "bunker";

    private static final String TITANS_AGENT_ID = "titansagent";

    /** Every description ends with this provenance stamp — assumptions must be unmistakable. */
    static final String PROVENANCE_STAMP = " — your assumption, not read from their hand";

    private OpponentAssumptions() {}

    /** One catalog entry: token, count-free dropped label, public-state-and-scope gate, factory. */
    private record AssumptionProvider(
            String token, Supplier<String> droppedLabel, AssumptionGate gate, AssumptionFactory factory) {}

    @FunctionalInterface
    private interface AssumptionGate {
        boolean offered(Game game, Tile tile, Player opponent, CombatScope scope);
    }

    @FunctionalInterface
    private interface AssumptionFactory {
        WhatIfToggles.ToggleOption create(Game game, Tile tile, Player opponent, CombatScope scope);
    }

    private static final List<AssumptionProvider> CATALOG = List.of(
            moraleBoostProvider(),
            countedEffectProvider("o.dh", "Direct Hit", 1, "Destroys 1 of your ships that sustains"),
            countedEffectProvider("o.dh", "Direct Hit", 2, "Destroys up to 2 of your ships that sustain"),
            countedEffectProvider("o.sh", "Shields Holding", 1, "Cancels up to 2 hits you produce"),
            countedEffectProvider("o.sh", "Shields Holding", 2, "Cancels up to 4 hits you produce (2 per copy)"),
            fireTeamProvider(),
            emergencyRepairsProvider(),
            titansAgentProvider(),
            munitionsProvider(),
            devotionProvider(),
            bunkerProvider(),
            noRiskProvider());

    /**
     * The space catalog — {@link #availableAssumptions(Game, Tile, Player, Player, CombatScope)}
     * with the {@link CombatScope#space} scope, the milestone-7 signature every space caller
     * keeps. {@code openersIncluded} is accepted for signature symmetry with the own-side
     * toggles: no <i>space</i> assumption is start-of-combat-family, so both space surfaces offer
     * the same catalog.
     */
    public static List<WhatIfToggles.ToggleOption> availableAssumptions(
            Game game, Tile tile, Player requester, Player opponent, boolean openersIncluded) {
        return availableAssumptions(game, tile, requester, opponent, CombatScope.space(openersIncluded));
    }

    /**
     * The catalog for the combat {@code scope} names against {@code opponent}, in fixed display
     * order (the policy assumption last on space; Bunker last on openered ground). Identical for
     * an opponent with an empty and a full hand — and unchanged by anything in the requester's
     * hand — by construction; a test enforces it per scope. Read-only with respect to all game
     * state.
     */
    public static List<WhatIfToggles.ToggleOption> availableAssumptions(
            Game game, Tile tile, Player requester, Player opponent, CombatScope scope) {
        List<WhatIfToggles.ToggleOption> options = new ArrayList<>();
        for (AssumptionProvider provider : CATALOG) {
            if (provider.gate().offered(game, tile, opponent, scope)) {
                options.add(provider.factory().create(game, tile, opponent, scope));
            }
        }
        return List.copyOf(options);
    }

    /** Space-scope {@link #resolve(Game, Tile, Player, Player, CombatScope, Collection)}. */
    public static WhatIfToggles.Resolution resolve(
            Game game,
            Tile tile,
            Player requester,
            Player opponent,
            boolean openersIncluded,
            Collection<String> selectedTokens) {
        return resolve(game, tile, requester, opponent, CombatScope.space(openersIncluded), selectedTokens);
    }

    /**
     * Re-enumerates the catalog live and intersects {@code selectedTokens} with it — stale
     * (gated-off), duplicate, and forged tokens are dropped and reported, exactly like
     * {@link WhatIfToggles#resolve}. When both counts of a family are selected the max wins: the
     * smaller option folds into the larger (not applied, not dropped). The built
     * {@link SimHypotheticals} is the <b>opponent-side</b> what-if state; the caller attaches it
     * via the opponent's {@code SimSideInput.withHypotheticals}.
     */
    public static WhatIfToggles.Resolution resolve(
            Game game,
            Tile tile,
            Player requester,
            Player opponent,
            CombatScope scope,
            Collection<String> selectedTokens) {
        Map<String, WhatIfToggles.ToggleOption> byToken = new LinkedHashMap<>();
        for (WhatIfToggles.ToggleOption option : availableAssumptions(game, tile, requester, opponent, scope)) {
            byToken.putIfAbsent(option.token(), option);
        }
        List<WhatIfToggles.ToggleOption> applied = new ArrayList<>();
        Set<String> appliedTokens = new HashSet<>();
        List<String> droppedLabels = new ArrayList<>();
        for (String token : selectedTokens) {
            WhatIfToggles.ToggleOption option = token == null ? null : byToken.get(token);
            if (option == null || !appliedTokens.add(token)) {
                droppedLabels.add(droppedLabel(token));
                continue;
            }
            applied.add(option);
        }
        foldSubsumedCount(applied, appliedTokens, "o.dh");
        foldSubsumedCount(applied, appliedTokens, "o.sh");
        return new WhatIfToggles.Resolution(WhatIfToggles.hypotheticalsOf(applied), applied, droppedLabels);
    }

    /** Max wins: with both {@code <family>.1} and {@code <family>.2} applied, drop the {@code .1}. */
    private static void foldSubsumedCount(
            List<WhatIfToggles.ToggleOption> applied, Set<String> appliedTokens, String family) {
        if (appliedTokens.contains(family + ".1") && appliedTokens.contains(family + ".2")) {
            applied.removeIf(option -> (family + ".1").equals(option.token()));
        }
    }

    /**
     * The assumed Morale Boost — the same modifier-and-name pair a declared or own-toggled
     * Morale Boost carries, on the opponent's side. Excluded when the opponent has a
     * <i>declared</i> Morale Boost (its value is already in the baseline, and a second same-named
     * play would be illegal — milestone 6's name-level rule), or if the data no longer carries
     * the modifier.
     */
    private static AssumptionProvider moraleBoostProvider() {
        return new AssumptionProvider(
                "o.mb",
                () -> "They play " + moraleBoostName(),
                (game, tile, opponent, scope) -> WhatIfToggles.namedModifierForActionCard(MORALE_BOOST_ALIAS) != null
                        && !CombatSimStateMapper.declaredActionCardNames(opponent, tile)
                                .contains(moraleBoostName()),
                (game, tile, opponent, scope) -> {
                    NamedCombatModifierModel mod = WhatIfToggles.namedModifierForActionCard(MORALE_BOOST_ALIAS);
                    return option(
                            "o.mb",
                            "They play " + moraleBoostName(),
                            "+1 to all their combat rolls, first round",
                            new WhatIfToggles.Contribution.Mod(mod));
                });
    }

    /**
     * A space-only ungated count-carrying family option: {@code <token>.<n>} assumes {@code n}
     * copies. Direct Hit and Shields Holding are space-combat cards, so the ground catalog never
     * offers them.
     */
    private static AssumptionProvider countedEffectProvider(
            String familyToken, String cardName, int count, String description) {
        String token = familyToken + "." + count;
        String label = "They play " + cardName + " ×" + count;
        SimEffect effect =
                "o.dh".equals(familyToken) ? new SimEffect.DirectHit(count) : new SimEffect.ShieldsHolding(count);
        return new AssumptionProvider(
                token,
                () -> label,
                (game, tile, opponent, scope) -> !scope.isGround(),
                (game, tile, opponent, scope) ->
                        option(token, label, description, new WhatIfToggles.Contribution.Effect(effect)));
    }

    /** Assumed Fire Team, ground-only and ungated: one reroll of their missed ground dice. */
    private static AssumptionProvider fireTeamProvider() {
        return new AssumptionProvider(
                "o.ft",
                () -> "They play Fire Team",
                (game, tile, opponent, scope) -> scope.isGround(),
                (game, tile, opponent, scope) -> option(
                        "o.ft",
                        "They play Fire Team",
                        "Rerolls their missed ground combat dice once",
                        new WhatIfToggles.Contribution.Effect(new SimEffect.SelfReroll(1))));
    }

    /** Assumed Emergency Repairs, both combat kinds — the wording follows the scope (mechs sustain). */
    private static AssumptionProvider emergencyRepairsProvider() {
        return new AssumptionProvider(
                "o.er",
                () -> "They play Emergency Repairs",
                (game, tile, opponent, scope) -> true,
                (game, tile, opponent, scope) -> option(
                        "o.er",
                        "They play Emergency Repairs",
                        scope.isGround()
                                ? "Repairs all their damaged units once"
                                : "Repairs all their damaged ships once",
                        new WhatIfToggles.Contribution.Effect(new SimEffect.EmergencyRepairs())));
    }

    /** Their Titans agent: unlocked and unexhausted — leader state is public. Both combat kinds. */
    private static AssumptionProvider titansAgentProvider() {
        return new AssumptionProvider(
                "o.ta",
                () -> "They use " + titansAgentName(),
                (game, tile, opponent, scope) ->
                        opponent.hasLeaderUnlocked(TITANS_AGENT_ID) && opponent.hasUnexhaustedLeader(TITANS_AGENT_ID),
                (game, tile, opponent, scope) -> option(
                        "o.ta",
                        "They use " + titansAgentName(),
                        "Their agent cancels 1 hit you produce",
                        new WhatIfToggles.Contribution.Effect(new SimEffect.HitCancel(1))));
    }

    /**
     * Their Munitions Reserves: the {@code munitions} ability and 2+ trade goods, both public.
     * Space-only — the ability rerolls space-combat dice.
     */
    private static AssumptionProvider munitionsProvider() {
        return new AssumptionProvider(
                "o.mr",
                () -> "They use Munitions Reserves",
                (game, tile, opponent, scope) ->
                        !scope.isGround() && opponent.hasAbility("munitions") && opponent.getTg() >= 2,
                (game, tile, opponent, scope) -> option(
                        "o.mr",
                        "They use Munitions Reserves",
                        "Rerolls their missed dice, 2 trade goods per round",
                        new WhatIfToggles.Contribution.Effect(new SimEffect.SelfReroll(opponent.getTg() / 2))));
    }

    /** Their Devotion: the {@code devotion} faction ability, public. Space-only (ships die for it). */
    private static AssumptionProvider devotionProvider() {
        return new AssumptionProvider(
                "o.dev",
                () -> "They use Devotion",
                (game, tile, opponent, scope) -> !scope.isGround() && opponent.hasAbility("devotion"),
                (game, tile, opponent, scope) -> option(
                        "o.dev",
                        "They use Devotion",
                        "A cruiser or destroyer dies each round for 1 hit",
                        new WhatIfToggles.Contribution.Effect(new SimEffect.Devotion())));
    }

    /**
     * Assumed Bunker: ground scope, openers included (the Bombardment volley must be simulated
     * for the mod to matter), the opponent defending — and the data still carrying Bunker's
     * modifier. The injected mod is opponent-targeted with {@code forCombatAbility ==
     * bombardment}, which is exactly what the mapper's hypothetical-mod filters route into the
     * Bombardment (and Harrow — also bombardment rolls "during this invasion", per the card)
     * volley composition on the requester's side, and into nothing else.
     */
    private static AssumptionProvider bunkerProvider() {
        return new AssumptionProvider(
                "o.bunker",
                () -> "They play " + bunkerName(),
                (game, tile, opponent, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && scope.requesterAttacks()
                        && bunkerModifier() != null,
                (game, tile, opponent, scope) -> option(
                        "o.bunker",
                        "They play " + bunkerName(),
                        "-4 to each of your Bombardment rolls",
                        new WhatIfToggles.Contribution.Mod(bunkerModifier())));
    }

    /**
     * The opponent-side sustain-policy assumption — the counter-play pair of {@code e.dh}.
     * Space-only, like the Direct Hit it dodges.
     */
    private static AssumptionProvider noRiskProvider() {
        return new AssumptionProvider(
                NO_RISK_TOKEN,
                () -> "They won't risk Direct Hit",
                (game, tile, opponent, scope) -> !scope.isGround(),
                (game, tile, opponent, scope) -> option(
                        NO_RISK_TOKEN,
                        "They won't risk Direct Hit",
                        "Their vulnerable ships won't sustain vs your Direct Hit",
                        new WhatIfToggles.Contribution.Policy(SustainPolicy.AVOID_DIRECT_HIT)));
    }

    /**
     * Bunker's data modifier with the same related-name a declared play would attach: the
     * temp-persistence opponent-targeted bombardment {@code DIE_MOD} related to the {@code
     * bunker} action card ({@code minus4_bombard} in the shipped data). {@code null} if the data
     * no longer carries it — the gate then simply never offers {@code o.bunker}.
     */
    private static NamedCombatModifierModel bunkerModifier() {
        for (CombatModifierModel modifier : Mapper.getCombatModifiers().values()) {
            String persistence = modifier.getPersistenceType();
            boolean tempPersistence = Constants.MOD_TEMP_ONE_ROUND.equals(persistence)
                    || Constants.MOD_TEMP_ONE_COMBAT.equals(persistence)
                    || Constants.MOD_TEMP_ONE_TACTICAL_ACTION.equals(persistence);
            if (!tempPersistence
                    || !"DIE_MOD".equals(modifier.getType())
                    || !Boolean.TRUE.equals(modifier.getApplyToOpponent())
                    || modifier.getForCombatAbility() != CombatRollType.bombardment) {
                continue;
            }
            for (CombatModifierRelatedModel related : modifier.getRelated()) {
                if (Constants.AC.equals(related.getType()) && BUNKER_ALIAS.equals(related.getAlias())) {
                    return new NamedCombatModifierModel(modifier, Mapper.getRelatedName(BUNKER_ALIAS, Constants.AC));
                }
            }
        }
        return null;
    }

    private static String bunkerName() {
        ActionCardModel card = Mapper.isValidActionCard(BUNKER_ALIAS) ? Mapper.getActionCard(BUNKER_ALIAS) : null;
        return card == null ? "Bunker" : card.getName();
    }

    private static WhatIfToggles.ToggleOption option(
            String token, String label, String description, WhatIfToggles.Contribution contribution) {
        return new WhatIfToggles.ToggleOption(
                token, WhatIfToggles.clamp(label), WhatIfToggles.clamp(description + PROVENANCE_STAMP), contribution);
    }

    private static String moraleBoostName() {
        ActionCardModel card =
                Mapper.isValidActionCard(MORALE_BOOST_ALIAS) ? Mapper.getActionCard(MORALE_BOOST_ALIAS) : null;
        return card == null ? "Morale Boost" : card.getName();
    }

    private static String titansAgentName() {
        LeaderModel leader = Mapper.getLeader(TITANS_AGENT_ID);
        return leader == null ? "Titans Agent" : leader.getName();
    }

    /** Best-effort display label for a token that did not resolve; the raw token as last resort. */
    private static String droppedLabel(String token) {
        if (token == null || token.isBlank()) {
            return "(unknown)";
        }
        for (AssumptionProvider provider : CATALOG) {
            if (provider.token().equals(token)) {
                return WhatIfToggles.clamp(provider.droppedLabel().get());
            }
        }
        return token;
    }
}
