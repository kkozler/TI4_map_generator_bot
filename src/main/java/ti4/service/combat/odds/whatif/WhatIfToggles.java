package ti4.service.combat.odds.whatif;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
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
import ti4.model.PromissoryNoteModel;
import ti4.model.TechnologyModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimPhase;
import ti4.service.combat.sim.SustainPolicy;

public final class WhatIfToggles {
    static final String GRAVITON_TECH_ALIAS = "gls";

    public static final String GRAVITON_TOKEN = "g";

    public static final String EFFECT_TOKEN_PREFIX = "e.";

    public static final String NO_RISK_TOKEN = "e.norisk";

    static final int MAX_OPTIONS = 25;

    private static final int MAX_TEXT_LENGTH = 100;

    private static final String DIRECT_HIT_NAME = "Direct Hit";

    private static final String SHIELDS_HOLDING_NAME = "Shields Holding";
    private static final String EMERGENCY_REPAIRS_NAME = "Emergency Repairs";
    private static final String REFLECTIVE_SHIELDING_NAME = "Reflective Shielding";
    private static final String COURAGEOUS_NAME = "Courageous to the End";
    private static final String FIRE_TEAM_NAME = "Fire Team";
    private static final String BLITZ_NAME = "Blitz";
    private static final String DISABLE_NAME = "Disable";
    private static final String MANEUVERING_JETS_NAME = "Maneuvering Jets";
    private static final String BUNKER_ALIAS = "bunker";

    private static final String WAR_FUNDING_PN = "war_funding";

    private static final String TITANS_AGENT_ID = "titansagent";

    private static final String PROXIMA_TECH_ALIAS = "proxima";

    private static final String TF_PROXIMA_TECH_ALIAS = "tf-proxima";

    private WhatIfToggles() {}

    public sealed interface Contribution {
        record Mod(NamedCombatModifierModel mod) implements Contribution {}

        record Effect(SimEffect effect) implements Contribution {}

        record Graviton() implements Contribution {}

        record Policy(SustainPolicy policy) implements Contribution {}

        enum InvasionOption {
            DISABLE,
            BLITZ
        }

        record InvasionFlag(InvasionOption option) implements Contribution {}
    }

    public enum ToggleKind {
        ACTION_CARD,
        PROMISSORY_NOTE,
        LEADER,
        TECHNOLOGY,
        FACTION_ABILITY,
        TACTIC,
        OTHER
    }

    public record ToggleOption(
            String token, String label, ToggleKind kind, String description, Contribution contribution) {
        public NamedCombatModifierModel mod() {
            return contribution instanceof Contribution.Mod(NamedCombatModifierModel value) ? value : null;
        }
    }

    public record Resolution(SimHypotheticals hypotheticals, List<ToggleOption> applied, List<String> droppedLabels) {
        public Resolution {
            applied = List.copyOf(applied);
            droppedLabels = List.copyOf(droppedLabels);
        }

        public CombatSimStateMapper.InvasionOptions invasionOptions() {
            boolean disable = false;
            boolean blitz = false;
            for (ToggleOption option : applied) {
                if (option.contribution() instanceof Contribution.InvasionFlag(Contribution.InvasionOption flag)) {
                    disable |= flag == Contribution.InvasionOption.DISABLE;
                    blitz |= flag == Contribution.InvasionOption.BLITZ;
                }
            }
            return new CombatSimStateMapper.InvasionOptions(disable, blitz);
        }
    }

    @FunctionalInterface
    interface ToggleAvailability {
        boolean offered(Game game, Tile tile, SwitchSource side, CombatScope scope);
    }

    @FunctionalInterface
    interface ToggleFactory {
        ToggleOption create(Game game, Tile tile, SwitchSource side, CombatScope scope);
    }

    record BespokeToggleProvider(
            String token, Supplier<String> droppedLabel, ToggleAvailability availability, ToggleFactory factory) {}

