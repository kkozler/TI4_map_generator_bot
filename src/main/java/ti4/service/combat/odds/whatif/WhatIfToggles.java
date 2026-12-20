package ti4.service.combat.odds.whatif;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.model.AbilityModel;
import ti4.model.ActionCardModel;
import ti4.model.CombatModifierModel;
import ti4.model.CombatModifierRelatedModel;
import ti4.model.LeaderModel;
import ti4.model.Mapper;
import ti4.model.NamedCombatModifierModel;
import ti4.model.PromissoryNoteModel;
import ti4.model.TechnologyModel;
import ti4.model.UnitModel;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimBoardChange;
import ti4.service.combat.sim.SimEffect;
import ti4.service.combat.sim.SimEffectCatalog;
import ti4.service.combat.sim.SimEffectContext;
import ti4.service.combat.sim.SimEffectEntry;
import ti4.service.combat.sim.SimEffectType;
import ti4.service.combat.sim.SimHypotheticals;
import ti4.service.combat.sim.SimUnitChange;
import ti4.service.combat.sim.SustainPolicy;

public final class WhatIfToggles {
    static final String GRAVITON_TECH_ALIAS = "gls";

    public static final String GRAVITON_TOKEN = "g";

    public static final String EFFECT_TOKEN_PREFIX = "e.";

    public static final String NO_RISK_TOKEN = "e.norisk";

    static final int MAX_OPTIONS = 25;

    private static final int MAX_TEXT_LENGTH = 100;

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

        record Board(SimBoardChange change) implements Contribution {}

