package ti4.service.combat.sim;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;
import ti4.ResourceHelper;
import ti4.game.Game;
import ti4.game.Player;
import ti4.json.JsonMapperManager;
import ti4.logging.BotLogger;
import tools.jackson.databind.JavaType;

public final class SimEffectCatalog {
    private static final String FOLDER = "sim_effects";

    private SimEffectCatalog() {}

    public record Match(SimEffectEntry entry, SimEffectEntry.Grant grant, int copies, int amount) {}

    public static List<SimEffectEntry> entries() {
        return Holder.ENTRIES;
    }

    public static List<SimEffectEntry> switches() {
        return entries().stream()
                .filter(entry -> entry.getMode() == SimEffectEntry.Mode.SWITCH)
                .toList();
    }

    public static List<SimEffect> autoEffects(SimEffectContext context) {
        List<SimEffect> effects = new ArrayList<>();
        for (SimEffectEntry entry : entries()) {
            if (entry.getMode() != SimEffectEntry.Mode.AUTO
                    || !entry.getEffect().getType().buildsSimEffect()) {
                continue;
            }
            autoMatch(entry, context)
                    .ifPresent(
                            match -> effects.add(entry.getEffect().getType().build(entry.getEffect(), match.amount())));
        }
        return effects;
    }

    public static List<Match> autoUnitChanges(SimEffectContext context) {
        List<Match> matches = new ArrayList<>();
        for (SimEffectEntry entry : entries()) {
            if (entry.getMode() != SimEffectEntry.Mode.AUTO
                    || !entry.getEffect().getType().changesUnits()) {
                continue;
            }
            autoMatch(entry, context).ifPresent(matches::add);
        }
        return matches;
    }

    public static SimUnitChange unitChange(SimEffectEntry.Spec spec, SimEffectContext context) {
        Map<String, Integer> delta = spec.getUnitsFrom() == null
                ? spec.getUnits()
                : spec.getUnitsFrom().resolve(context);
        return new SimUnitChange(delta);
    }

    public static boolean autoGrants(SimEffectType type, SimEffectContext context) {
        return entries().stream()
                .filter(entry -> entry.getMode() == SimEffectEntry.Mode.AUTO
                        && entry.getEffect().getType() == type)
                .anyMatch(entry -> autoMatch(entry, context).isPresent());
    }

    public static Optional<Match> match(
            SimEffectEntry entry, SimEffectContext context, ToIntFunction<SimEffectEntry.Grant> copiesHeld) {
        if (!entry.getCombat().covers(context.ground())
                || (entry.isOpenersOnly() && !context.openersIncluded())
                || !entry.getRole().allows(context.attacking())) {
            return Optional.empty();
        }
        SimEffectEntry.Grant grant = null;
        int copies = 1;
        if (!entry.getGrantedBy().isEmpty()) {
            grant = firstHeld(entry.getGrantedBy(), copiesHeld);
            if (grant == null) return Optional.empty();
            copies = copiesHeld.applyAsInt(grant);
        }
        for (SimEffectCondition condition : entry.getConditions()) {
            if (!condition.holds(context)) return Optional.empty();
        }
        if (!entry.getEffect().getType().appliesIn(entry.getEffect(), context)) return Optional.empty();
        int amount = amountOf(entry.getEffect(), context, copies);
        if (amount < 1) return Optional.empty();
        return Optional.of(new Match(entry, grant, copies, amount));
    }

    public static int boardCopies(Game game, Player player, SimEffectEntry.Grant grant) {
        String alias = grant.getAlias();
        boolean held = switch (grant.getType()) {
            case TECH -> player.hasTech(alias);
            case ABILITY -> player.hasAbility(alias);
            case UNIT -> player.hasUnit(alias);
            case LEADER_UNLOCKED -> game != null && game.playerHasLeaderUnlockedOrAlliance(player, alias);
            case LEADER_LOCKED -> player.hasLeader(alias) && !player.hasLeaderUnlocked(alias);
            case TECH_READY, LEADER_READY, ACTION_CARD, PROMISSORY -> false;
        };
        return held ? 1 : 0;
    }

    private static Optional<Match> autoMatch(SimEffectEntry entry, SimEffectContext context) {
        return match(entry, context, grant -> boardCopies(context.game(), context.player(), grant));
    }

    private static SimEffectEntry.Grant firstHeld(
            List<SimEffectEntry.Grant> grants, ToIntFunction<SimEffectEntry.Grant> copiesHeld) {
        for (SimEffectEntry.Grant grant : grants) {
            if (copiesHeld.applyAsInt(grant) > 0) return grant;
        }
        return null;
    }

    private static int amountOf(SimEffectEntry.Spec spec, SimEffectContext context, int copies) {
        if (spec.getAmountFrom() != null) {
            return spec.getAmountFrom().resolve(context, copies);
        }
        if (spec.getUnitsFrom() != null) {
            return spec.getUnitsFrom().resolve(context).values().stream()
                    .mapToInt(Integer::intValue)
                    .sum();
        }
        return spec.getAmount() == null ? 1 : spec.getAmount();
    }

    private static final class Holder {
        private static final List<SimEffectEntry> ENTRIES = load();
    }

    private static List<SimEffectEntry> load() {
        File[] files = new File(ResourceHelper.getDataFolder(FOLDER))
                .listFiles(file -> file.isFile() && file.getName().endsWith(".json"));
        if (files == null) {
            BotLogger.error("No combat simulator effect data found in data/" + FOLDER);
            return List.of();
        }
        Arrays.sort(files, Comparator.comparing(File::getName));
        JavaType listType =
                JsonMapperManager.basic().getTypeFactory().constructCollectionType(List.class, SimEffectEntry.class);
        List<SimEffectEntry> entries = new ArrayList<>();
        for (File file : files) {
            try {
                List<SimEffectEntry> loaded = JsonMapperManager.basic().readValue(file, listType);
                for (SimEffectEntry entry : loaded) {
                    if (entry.isValid()) {
                        entries.add(entry);
                    } else {
                        BotLogger.warning("Improperly formatted combat simulator effect: " + entry.getAlias());
                    }
                }
            } catch (Exception e) {
                BotLogger.error("Could not import combat simulator effects from " + file.getName(), e);
            }
        }
        return List.copyOf(entries);
    }
}