    private static final List<BespokeToggleProvider> BESPOKE_PROVIDERS = List.of(
            gravitonProvider(),
            directHitProvider(),
            shieldsHoldingProvider(),
            emergencyRepairsProvider(),
            heldCardEffectProvider(
                    "e.rs",
                    REFLECTIVE_SHIELDING_NAME,
                    "Your first sustain this combat returns 2 hits at your opponent",
                    new SimEffect.SustainRetaliation(2, 1, 0)),
            heldCardEffectProvider(
                    "e.cte",
                    COURAGEOUS_NAME,
                    "Your first ship lost rolls 2 dice at its combat value; each hit destroys a ship",
                    new SimEffect.CourageousToTheEnd()),
            warFundingProvider(),
            munitionsProvider(),
            impulseCoreProvider(),
            devotionProvider(),
            titansAgentProvider(),
            noRiskProvider(),
            fireTeamProvider(),
            invasionFlagProvider(
                    "e.blitz",
                    BLITZ_NAME,
                    "Your non-fighter ships without Bombardment bombard at 6 for this invasion",
                    Contribution.InvasionOption.BLITZ),
            invasionFlagProvider(
                    "e.disable",
                    DISABLE_NAME,
                    "Their PDS lose Planetary Shield and Space Cannon for this invasion",
                    Contribution.InvasionOption.DISABLE),
            maneuveringJetsProvider(),
            bunkerProvider(),
            proximaProvider());

    public static List<ToggleOption> availableToggles(Game game, Tile tile, Player requester, boolean openersIncluded) {
        return availableToggles(game, tile, requester, CombatScope.space(openersIncluded));
    }

    public static List<ToggleOption> availableToggles(Game game, Tile tile, Player requester, CombatScope scope) {
        return availableToggles(game, tile, SwitchSource.hand(requester), scope);
    }

    public static List<ToggleOption> availableToggles(Game game, Tile tile, SwitchSource side, CombatScope scope) {
        return availableTogglesWithBespoke(
                game, tile, side, scope, Mapper.getCombatModifiers().values());
    }

    static List<ToggleOption> availableTogglesWithBespoke(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<CombatModifierModel> universe) {
        return availableTogglesWithBespoke(game, tile, requester, CombatScope.space(openersIncluded), universe);
    }

    static List<ToggleOption> availableTogglesWithBespoke(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<CombatModifierModel> universe) {
        return availableTogglesWithBespoke(game, tile, SwitchSource.hand(requester), scope, universe);
    }

    static List<ToggleOption> availableTogglesWithBespoke(
            Game game, Tile tile, SwitchSource side, CombatScope scope, Collection<CombatModifierModel> universe) {
        List<ToggleOption> bespoke = new ArrayList<>();
        for (BespokeToggleProvider provider : BESPOKE_PROVIDERS) {
            if (provider.availability().offered(game, tile, side, scope)) {
                bespoke.add(provider.factory().create(game, tile, side, scope));
            }
        }
        bespoke.sort(Comparator.comparing(ToggleOption::token));
        int cap = side.optionCap() == Integer.MAX_VALUE ? Integer.MAX_VALUE : side.optionCap() - bespoke.size();
        List<ToggleOption> options = modifierOptions(tile, side, scope, universe, cap);
        options.addAll(bespoke);
        return List.copyOf(options);
    }

    static List<ToggleOption> availableToggles(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<CombatModifierModel> universe) {
        return List.copyOf(modifierOptions(
                tile, SwitchSource.hand(requester), CombatScope.space(openersIncluded), universe, MAX_OPTIONS));
    }

    static List<ToggleOption> availableToggles(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<CombatModifierModel> universe) {
        return List.copyOf(modifierOptions(tile, SwitchSource.hand(requester), scope, universe, MAX_OPTIONS));
    }

    public static Resolution resolve(
            Game game, Tile tile, Player requester, boolean openersIncluded, Collection<String> selectedTokens) {
        return resolve(game, tile, requester, CombatScope.space(openersIncluded), selectedTokens);
    }

    public static Resolution resolve(
            Game game, Tile tile, Player requester, CombatScope scope, Collection<String> selectedTokens) {
        return resolve(game, tile, SwitchSource.hand(requester), scope, selectedTokens);
    }

    public static Resolution resolve(
            Game game, Tile tile, SwitchSource side, CombatScope scope, Collection<String> selectedTokens) {
        Map<String, ToggleOption> byToken = new LinkedHashMap<>();
        for (ToggleOption option : availableToggles(game, tile, side, scope)) {
            byToken.putIfAbsent(option.token(), option);
        }
        List<ToggleOption> applied = new ArrayList<>();
        Set<String> appliedTokens = new HashSet<>();
        List<String> droppedLabels = new ArrayList<>();
        for (String token : selectedTokens) {
            ToggleOption option = token == null ? null : byToken.get(token);
            if (option == null || !appliedTokens.add(token)) {
                droppedLabels.add(droppedLabel(token));
                continue;
            }
            applied.add(option);
        }
        return new Resolution(hypotheticalsOf(applied), applied, droppedLabels);
    }