        record Units(SimUnitChange change) implements Contribution {}
    }

    public record NamedUnitChange(String name, SimUnitChange change) {}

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

        public List<SimBoardChange> boardChanges() {
            List<SimBoardChange> changes = new ArrayList<>();
            for (ToggleOption option : applied) {
                if (option.contribution() instanceof Contribution.Board(SimBoardChange change)) changes.add(change);
            }
            return changes;
        }

        public List<SimUnitChange> unitChanges() {
            List<SimUnitChange> changes = new ArrayList<>();
            for (ToggleOption option : applied) {
                if (option.contribution() instanceof Contribution.Units(SimUnitChange change)) changes.add(change);
            }
            return changes;
        }
    }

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
        List<ToggleOption> bespoke = catalogOptions(game, tile, side, scope);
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
                case Contribution.Board ignored -> {}
                case Contribution.Units ignored -> {}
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

    private static List<ToggleOption> catalogOptions(Game game, Tile tile, SwitchSource side, CombatScope scope) {
        SimEffectContext context = new SimEffectContext(
                game,
                tile,
                scope.planet(),
                side.player(),
                null,
                Map.of(),
                scope.isGround(),
                scope.openersIncluded(),
                scope.requesterAttacks());
        Map<String, ToggleOption> byToken = new LinkedHashMap<>();
        for (SimEffectEntry entry : SimEffectCatalog.switches()) {
            String token = entry.getToggle().getToken();
            if (byToken.containsKey(token)) continue;
            SimEffectCatalog.match(entry, context, grant -> copiesHeld(game, side, grant))
                    .map(match -> optionOf(match, context, scope))
                    .ifPresent(option -> byToken.put(token, option));
        }
        return new ArrayList<>(byToken.values());
    }

    public static List<NamedUnitChange> autoUnitChanges(SimEffectContext context) {
        return SimEffectCatalog.autoUnitChanges(context).stream()
                .map(match -> new NamedUnitChange(
                        nameOf(match.entry(), match.grant()),
                        SimEffectCatalog.unitChange(match.entry().getEffect(), context)))
                .toList();
    }

    private static ToggleOption optionOf(SimEffectCatalog.Match match, SimEffectContext context, CombatScope scope) {
        SimEffectEntry entry = match.entry();
        SimEffectEntry.Toggle toggle = entry.getToggle();
        String name = nameOf(entry, match.grant());
        Contribution contribution = contributionOf(entry, match, context, name);
        if (contribution == null) return null;
        String label = toggle.isShowCopies() ? name + " ×" + match.copies() : name;
        return new ToggleOption(
                toggle.getToken(),
                clamp(label),
                kindOf(match.grant()),
                clamp(toggle.descriptionFor(scope.isGround(), match.amount())),
                contribution);
    }

    private static Contribution contributionOf(
            SimEffectEntry entry, SimEffectCatalog.Match match, SimEffectContext context, String name) {
        SimEffectEntry.Spec spec = entry.getEffect();
        SimEffectType type = spec.getType();
        if (type.buildsSimEffect()) {
            return new Contribution.Effect(type.build(spec, match.amount()));
        }
        return switch (type) {
            case GRAVITON -> new Contribution.Graviton();
            case AVOID_DIRECT_HIT -> new Contribution.Policy(SustainPolicy.AVOID_DIRECT_HIT);
            case BLITZ -> new Contribution.InvasionFlag(Contribution.InvasionOption.BLITZ);
            case DISABLE -> new Contribution.InvasionFlag(Contribution.InvasionOption.DISABLE);
            case COMBAT_MODIFIER -> modifierContribution(spec.getModifier(), match.grant(), name);
            case UNLOCK_LEADER ->
                new Contribution.Board(
                        new SimBoardChange.UnlockLeader(match.grant().getAlias()));
            case ATTACH -> new Contribution.Board(new SimBoardChange.Attach(spec.getPlanet(), spec.getAttachment()));
            case CHANGE_UNITS -> new Contribution.Units(SimEffectCatalog.unitChange(spec, context));
            default -> null;
        };
    }

    private static Contribution modifierContribution(String modifierAlias, SimEffectEntry.Grant grant, String name) {
        CombatModifierModel modifier = Mapper.getCombatModifiers().get(modifierAlias);
        if (modifier == null) return null;
        String modifierName = grant != null && grant.getType() == SimEffectEntry.GrantType.ACTION_CARD
                ? Mapper.getRelatedName(grant.getAlias(), Constants.AC)
                : name;
        return new Contribution.Mod(new NamedCombatModifierModel(modifier, modifierName));
    }

    private static int copiesHeld(Game game, SwitchSource side, SimEffectEntry.Grant grant) {
        String alias = grant.getAlias();
        return switch (grant.getType()) {
            case TECH_READY -> side.techReady(alias) ? 1 : 0;
            case LEADER_READY -> side.leaderReady(alias) ? 1 : 0;
            case PROMISSORY -> side.holdsPromissory(alias) ? 1 : 0;
            case ACTION_CARD -> heldActionCardCopies(side, alias);
            case TECH, ABILITY, UNIT, LEADER_UNLOCKED, LEADER_LOCKED ->
                SimEffectCatalog.boardCopies(game, side.player(), grant);
        };
    }

    private static int heldActionCardCopies(SwitchSource side, String alias) {
        ActionCardModel named = Mapper.isValidActionCard(alias) ? Mapper.getActionCard(alias) : null;
        if (named == null) return 0;
        int count = 0;
        for (String held : side.actionCards()) {
            ActionCardModel card = Mapper.isValidActionCard(held) ? Mapper.getActionCard(held) : null;
            if (card != null && named.getName().equals(card.getName())) {
                count++;
            }
        }
        return count;
    }

    private static ToggleKind kindOf(SimEffectEntry.Grant grant) {
        if (grant == null) return ToggleKind.TACTIC;
        return switch (grant.getType()) {
            case ACTION_CARD -> ToggleKind.ACTION_CARD;
            case PROMISSORY -> ToggleKind.PROMISSORY_NOTE;
            case LEADER_READY, LEADER_UNLOCKED, LEADER_LOCKED -> ToggleKind.LEADER;
            case TECH, TECH_READY -> ToggleKind.TECHNOLOGY;
            case ABILITY -> ToggleKind.FACTION_ABILITY;
            case UNIT -> ToggleKind.OTHER;
        };
    }

    private static String nameOf(SimEffectEntry entry, SimEffectEntry.Grant grant) {
        String fallback =
                entry.getToggle() == null ? entry.getAlias() : entry.getToggle().getFallbackName();
        if (grant == null) return fallback;
        String alias = grant.getAlias();
        String name = switch (grant.getType()) {
            case TECH, TECH_READY -> {
                TechnologyModel tech = Mapper.getTech(alias);
                yield tech == null ? null : tech.getName();
            }
            case ACTION_CARD -> {
                ActionCardModel card = Mapper.isValidActionCard(alias) ? Mapper.getActionCard(alias) : null;
                yield card == null ? null : card.getName();
            }
            case PROMISSORY -> {
                PromissoryNoteModel note = Mapper.getPromissoryNote(alias);
                yield note == null ? null : note.getName();
            }
            case LEADER_READY, LEADER_UNLOCKED, LEADER_LOCKED -> {
                LeaderModel leader = Mapper.getLeader(alias);
                yield leader == null ? null : leader.getName();
            }
            case ABILITY -> {
                AbilityModel ability = Mapper.getAbility(alias);
                yield ability == null ? null : ability.getName();
            }
            case UNIT -> {
                UnitModel unit = Mapper.getUnit(alias);
                yield unit == null ? null : unit.getName();
            }
        };
        return name == null ? fallback : name;
    }

    private static String droppedLabel(String token) {
        if (token == null || token.isBlank()) {
            return "(unknown)";
        }
        for (SimEffectEntry entry : SimEffectCatalog.switches()) {
            if (entry.getToggle().getToken().equals(token)) {
                SimEffectEntry.Grant grant = entry.getGrantedBy().isEmpty()
                        ? null
                        : entry.getGrantedBy().getFirst();
                return clamp(nameOf(entry, grant));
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
