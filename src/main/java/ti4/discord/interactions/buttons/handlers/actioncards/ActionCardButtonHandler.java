package ti4.discord.interactions.buttons.handlers.actioncards;

import java.util.Locale;
import lombok.experimental.UtilityClass;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import ti4.discord.interactions.buttons.ids.SabotageButtonIds;
import ti4.discord.interactions.routing.ButtonHandler;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.ActionCardHelper;
import ti4.helpers.ActionCardTargets;
import ti4.helpers.ButtonHelper;
import ti4.helpers.Helper;
import ti4.i18n.Arg;
import ti4.i18n.Arg.PlayerForm;
import ti4.i18n.Lang;
import ti4.i18n.Msg;
import ti4.message.GameMessageManager;
import ti4.message.MessageHelper;
import ti4.service.actioncard.SabotageEligibility;
import ti4.service.actioncard.SabotageService;
import ti4.service.button.ReactionService;

@UtilityClass
class ActionCardButtonHandler {

    @ButtonHandler("no_sabotage")
    public static void noSabotage(ButtonInteractionEvent event, Game game, Player player) {
        String acId = SabotageWindowFlow.acIdForMessage(game, event.getMessageId());
        if (acId != null && SabotageWindowFlow.decline(event, game, player, acId)) return;
        String message =
                game.isFowMode() ? Msg.of("ac.sabotage.noSabotageReaction").build(Lang.of(game)) : null;
        ReactionService.addReaction(event, game, player, message);
    }

    @ButtonHandler("increaseTGonSC_")
    public static void increaseTGonSC(ButtonInteractionEvent event, String buttonID, Game game) {
        String sc = buttonID.replace("increaseTGonSC_", "");
        int scNum = Integer.parseInt(sc);
        int newTradeGoodCount = game.addTradeGoodsToStrategyCard(scNum, 1);
        MessageHelper.sendMessageToEventChannel(
                event,
                Msg.of("ac.manipulateInvestments.added")
                        .with("strategyCard", Arg.raw(Helper.getSCName(scNum, game)))
                        .with("count", Arg.count(newTradeGoodCount)),
                game);
    }

    @ButtonHandler("sabotage_")
    public static void sabotage(ButtonInteractionEvent event, Player player, String buttonID, Game game) {
        SabotageButtonIds.Parsed sabotageId = SabotageButtonIds.parse(buttonID);
        String type = sabotageId.method();
        String acName = sabotageId.cardName();
        Player targetPlayer = sabotageId.targetFaction() == null
                ? null
                : game.getPlayerFromColorOrFaction(sabotageId.targetFaction());

        if (player.equals(targetPlayer)) {
            MessageHelper.sendMessageToPlayerCardsInfoThread(
                    player,
                    Msg.of("ac.sabotage.cannotCancelOwn")
                            .withPlayer(player, PlayerForm.REPRESENTATION)
                            .with("card", Arg.raw(acName)));
            return;
        }
        if (SabotageService.isShameixBaneCancellationBlocked(player, targetPlayer)) {
            MessageHelper.sendMessageToChannel(
                    player.getCardsInfoThread(),
                    player.getRepresentation() + ", you cannot cancel " + targetPlayer.getRepresentationNoPing()
                            + "'s action card due to _Shameix's Bane_.");
            return;
        }

        if ((SabotageEligibility.SABOTAGE.equalsIgnoreCase(type)
                        || SabotageEligibility.GHOST_PROTOCOL.equalsIgnoreCase(type))
                && SabotageService.wasWindowCanceled(game, event.getMessageId())) {
            MessageHelper.sendMessageToPlayerCardsInfoThread(
                    player,
                    Msg.of("ac.sabotage.alreadyCanceled")
                            .withPlayer(player, PlayerForm.REPRESENTATION)
                            .with("card", Arg.raw(acName)));
            return;
        }

        String acId = sabotageId.actionCardId();
        if (acId != null && SabotageWindowFlow.requestCancel(event, game, player, acId, type)) return;

        GameMessageManager.remove(game.getName(), event.getMessageId());
        if (SabotageEligibility.SABOTAGE.equalsIgnoreCase(type)) {
            String sabotageNumber = SabotageWindowFlow.findSabotageNumber(game, player);
            if (sabotageNumber == null) {
                MessageHelper.sendMessageToPlayerCardsInfoThread(
                        player, Msg.of("ac.sabotage.noneInHand").withPlayer(player, PlayerForm.REPRESENTATION));
                return;
            }
            ActionCardHelper.playAC(event, game, player, sabotageNumber, game.getActionsChannel());
            SabotageService.rememberCanceledWindow(game, event.getMessageId());
            ActionCardTargets.record(game, "Sabotage", player, targetPlayer);
        } else {
            if (!SabotageWindowFlow.payForCancel(event, game, player, targetPlayer, type.toLowerCase(Locale.ROOT))) {
                return;
            }
            if (!SabotageEligibility.TRIUNE.equalsIgnoreCase(type)) ButtonHelper.deleteMessage(event);
        }
        SabotageWindowFlow.applyCancellation(event, game, player, targetPlayer, acName, type.toLowerCase(Locale.ROOT));
    }
}