    static SimHypotheticals hypotheticalsOf(List<ToggleOption> applied) {
        List<NamedCombatModifierModel> mods = new ArrayList<>();
        List<SimEffect> effects = new ArrayList<>();
        SustainPolicy policy = SustainPolicy.RISK_DIRECT_HIT;
        boolean graviton = false;
        for (ToggleOption option : applied) {
            switch (option.contribution()) {
                case Contribution.Mod(NamedCombatModifierModel mod) -> mods.add(mod);
                case Contribution.Effect(SimEffect effect) -> effects.add(effect);
                case Contribution.Graviton() -> graviton = true;
                case Contribution.Policy(SustainPolicy flipped) -> policy = flipped;
                case Contribution.InvasionFlag ignored -> {}
            }
        }
        return new SimHypotheticals(mods, effects, policy, graviton);
    }

    private static List<ToggleOption> modifierOptions(
            Tile tile, SwitchSource side, CombatScope scope, Collection<CombatModifierModel> universe, int cap) {
        Set<String> declaredCardNames = CombatSimStateMapper.declaredActionCardNames(side.player(), tile);
        List<ToggleOption> options = new ArrayList<>();
        for (CombatModifierModel modifier : universe) {
            if (!isToggleable(modifier, scope)) {
                continue;
            }
            options.addAll(optionsForModifier(modifier, side, declaredCardNames));
        }
        options.sort(Comparator.comparing(ToggleOption::label).thenComparing(ToggleOption::token));
        return options.size() <= cap ? options : new ArrayList<>(options.subList(0, cap));
    }

    private static boolean isToggleable(CombatModifierModel modifier, CombatScope scope) {
        return isTemporary(modifier)
                && modifier.getForCombatAbility() == CombatRollType.combatround
                && "DIE_MOD".equals(modifier.getType())
                && !Boolean.TRUE.equals(modifier.getApplyToOpponent())
                && scopeAdmitted(modifier.getScope(), scope);
    }

    private static boolean isTemporary(CombatModifierModel modifier) {
        String persistence = modifier.getPersistenceType();
        return Constants.MOD_TEMP_ONE_ROUND.equals(persistence)
                || Constants.MOD_TEMP_ONE_COMBAT.equals(persistence)
                || Constants.MOD_TEMP_ONE_TACTICAL_ACTION.equals(persistence);
    }

    private static boolean scopeAdmitted(String modifierScope, CombatScope scope) {
        if (!scope.isGround()) {
            return !isGroundScope(modifierScope);
        }
        boolean universal = modifierScope == null || modifierScope.isBlank() || "all".equals(modifierScope);
        return universal || isGroundScope(modifierScope);
    }

    private static boolean isGroundScope(String scope) {
        return "_groundforce_".equals(scope) || "gf".equals(scope) || "mf".equals(scope);
    }

    private static List<ToggleOption> optionsForModifier(
            CombatModifierModel modifier, SwitchSource side, Set<String> declaredCardNames) {
        List<ToggleOption> options = new ArrayList<>();
        Set<String> offeredCardNames = new HashSet<>();
        for (CombatModifierRelatedModel related : modifier.getRelated()) {
            String alias = related.getAlias();
            switch (related.getType()) {
                case Constants.AC -> {
                    if (!side.actionCards().contains(alias)) break;
                    ActionCardModel card = Mapper.getActionCard(alias);
                    if (card == null || declaredCardNames.contains(card.getName())) break;
                    if (!offeredCardNames.add(card.getName())) break;
                    options.add(option("a." + alias, card.getName(), related.getType(), alias, modifier));
                }
                case Constants.TECH -> {
                    if (!side.techReady(alias)) break;
                    TechnologyModel tech = Mapper.getTech(alias);
                    if (tech == null) break;
                    options.add(option("t." + alias, tech.getName(), related.getType(), alias, modifier));
                }
                case Constants.LEADER -> {
                    if (!side.leaderReady(alias)) break;
                    LeaderModel leader = Mapper.getLeader(alias);
                    if (leader == null) break;
                    options.add(option("l." + alias, leader.getName(), related.getType(), alias, modifier));
                }
                case Constants.PROMISSORY_NOTES -> {
                    if (!side.holdsPromissory(alias)) break;
                    PromissoryNoteModel note = Mapper.getPromissoryNote(alias);
                    if (note == null) break;
                    options.add(option("p." + alias, note.getName(), related.getType(), alias, modifier));
                }
                default -> {}
            }
        }
        return options;
    }

