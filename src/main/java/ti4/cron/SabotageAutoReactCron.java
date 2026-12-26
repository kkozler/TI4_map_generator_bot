package ti4.cron;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.experimental.UtilityClass;
import ti4.discord.interactions.buttons.handlers.actioncards.SabotageWindowFlow;
import ti4.discord.utility.DiscordErrorUtility;
import ti4.executors.ExecutionLockType;
import ti4.game.Game;
import ti4.game.Player;
import ti4.game.persistence.ConsumeGameUtility;
import ti4.game.persistence.GameManager;
import ti4.helpers.RandomHelper;
import ti4.logging.BotLogger;
import ti4.message.GameMessage;
import ti4.message.GameMessageManager;
import ti4.message.GameMessageType;
import ti4.service.actioncard.SabotageService;
import ti4.service.button.ReactionService;
import ti4.spring.service.deploy.ActiveLeaseService;

@UtilityClass
public class SabotageAutoReactCron {

    private static final int SCHEDULED_PERIOD_MINUTES = 10;
    private static final int RUNS_PER_HOUR = 60 / SCHEDULED_PERIOD_MINUTES;

    public static void register() {
        CronManager.schedulePeriodically(
                SabotageAutoReactCron.class,
                SabotageAutoReactCron::autoReact,
                5,
                SCHEDULED_PERIOD_MINUTES,
                TimeUnit.MINUTES);
    }

    private static void autoReact() {
        if (!ActiveLeaseService.shouldCurrentProcessRunScheduledWork()) return;
        BotLogger.logCron("Running SabotageAutoReactCron.");

        Map<String, List<GameMessage>> acMessagesByGame = GameMessageManager.getAllByGame(GameMessageType.ACTION_CARD);

        ConsumeGameUtility.consumeGames(
                acMessagesByGame.keySet(),
                game -> automaticallyReactToSabotageWindows(game, acMessagesByGame.get(game.getName())),
                ExecutionLockType.WRITE);

        BotLogger.logCron("Finished SabotageAutoReactCron.");
    }

    private static void automaticallyReactToSabotageWindows(Game game, List<GameMessage> acMessages) {
        boolean gameChanged = false;
        for (Player player : game.getRealPlayers()) {
            if (!playerHasAutoPassOn(player) || !winsAutoPassRoll(player)) {
                continue;
            }

            for (var acMessage : acMessages) {
                if (isOrderedWindow(game, acMessage)) {
                    gameChanged |= autoDeclineOrderedWindow(game, player, acMessage.key());
                    continue;
                }
                if (acMessage.factionsThatReacted().contains(player.getFaction())
                        || SabotageService.canSabotage(player, game)) {
                    continue;
                }

                String message = game.isFowMode() ? "No Sabotage" : null;
                try {
                    ReactionService.addReaction(player, false, message, null, acMessage.messageId(), game);
                    acMessage.factionsThatReacted().add(player.getFaction());
                } catch (Exception e) {
                    if (DiscordErrorUtility.isUnknownMessageError(e)) {
                        GameMessageManager.remove(game.getName(), acMessage.messageId());
                        continue;
                    }
                    throw e;
                }
            }
        }
        if (gameChanged) {
            GameManager.save(game, "SabotageAutoReactCron");
        }
    }

    private static boolean isOrderedWindow(Game game, GameMessage acMessage) {
        return acMessage.key() != null && SabotageWindowFlow.load(game, acMessage.key()) != null;
    }

    private static boolean autoDeclineOrderedWindow(Game game, Player player, String acId) {
        if (!SabotageWindowFlow.isUndecided(game, acId, player)
                || SabotageWindowFlow.mayStillCancel(game, acId, player)) {
            return false;
        }
        return SabotageWindowFlow.decline(null, game, player, acId);
    }

    private static boolean playerHasAutoPassOn(Player player) {
        return !player.isAFK() && player.getAutoSaboPassMedian() != 0;
    }

    private static boolean winsAutoPassRoll(Player player) {
        int rollMax = player.getAutoSaboPassMedian() * RUNS_PER_HOUR;
        int rollResult = RandomHelper.current().nextInt(1, rollMax + 1);
        return rollResult == rollMax;
    }
}
