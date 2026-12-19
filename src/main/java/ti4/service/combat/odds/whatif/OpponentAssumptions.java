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
import ti4.model.ActionCardModel;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.LeaderModel;
import ti4.model.Mapper;
import ti4.model.NamedCombatModifierModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SustainPolicy;

public final class OpponentAssumptions {
    public static final String TOKEN_PREFIX = "o.";

    public static final String NO_RISK_TOKEN = "o.norisk";

    private static final String MORALE_BOOST_ALIAS = "mb1";

    private static final String BUNKER_ALIAS = "bunker";

    private static final String TITANS_AGENT_ID = "titansagent";

    static final String PROVENANCE_STAMP = " — your assumption, not read from their hand";

    private OpponentAssumptions() {}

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

    public static List<WhatIfToggles.ToggleOption> availableAssumptions(
            Game game, Tile tile, Player requester, Player opponent, boolean openersIncluded) {
        return availableAssumptions(game, tile, requester, opponent, CombatScope.space(openersIncluded));
    }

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

    public static WhatIfToggles.Resolution resolve(
            Game game,
            Tile tile,
            Player requester,
            Player opponent,
            boolean openersIncluded,
            Collection<String> selectedTokens) {
        return resolve(game, tile, requester, opponent, CombatScope.space(openersIncluded), selectedTokens);
    }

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

    private static void foldSubsumedCount(
            List<WhatIfToggles.ToggleOption> applied, Set<String> appliedTokens, String family) {
        if (appliedTokens.contains(family + ".1") && appliedTokens.contains(family + ".2")) {
            applied.removeIf(option -> (family + ".1").equals(option.token()));
        }
    }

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