    private static ToggleOption option(
            String token, String name, String relatedType, String relatedAlias, CombatModifierModel modifier) {
        NamedCombatModifierModel named =
                new NamedCombatModifierModel(modifier, Mapper.getRelatedName(relatedAlias, relatedType));
        return new ToggleOption(token, clamp(name), kind(relatedType), describe(modifier), new Contribution.Mod(named));
    }

    static NamedCombatModifierModel namedModifierForActionCard(String acAlias) {
        for (CombatModifierModel modifier : Mapper.getCombatModifiers().values()) {
            if (!isToggleable(modifier, CombatScope.space(true))) {
                continue;
            }
            for (CombatModifierRelatedModel related : modifier.getRelated()) {
                if (Constants.AC.equals(related.getType()) && acAlias.equals(related.getAlias())) {
                    return new NamedCombatModifierModel(modifier, Mapper.getRelatedName(acAlias, Constants.AC));
                }
            }
        }
        return null;
    }

    private static String describe(CombatModifierModel modifier) {
        String value = (modifier.getValue() >= 0 ? "+" : "") + modifier.getValue();
        String duration = Constants.MOD_TEMP_ONE_ROUND.equals(modifier.getPersistenceType())
                ? "first round only"
                : "whole combat";
        return clamp(value + " to " + scopePhrase(modifier.getScope()) + ", " + duration);
    }

    private static String scopePhrase(String scope) {
        if (scope == null || scope.isBlank() || "all".equals(scope)) {
            return "all your combat rolls";
        }
        if ("ff".equals(scope)) {
            return "your fighters' rolls";
        }
        if ("_groundforce_".equals(scope)) {
            return "your ground forces' rolls";
        }
        if ("gf".equals(scope)) {
            return "your infantry's rolls";
        }
        if ("mf".equals(scope)) {
            return "your mechs' rolls";
        }
        return "your " + scope + " rolls";
    }

    private static ToggleKind kind(String relatedType) {
        return switch (relatedType) {
            case Constants.AC -> ToggleKind.ACTION_CARD;
            case Constants.TECH -> ToggleKind.TECHNOLOGY;
            case Constants.LEADER -> ToggleKind.LEADER;
            case Constants.PROMISSORY_NOTES -> ToggleKind.PROMISSORY_NOTE;
            default -> ToggleKind.OTHER;
        };
    }

    private static BespokeToggleProvider gravitonProvider() {
        return new BespokeToggleProvider(
                GRAVITON_TOKEN,
                WhatIfToggles::gravitonName,
                (game, tile, side, scope) -> !scope.isGround()
                        && scope.openersIncluded()
                        && side.techReady(GRAVITON_TECH_ALIAS)
                        && game.getStoredValue(side.player().getFaction() + "graviton")
                                .isEmpty()
                        && !side.player().ownsUnit("tf-justicerrail"),
                (game, tile, side, scope) -> new ToggleOption(
                        GRAVITON_TOKEN,
                        clamp(gravitonName()),
                        ToggleKind.TECHNOLOGY,
                        "Your Space Cannon hits must be assigned to non-fighter ships first",
                        new Contribution.Graviton()));
    }

    private static BespokeToggleProvider directHitProvider() {
        return new BespokeToggleProvider(
                "e.dh",
                () -> DIRECT_HIT_NAME,
                (game, tile, side, scope) -> !scope.isGround() && heldCombatCardCount(side, DIRECT_HIT_NAME) > 0,
                (game, tile, side, scope) -> {
                    int count = heldCombatCardCount(side, DIRECT_HIT_NAME);
                    return new ToggleOption(
                            "e.dh",
                            clamp(DIRECT_HIT_NAME + " ×" + count),
                            ToggleKind.ACTION_CARD,
                            "Destroys an enemy ship each time one sustains, while copies last",
                            new Contribution.Effect(new SimEffect.DirectHit(count)));
                });
    }

