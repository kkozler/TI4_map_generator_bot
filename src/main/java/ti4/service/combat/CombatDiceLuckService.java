package ti4.service.combat;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import lombok.experimental.UtilityClass;
import net.dv8tion.jda.api.entities.channel.middleman.MessageChannel;
import net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.DiceHelper;
import ti4.helpers.DiceHelper.Die;
import ti4.i18n.Arg;
import ti4.i18n.Arg.PlayerForm;
import ti4.i18n.Msg;

@UtilityClass
public class CombatDiceLuckService {

    public static final String BUTTON_ID = "combatDiceLuck";

    private static final String STORED_VALUE_PREFIX = "combatDiceLuck";
    private static final String FACTION_SEPARATOR = ";";
    private static final String FIELD_SEPARATOR = ",";
    private static final int DIE_FACES = 10;

    private record DiceTally(int dice, int hits, int expectedHitsTimes10) {

        static DiceTally of(List<Die> rolledDice) {
            int expectedHitsTimes10 = rolledDice.stream()
                    .mapToInt(CombatDiceLuckService::hittingFaces)
                    .sum();
            return new DiceTally(rolledDice.size(), DiceHelper.countSuccesses(rolledDice), expectedHitsTimes10);
        }

        DiceTally plus(DiceTally other) {
            return new DiceTally(dice + other.dice, hits + other.hits, expectedHitsTimes10 + other.expectedHitsTimes10);
        }

        int luckTimes10() {
            return hits * 10 - expectedHitsTimes10;
        }
    }

    public static void record(
            Game game, Player player, @Nullable GenericInteractionCreateEvent event, List<Die> rolledDice) {
        if (event == null || rolledDice.isEmpty()) return;
        MessageChannel channel = event.getMessageChannel();
        if (channel == null || channel.getType() == null || !channel.getType().isThread()) return;

        Map<String, DiceTally> tallies = load(game, channel);
        tallies.merge(player.getFaction(), DiceTally.of(rolledDice), DiceTally::plus);
        game.setStoredValue(storedValueKey(channel), serialize(tallies));
    }

    public static String summarize(Game game, MessageChannel channel) {
        Map<String, DiceTally> tallies = load(game, channel);
        String lines = tallies.entrySet().stream()
                .filter(entry -> game.getPlayerFromColorOrFaction(entry.getKey()) != null)
                .sorted(Comparator.comparingInt(entry -> -entry.getValue().luckTimes10()))
                .map(entry -> playerLine(game, game.getPlayerFromColorOrFaction(entry.getKey()), entry.getValue()))
                .collect(Collectors.joining("\n"));
        if (lines.isEmpty()) return Msg.of("combat.diceLuck.noDice").build(game);
        return Msg.of("combat.diceLuck.title").build(game) + "\n" + lines;
    }

    private static String playerLine(Game game, Player player, DiceTally tally) {
        return Msg.of("combat.diceLuck.playerLine")
                .withPlayer(player, PlayerForm.FACTION_EMOJI_OR_COLOR)
                .with("hits", Arg.count(tally.hits()))
                .with("dice", Arg.count(tally.dice()))
                .with("expected", Arg.raw(oneDecimal("%.1f", tally.expectedHitsTimes10())))
                .with("luck", Arg.raw(oneDecimal("%+.1f", tally.luckTimes10())))
                .build(game);
    }

    private static String oneDecimal(String format, int timesTen) {
        return String.format(Locale.ROOT, format, timesTen / 10.0);
    }

    private static int hittingFaces(Die die) {
        return Math.clamp(DIE_FACES + 1 - die.getThreshold(), 0, DIE_FACES);
    }

    private static String storedValueKey(MessageChannel channel) {
        return STORED_VALUE_PREFIX + channel.getId();
    }

    private static Map<String, DiceTally> load(Game game, MessageChannel channel) {
        Map<String, DiceTally> tallies = new LinkedHashMap<>();
        for (String entry : game.getStoredValue(storedValueKey(channel)).split(FACTION_SEPARATOR)) {
            String[] fields = entry.split(FIELD_SEPARATOR);
            if (fields.length != 4) continue;
            DiceTally tally = new DiceTally(
                    Integer.parseInt(fields[1]), Integer.parseInt(fields[2]), Integer.parseInt(fields[3]));
            tallies.merge(fields[0], tally, DiceTally::plus);
        }
        return tallies;
    }

    private static String serialize(Map<String, DiceTally> tallies) {
        return tallies.entrySet().stream()
                .map(entry -> String.join(
                        FIELD_SEPARATOR,
                        entry.getKey(),
                        String.valueOf(entry.getValue().dice()),
                        String.valueOf(entry.getValue().hits()),
                        String.valueOf(entry.getValue().expectedHitsTimes10())))
                .collect(Collectors.joining(FACTION_SEPARATOR));
    }
}