    private static BespokeToggleProvider shieldsHoldingProvider() {
        return new BespokeToggleProvider(
                "e.sh",
                () -> SHIELDS_HOLDING_NAME,
                (game, tile, side, scope) -> !scope.isGround() && heldCombatCardCount(side, SHIELDS_HOLDING_NAME) > 0,
                (game, tile, side, scope) -> {
                    int count = heldCombatCardCount(side, SHIELDS_HOLDING_NAME);
                    return new ToggleOption(
                            "e.sh",
                            clamp(SHIELDS_HOLDING_NAME + " ×" + count),
                            ToggleKind.ACTION_CARD,
                            "Cancels up to 2 hits against you per copy, spent on the first hits taken",
                            new Contribution.Effect(new SimEffect.ShieldsHolding(count)));
                });
    }

    private static BespokeToggleProvider heldCardEffectProvider(
            String token, String cardName, String description, SimEffect effect) {
        return new BespokeToggleProvider(
                token,
                () -> cardName,
                (game, tile, side, scope) -> !scope.isGround() && heldCombatCardCount(side, cardName) > 0,
                (game, tile, side, scope) -> new ToggleOption(
                        token,
                        clamp(cardName),
                        ToggleKind.ACTION_CARD,
                        clamp(description),
                        new Contribution.Effect(effect)));
    }

    private static BespokeToggleProvider emergencyRepairsProvider() {
        return new BespokeToggleProvider(
                "e.er",
                () -> EMERGENCY_REPAIRS_NAME,
                (game, tile, side, scope) -> heldCombatCardCount(side, EMERGENCY_REPAIRS_NAME) > 0,
                (game, tile, side, scope) -> new ToggleOption(
                        "e.er",
                        clamp(EMERGENCY_REPAIRS_NAME),
                        ToggleKind.ACTION_CARD,
                        scope.isGround()
                                ? "Repairs all your damaged units at the first moment any are damaged"
                                : "Repairs all your damaged ships at the first moment any are damaged",
                        new Contribution.Effect(new SimEffect.EmergencyRepairs())));
    }

    private static BespokeToggleProvider warFundingProvider() {
        return new BespokeToggleProvider(
                "e.wf",
                () -> promissoryName(WAR_FUNDING_PN, "War Funding"),
                (game, tile, side, scope) -> !scope.isGround() && side.holdsPromissory(WAR_FUNDING_PN),
                (game, tile, side, scope) -> new ToggleOption(
                        "e.wf",
                        clamp(promissoryName(WAR_FUNDING_PN, "War Funding")),
                        ToggleKind.PROMISSORY_NOTE,
                        "Round 1: rerolls all their dice if they beat the odds, plus your misses",
                        new Contribution.Effect(new SimEffect.WarFunding())));
    }

    private static BespokeToggleProvider munitionsProvider() {
        return new BespokeToggleProvider(
                "e.mr",
                () -> "Munitions Reserves",
                (game, tile, side, scope) -> !scope.isGround()
                        && side.player().hasAbility("munitions")
                        && side.player().getTg() >= 2,
                (game, tile, side, scope) -> new ToggleOption(
                        "e.mr",
                        "Munitions Reserves",
                        ToggleKind.FACTION_ABILITY,
                        "Spends 2 trade goods per round to reroll your missed dice, starting round 1",
                        new Contribution.Effect(
                                new SimEffect.SelfReroll(side.player().getTg() / 2))));
    }

    private static BespokeToggleProvider impulseCoreProvider() {
        return new BespokeToggleProvider(
                "e.ic",
                () -> techName("ic", "Impulse Core"),
                (game, tile, side, scope) -> !scope.isGround()
                        && scope.openersIncluded()
                        && side.player().hasTech("ic"),
                (game, tile, side, scope) -> new ToggleOption(
                        "e.ic",
                        clamp(techName("ic", "Impulse Core")),
                        ToggleKind.TECHNOLOGY,
                        "Sacrifices your cheapest Sustain Damage ship at combat start for 1 hit",
                        new Contribution.Effect(new SimEffect.ImpulseCore())));
    }

    private static BespokeToggleProvider devotionProvider() {
        return new BespokeToggleProvider(
                "e.dev",
                () -> "Devotion",
                (game, tile, side, scope) -> !scope.isGround() && side.player().hasAbility("devotion"),
                (game, tile, side, scope) -> new ToggleOption(
                        "e.dev",
                        "Devotion",
                        ToggleKind.FACTION_ABILITY,
                        "Ends each round by sacrificing your cheapest cruiser or destroyer for 1 hit",
                        new Contribution.Effect(new SimEffect.Devotion())));
    }

    private static BespokeToggleProvider titansAgentProvider() {
        return new BespokeToggleProvider(
                "e.ta",
                () -> leaderName(TITANS_AGENT_ID, "Titans Agent"),
                (game, tile, side, scope) -> side.leaderReady(TITANS_AGENT_ID),
                (game, tile, side, scope) -> new ToggleOption(
                        "e.ta",
                        clamp(leaderName(TITANS_AGENT_ID, "Titans Agent")),
                        ToggleKind.LEADER,
                        "Exhausts your agent to cancel 1 hit produced against you",
                        new Contribution.Effect(new SimEffect.HitCancel(1))));
    }

    private static BespokeToggleProvider noRiskProvider() {
        return new BespokeToggleProvider(
                NO_RISK_TOKEN,
                () -> "Don't risk Direct Hit",
                (game, tile, side, scope) -> !scope.isGround(),
                (game, tile, side, scope) -> new ToggleOption(
                        NO_RISK_TOKEN,
                        "Don't risk Direct Hit",
                        ToggleKind.TACTIC,
                        "Ships that Direct Hit could destroy stop sustaining while your opponent might hold a copy",
                        new Contribution.Policy(SustainPolicy.AVOID_DIRECT_HIT)));
    }

    private static BespokeToggleProvider fireTeamProvider() {
        return new BespokeToggleProvider(
                "e.ft",
                () -> FIRE_TEAM_NAME,
                (game, tile, side, scope) -> scope.isGround() && heldCombatCardCount(side, FIRE_TEAM_NAME) > 0,
                (game, tile, side, scope) -> {
                    int count = heldCombatCardCount(side, FIRE_TEAM_NAME);
                    return new ToggleOption(
                            "e.ft",
                            clamp(FIRE_TEAM_NAME + " ×" + count),
                            ToggleKind.ACTION_CARD,
                            "Rerolls your missed ground combat dice once",
                            new Contribution.Effect(new SimEffect.SelfReroll(1)));
                });
    }

    private static BespokeToggleProvider invasionFlagProvider(
            String token, String cardName, String description, Contribution.InvasionOption flag) {
        return new BespokeToggleProvider(
                token,
                () -> cardName,
                (game, tile, side, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && scope.requesterAttacks()
                        && heldCombatCardCount(side, cardName) > 0,
                (game, tile, side, scope) -> new ToggleOption(
                        token,
                        clamp(cardName),
                        ToggleKind.ACTION_CARD,
                        clamp(description),
                        new Contribution.InvasionFlag(flag)));
    }

    private static BespokeToggleProvider maneuveringJetsProvider() {
        return new BespokeToggleProvider(
                "e.mjets",
                () -> MANEUVERING_JETS_NAME,
                (game, tile, side, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && scope.requesterAttacks()
                        && heldCombatCardCount(side, MANEUVERING_JETS_NAME) > 0,
                (game, tile, side, scope) -> new ToggleOption(
                        "e.mjets",
                        clamp(MANEUVERING_JETS_NAME),
                        ToggleKind.ACTION_CARD,
                        "Cancels 1 Space Cannon Defense hit against your landing force",
                        new Contribution.Effect(new SimEffect.VolleyHitCancel(1, SimPhase.SPACE_CANNON_DEFENSE))));
    }

    private static BespokeToggleProvider bunkerProvider() {
        return new BespokeToggleProvider(
                "e.bunker",
                WhatIfToggles::bunkerName,
                (game, tile, side, scope) -> scope.isGround()
                        && scope.openersIncluded()
                        && !scope.requesterAttacks()
                        && heldCombatCardCount(side, bunkerName()) > 0
                        && bunkerModifier() != null,
                (game, tile, side, scope) -> new ToggleOption(
                        "e.bunker",
                        clamp(bunkerName()),
                        ToggleKind.ACTION_CARD,
                        "-4 to each Bombardment roll against your planet",
                        new Contribution.Mod(bunkerModifier())));
    }

    private static NamedCombatModifierModel bunkerModifier() {
        for (CombatModifierModel modifier : Mapper.getCombatModifiers().values()) {
            if (!isTemporary(modifier)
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

    private static BespokeToggleProvider proximaProvider() {
        return new BespokeToggleProvider(
                "e.proxima",
                WhatIfToggles::proximaName,
                (game, tile, side, scope) -> proximaCancelBudget(side.player(), scope) > 0,
                (game, tile, side, scope) -> {
                    int budget = proximaCancelBudget(side.player(), scope);
                    String cancels =
                            budget == 1 ? "Cancels 1 Bombardment hit" : "Cancels " + budget + " Bombardment hits";
                    return new ToggleOption(
                            "e.proxima",
                            clamp(proximaName()),
                            ToggleKind.TECHNOLOGY,
                            clamp(cancels + " against your ground forces"),
                            new Contribution.Effect(new SimEffect.VolleyHitCancel(budget, SimPhase.BOMBARDMENT)));
                });
    }

    private static int proximaCancelBudget(Player requester, CombatScope scope) {
        if (!scope.isGround() || !scope.openersIncluded() || scope.requesterAttacks()) {
            return 0;
        }
        if (requester.hasTech(TF_PROXIMA_TECH_ALIAS)) {
            return 1;
        }
        if (requester.hasTech(PROXIMA_TECH_ALIAS)) {
            return scope.planet().getGalvanizedUnitCount(requester.getColorID());
        }
        return 0;
    }

    private static int heldCombatCardCount(SwitchSource side, String cardName) {
        int count = 0;
        for (String alias : side.actionCards()) {
            if (!Mapper.isValidActionCard(alias)) continue;
            ActionCardModel card = Mapper.getActionCard(alias);
            if (card != null && cardName.equals(card.getName())) {
                count++;
            }
        }
        return count;
    }

    private static String gravitonName() {
        TechnologyModel graviton = Mapper.getTech(GRAVITON_TECH_ALIAS);
        return graviton == null ? GRAVITON_TOKEN : graviton.getName();
    }

    private static String proximaName() {
        return techName(PROXIMA_TECH_ALIAS, "Proxima Targeting VI");
    }

    private static String techName(String alias, String fallback) {
        TechnologyModel tech = Mapper.getTech(alias);
        return tech == null ? fallback : tech.getName();
    }

    private static String leaderName(String leaderId, String fallback) {
        LeaderModel leader = Mapper.getLeader(leaderId);
        return leader == null ? fallback : leader.getName();
    }

    private static String promissoryName(String pnId, String fallback) {
        PromissoryNoteModel note = Mapper.getPromissoryNote(pnId);
        return note == null ? fallback : note.getName();
    }

    private static String droppedLabel(String token) {
        if (token == null || token.isBlank()) {
            return "(unknown)";
        }
        for (BespokeToggleProvider provider : BESPOKE_PROVIDERS) {
            if (provider.token().equals(token)) {
                return clamp(provider.droppedLabel().get());
            }
        }
        if (token.length() > 2 && token.charAt(1) == '.') {
            String alias = token.substring(2);
            String name = switch (token.charAt(0)) {
                case 'a' -> {
                    ActionCardModel card = Mapper.isValidActionCard(alias) ? Mapper.getActionCard(alias) : null;
                    yield card == null ? null : card.getName();
                }
                case 't' -> {
                    TechnologyModel tech = Mapper.getTech(alias);
                    yield tech == null ? null : tech.getName();
                }
                case 'l' -> {
                    LeaderModel leader = Mapper.getLeader(alias);
                    yield leader == null ? null : leader.getName();
                }
                case 'p' -> {
                    PromissoryNoteModel note = Mapper.getPromissoryNote(alias);
                    yield note == null ? null : note.getName();
                }
                default -> null;
            };
            if (name != null) {
                return clamp(name);
            }
        }
        return token;
    }

    static String clamp(String text) {
        return text.length() <= MAX_TEXT_LENGTH ? text : text.substring(0, MAX_TEXT_LENGTH);
    }
}
