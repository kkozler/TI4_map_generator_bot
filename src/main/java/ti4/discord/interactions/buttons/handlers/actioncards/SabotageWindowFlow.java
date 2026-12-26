package ti4.discord.interactions.buttons.handlers.actioncards;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import lombok.experimental.UtilityClass;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.emoji.Emoji;
import net.dv8tion.jda.api.events.interaction.GenericInteractionCreateEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.apache.commons.lang3.function.Consumers;
import ti4.discord.interactions.buttons.Buttons;
import ti4.discord.interactions.buttons.handlers.actioncards.bluereverie.EscapeClauseActionCardHandler;
import ti4.discord.interactions.buttons.handlers.actioncards.theodisi.RelitigateLLButtonHandler;
import ti4.discord.interactions.buttons.handlers.unit.monuments.BeansMonumentHandler;
import ti4.discord.interactions.buttons.ids.ActionCardButtonRefs;
import ti4.discord.interactions.buttons.ids.SabotageButtonIds;
import ti4.discord.interactions.routing.ButtonHandler;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.ActionCardHelper;
import ti4.helpers.ActionCardTargets;
import ti4.helpers.AgendaRiderHelper;
import ti4.helpers.AgendaWhensAftersHelper;
import ti4.helpers.AliasHandler;
import ti4.helpers.ButtonHelper;
import ti4.helpers.ButtonHelperCommanders;
import ti4.helpers.ButtonHelperModifyUnits;
import ti4.helpers.Helper;
import ti4.i18n.Arg;
import ti4.i18n.Arg.PlayerForm;
import ti4.i18n.Lang;
import ti4.i18n.Msg;
import ti4.i18n.SupportedLanguage;
import ti4.logging.BotLogger;
import ti4.message.GameMessage;
import ti4.message.GameMessageManager;
import ti4.message.GameMessageType;
import ti4.message.MessageHelper;
import ti4.model.Mapper;
import ti4.service.actioncard.SabotageEligibility;
import ti4.service.actioncard.SabotageOrder;
import ti4.service.actioncard.SabotageService;
import ti4.service.actioncard.SabotageWindow;
import ti4.service.button.ReactionService;
import ti4.service.emoji.FactionEmojis;
import ti4.service.emoji.MiscEmojis;
import ti4.service.emoji.UnitEmojis;
import ti4.spring.service.gameevent.GameEventDraft;
import ti4.spring.service.gameevent.GameEventService;
import ti4.spring.service.gameevent.GameEventType;
import ti4.spring.service.gameevent.GameSubEvent;

@UtilityClass
public class SabotageWindowFlow {

    private static final String WINDOW_KEY = "sabotageWindow";
    private static final String CLOSED_KEY = "sabotageWindowClosed";
    private static final String PASS_PREFIX = "saboWindowPass_";
    private static final String RESOLVE_PREFIX = "saboWindowResolve_";
    private static final String MOVE_ALONG = "moveAlongAfterAllHaveReactedToAC_";

    public record Opened(SabotageWindow window, List<String> revealed, boolean allDeclined) {

        public boolean isOpen() {
            return !allDeclined;
        }
    }

    private record PlayableSabotage(String acId, String number) {}

    @Nullable
    public static SabotageWindow load(Game game, String acId) {
        return SabotageWindow.deserialize(game.getStoredValue(WINDOW_KEY + acId));
    }

    @Nullable
    public static String acIdForMessage(Game game, String messageId) {
        return GameMessageManager.getOne(game.getName(), messageId)
                .map(GameMessage::key)
                .orElse(null);
    }

    @Nullable
    public static Opened open(Game game, Player cardPlayer, String acId) {
        if (!game.isOrderedSabotage()) return null;
        List<String> order = SabotageOrder.responderFactions(game, cardPlayer);
        SabotageWindow window = new SabotageWindow(acId, cardPlayer.getFaction(), order);
        window.declineAll(SabotageEligibility.factionsUnableToCancel(game, cardPlayer, acId, order));
        return settle(game, window);
    }

    private static Opened settle(Game game, SabotageWindow window) {
        List<String> revealed = window.revealNewlySettled();
        boolean allDeclined = window.next() instanceof SabotageWindow.AllDeclined;
        if (allDeclined) {
            close(game, window);
        } else {
            save(game, window);
        }
        return new Opened(window, revealed, allDeclined);
    }

    public static void forgetClosedWindow(Game game, String acId) {
        game.removeStoredValue(CLOSED_KEY + acId);
    }

    public static Consumer<Message> afterPost(Game game, Opened opened) {
        return message -> {
            reveal(game, message.getId(), opened.revealed());
            if (opened.allDeclined()) ReactionService.handleAllPlayersReactingNoSabotage(message, game);
        };
    }

    public static Button sabotageButton(Game game, Player cardPlayer, String acId) {
        return Buttons.red(
                SabotageButtonIds.format(SabotageEligibility.SABOTAGE, acId, cardPlayer.getFaction()),
                Msg.of("ac.sabotage.cancelWithSabotage.button"),
                Lang.of(game),
                MiscEmojis.Sabotage);
    }

    public static List<Button> noSabotageButtons(Game game, Player cardPlayer, String acId) {
        String cancelName = cancelName(game);
        return List.of(
                Buttons.blue(
                        "no_sabotage",
                        Msg.of("ac.sabotage.no.button").with("cancel", cancelName),
                        Lang.of(game),
                        MiscEmojis.NoSabo),
                Buttons.gray(
                        cardPlayer.factionButtonChecker() + MOVE_ALONG + acId,
                        Msg.of("ac.sabotage.pauseTimer.button").with("cancel", cancelName),
                        Lang.of(game)));
    }

    public static void sendCancelOffers(
            Game game, Player cardPlayer, String acId, String cardName, boolean orderedWindowOpen) {
        BeansMonumentHandler.offerNetrunnersMonumentCancellation(
                game, cardPlayer, acId, cardName, refuseButton(orderedWindowOpen, acId, cardName, Lang.of(game)));
        for (Player responder : game.getRealPlayersExcludingThis(cardPlayer)) {
            if (SabotageEligibility.canOfferWatcher(game, cardPlayer, responder)) {
                sendOffer(
                        game,
                        responder,
                        Buttons.gray(
                                SabotageButtonIds.format(SabotageEligibility.WATCHER, acId, cardPlayer.getFaction()),
                                withCard(Msg.of("ac.sabotage.cancelWithWatcher.button"), cardName),
                                Lang.of(responder),
                                UnitEmojis.mech),
                        Msg.of("ac.sabotage.watcherOffer"),
                        acId,
                        cardName,
                        orderedWindowOpen);
            }
            if (SabotageEligibility.canOfferTriune(game, cardPlayer, responder)) {
                sendOffer(
                        game,
                        responder,
                        Buttons.gray(
                                SabotageButtonIds.format(SabotageEligibility.TRIUNE, acId, cardPlayer.getFaction()),
                                withCard(Msg.of("ac.sabotage.cancelWithTriunes.button"), cardName),
                                Lang.of(responder),
                                UnitEmojis.fighter),
                        Msg.of("ac.sabotage.triuneOffer"),
                        acId,
                        cardName,
                        orderedWindowOpen);
            }
            if (SabotageEligibility.canOfferInstinctTraining(responder)) {
                sendOffer(
                        game,
                        responder,
                        Buttons.gray(
                                SabotageButtonIds.format(
                                        SabotageEligibility.INSTINCT_TRAINING, acId, cardPlayer.getFaction()),
                                withCard(Msg.of("ac.sabotage.cancelWithInstinctTraining.button"), cardName),
                                Lang.of(responder),
                                FactionEmojis.Xxcha),
                        Msg.of("ac.sabotage.instinctTrainingOffer"),
                        acId,
                        cardName,
                        orderedWindowOpen);
            }
        }
    }

    private static void sendOffer(
            Game game,
            Player responder,
            Button cancelButton,
            Msg offer,
            String acId,
            String cardName,
            boolean orderedWindowOpen) {
        MessageHelper.sendMessageToChannelWithButtons(
                responder.getCardsInfoThread(),
                withCard(offer.withPlayer(responder, PlayerForm.UNFOGGED), cardName),
                Lang.of(responder),
                List.of(cancelButton, refuseButton(orderedWindowOpen, acId, cardName, Lang.of(responder))));
    }

    private static Button refuseButton(
            boolean orderedWindowOpen, String acId, String cardName, SupportedLanguage lang) {
        if (!orderedWindowOpen) return Buttons.deleteButtons(lang);
        return Buttons.red(PASS_PREFIX + acId, withCard(Msg.of("ac.sabotage.ordered.pass.button"), cardName), lang);
    }

    @ButtonHandler(PASS_PREFIX)
    public static void passOnCancel(ButtonInteractionEvent event, Game game, Player player, String buttonID) {
        decline(event, game, player, buttonID.substring(PASS_PREFIX.length()));
        ButtonHelper.deleteMessage(event);
    }

    public static boolean decline(
            @Nullable GenericInteractionCreateEvent event, Game game, Player player, String acId) {
        SabotageWindow window = load(game, acId);
        if (window == null) return false;
        String faction = player.getFaction();
        String cardName = cardName(acId);
        if (window.isPending()) {
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.pending"), cardName));
            return true;
        }
        if (!window.takesPart(faction) || window.hasDeclined(faction)) {
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.alreadyDecided"), cardName));
            return true;
        }
        window.decline(faction);
        tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.declineRecorded"), cardName));
        advance(event, game, window);
        return true;
    }

    public static boolean requestCancel(
            ButtonInteractionEvent event, Game game, Player player, String acId, String method) {
        SabotageWindow window = load(game, acId);
        if (window == null) {
            if (game.getStoredValue(CLOSED_KEY + acId).isEmpty()) return false;
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.closed"), cardName(acId)));
            if (!SabotageEligibility.SABOTAGE.equals(method)) ButtonHelper.deleteMessage(event);
            return true;
        }
        String faction = player.getFaction();
        String cardName = cardName(acId);
        Player cardPlayer = game.getPlayerFromColorOrFaction(window.cardPlayer());
        if (window.isPending()) {
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.pending"), cardName));
            return true;
        }
        if (!window.takesPart(faction) || window.hasDeclined(faction)) {
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.alreadyDecided"), cardName));
            return true;
        }
        if (!canPay(game, player, cardPlayer, method)) {
            explainCannotPay(game, player, method);
            return true;
        }
        window.queue(faction, method);
        if (!window.isNext(faction)) {
            save(game, window);
            tellPrivately(event, game, player, withCard(Msg.of("ac.sabotage.ordered.queued"), cardName));
        }
        if (!SabotageEligibility.SABOTAGE.equals(method)) ButtonHelper.deleteMessage(event);
        if (window.isNext(faction)) advance(event, game, window);
        return true;
    }

    public static boolean pingWaitingPlayer(Game game, String acId) {
        SabotageWindow window = load(game, acId);
        if (window == null) return false;
        if (window.isPending()) {
            childWindow(game, acId).ifPresent(child -> pingWaitingPlayer(game, child.acId()));
            return true;
        }
        if (window.next() instanceof SabotageWindow.Waiting waiting) {
            Player waitingPlayer = game.getPlayerFromColorOrFaction(waiting.faction());
            if (waitingPlayer != null) {
                MessageHelper.sendMessageToChannel(
                        waitingPlayer.getCorrectChannel(),
                        withCard(
                                Msg.of("ac.sabotage.ordered.waitingOn").withPlayer(waitingPlayer, PlayerForm.UNFOGGED),
                                cardName(acId)),
                        game);
            }
        }
        return true;
    }

    public static boolean isUndecided(Game game, String acId, Player player) {
        SabotageWindow window = load(game, acId);
        return window != null
                && !window.isPending()
                && window.takesPart(player.getFaction())
                && !window.hasDeclined(player.getFaction())
                && window.queuedMethod(player.getFaction()) == null;
    }

    public static boolean mayStillCancel(Game game, String acId, Player player) {
        SabotageWindow window = load(game, acId);
        Player cardPlayer = window == null ? null : game.getPlayerFromColorOrFaction(window.cardPlayer());
        return cardPlayer != null && SabotageEligibility.canCancel(game, cardPlayer, acId, player);
    }

    private static void advance(@Nullable GenericInteractionCreateEvent event, Game game, SabotageWindow window) {
        revealSettled(game, window);
        if (resolveDueCancels(event, game, window)) return;
        if (window.next() instanceof SabotageWindow.AllDeclined) {
            closeAllDeclined(event, game, window);
        } else {
            save(game, window);
        }
    }

    private static boolean resolveDueCancels(
            @Nullable GenericInteractionCreateEvent event, Game game, SabotageWindow window) {
        while (window.next() instanceof SabotageWindow.Cancel cancel) {
            Player canceller = game.getPlayerFromColorOrFaction(cancel.faction());
            if (canceller != null && event == null) {
                save(game, window);
                offerDueCancel(game, canceller, window.acId());
                return true;
            }
            if (canceller != null && resolveQueuedCancel(event, game, window, canceller, cancel.method())) {
                return true;
            }
            window.decline(cancel.faction());
            revealSettled(game, window);
            if (canceller != null) {
                MessageHelper.sendMessageToPlayerCardsInfoThread(
                        canceller,
                        withCard(
                                Msg.of("ac.sabotage.ordered.dropped").withPlayer(canceller, PlayerForm.REPRESENTATION),
                                cardName(window.acId())));
            }
        }
        return false;
    }

    private static void offerDueCancel(Game game, Player canceller, String acId) {
        String cardName = cardName(acId);
        MessageHelper.sendMessageToChannelWithButtons(
                canceller.getCardsInfoThread(),
                withCard(Msg.of("ac.sabotage.ordered.due").withPlayer(canceller, PlayerForm.UNFOGGED), cardName),
                Lang.of(canceller),
                List.of(Buttons.red(
                        RESOLVE_PREFIX + acId,
                        withCard(Msg.of("ac.sabotage.ordered.resolve.button"), cardName),
                        Lang.of(canceller))));
    }

    @ButtonHandler(RESOLVE_PREFIX)
    public static void resolveDueCancel(ButtonInteractionEvent event, Game game, Player player, String buttonID) {
        ButtonHelper.deleteMessage(event);
        SabotageWindow window = load(game, buttonID.substring(RESOLVE_PREFIX.length()));
        if (window == null) return;
        if (window.next() instanceof SabotageWindow.Cancel cancel
                && cancel.faction().equals(player.getFaction())) {
            advance(event, game, window);
        }
    }

    private static void closeAllDeclined(
            @Nullable GenericInteractionCreateEvent event, Game game, SabotageWindow window) {
        close(game, window);
        if (window.parentAcId() != null) {
            completePendingCancel(event, game, window.parentAcId());
            return;
        }
        windowMessageId(game, window)
                .ifPresent(messageId -> game.getMainGameChannel()
                        .retrieveMessageById(messageId)
                        .queue(
                                message -> ReactionService.handleAllPlayersReactingNoSabotage(message, game),
                                BotLogger::catchRestError));
    }

    private static void completePendingCancel(@Nullable GenericInteractionCreateEvent event, Game game, String acId) {
        SabotageWindow window = load(game, acId);
        if (window == null || !window.isPending()) return;
        Player canceller = game.getPlayerFromColorOrFaction(window.pendingCanceller());
        if (canceller == null) {
            forget(game, window);
            return;
        }
        finishCancel(event, game, window, canceller, window.pendingMethod());
    }

    private static boolean resolveQueuedCancel(
            @Nullable GenericInteractionCreateEvent event,
            Game game,
            SabotageWindow window,
            Player canceller,
            String method) {
        Player cardPlayer = game.getPlayerFromColorOrFaction(window.cardPlayer());
        GenericInteractionCreateEvent cancellerEvent = pressedBy(event, canceller) ? event : null;
        if (!canPay(game, canceller, cardPlayer, method)) return false;
        if (!SabotageEligibility.SABOTAGE.equals(method)) {
            if (!payForCancel(cancellerEvent, game, canceller, cardPlayer, method)) return false;
            finishCancel(event, game, window, canceller, method);
            return true;
        }

        PlayableSabotage sabotage = findSabotage(game, canceller);
        if (sabotage == null) return false;
        String refusal =
                ActionCardHelper.playAC(cancellerEvent, game, canceller, sabotage.number(), game.getActionsChannel());
        if (refusal != null) {
            MessageHelper.sendMessageToPlayerCardsInfoThread(canceller, refusal);
            return false;
        }
        ActionCardTargets.record(game, "Sabotage", canceller, cardPlayer);

        SabotageWindow sabotageWindow = load(game, sabotage.acId());
        if (sabotageWindow == null) {
            finishCancel(event, game, window, canceller, method);
            return true;
        }
        sabotageWindow.linkParent(window.acId());
        save(game, sabotageWindow);
        window.markPending(canceller.getFaction(), method);
        save(game, window);
        MessageHelper.sendMessageToChannel(
                game.getActionsChannel(),
                withCard(Msg.of("ac.sabotage.ordered.awaitingSabotageResponse"), cardName(window.acId()))
                        .with("cancel", cancelName(game)),
                game);
        return true;
    }

    private static void finishCancel(
            @Nullable GenericInteractionCreateEvent event,
            Game game,
            SabotageWindow window,
            Player canceller,
            String method) {
        Player cardPlayer = game.getPlayerFromColorOrFaction(window.cardPlayer());
        String cardName = cardName(window.acId());
        close(game, window);
        windowMessageId(game, window).ifPresent(messageId -> {
            SabotageService.rememberCanceledWindow(game, messageId);
            GameMessageManager.remove(game.getName(), messageId);
        });
        tellUnusedQueuedCancels(game, window, canceller, cardName);
        applyCancellation(event, game, canceller, cardPlayer, cardName, method);
        if (window.parentAcId() != null) reopenParent(event, game, window.parentAcId(), window.cardPlayer());
    }

    private static void tellUnusedQueuedCancels(Game game, SabotageWindow window, Player canceller, String cardName) {
        for (String faction : window.queuedFactions()) {
            Player queued = game.getPlayerFromColorOrFaction(faction);
            if (queued == null || queued == canceller) continue;
            MessageHelper.sendMessageToPlayerCardsInfoThread(
                    queued,
                    withCard(
                            Msg.of("ac.sabotage.ordered.notNeeded").withPlayer(queued, PlayerForm.REPRESENTATION),
                            cardName));
        }
    }

    private static void reopenParent(
            @Nullable GenericInteractionCreateEvent event, Game game, String parentAcId, String spentCanceller) {
        SabotageWindow parent = load(game, parentAcId);
        if (parent == null) return;
        Player cardPlayer = game.getPlayerFromColorOrFaction(parent.cardPlayer());
        if (cardPlayer == null) {
            forget(game, parent);
            return;
        }
        parent.reopen(
                spentCanceller,
                SabotageEligibility.factionsUnableToCancel(game, cardPlayer, parentAcId, parent.order()));
        retireWindowMessage(game, parentAcId);
        if (resolveDueCancels(event, game, parent)) return;
        Opened reopened = settle(game, parent);

        String cardName = cardName(parentAcId);
        List<Button> buttons = new ArrayList<>();
        buttons.add(sabotageButton(game, cardPlayer, parentAcId));
        buttons.addAll(noSabotageButtons(game, cardPlayer, parentAcId));
        Msg reopenedText = withCard(
                Msg.of("ac.sabotage.ordered.reopened")
                        .with("gamePing", Arg.raw(game.getPing()))
                        .with("cancel", cancelName(game)),
                cardName);
        MessageHelper.sendOrderedSabotageWindowMessage(
                game.getMainGameChannel(),
                reopenedText.build(game),
                game,
                cardPlayer,
                List.of(),
                buttons,
                afterPost(game, reopened),
                parentAcId);
        sendCancelOffers(game, cardPlayer, parentAcId, cardName, reopened.isOpen());
    }

    private static void retireWindowMessage(Game game, String acId) {
        GameMessageManager.remove(game.getName(), GameMessageType.ACTION_CARD, acId)
                .ifPresent(messageId -> game.getMainGameChannel()
                        .editMessageComponentsById(messageId, List.<MessageTopLevelComponent>of())
                        .queue(Consumers.nop(), BotLogger::catchRestError));
    }

    private static boolean pressedBy(@Nullable GenericInteractionCreateEvent event, Player player) {
        return event != null && event.getUser().getId().equals(player.getUserID());
    }

    private static boolean canPay(Game game, Player canceller, @Nullable Player cardPlayer, String method) {
        return switch (method) {
            case SabotageEligibility.SABOTAGE -> findSabotage(game, canceller) != null;
            case SabotageEligibility.INSTINCT_TRAINING ->
                canceller.hasTech(AliasHandler.resolveTech("Instinct Training"));
            case SabotageEligibility.GHOST_PROTOCOL ->
                cardPlayer != null
                        && BeansMonumentHandler.canUseNetrunnersMonumentCancellation(game, canceller, cardPlayer);
            default -> true;
        };
    }

    private static void explainCannotPay(Game game, Player player, String method) {
        switch (method) {
            case SabotageEligibility.SABOTAGE ->
                MessageHelper.sendMessageToPlayerCardsInfoThread(
                        player, Msg.of("ac.sabotage.noneInHand").withPlayer(player, PlayerForm.REPRESENTATION));
            case SabotageEligibility.INSTINCT_TRAINING ->
                MessageHelper.sendMessageToPlayerCardsInfoThread(
                        player,
                        Msg.of("ac.sabotage.noInstinctTraining")
                                .with("twilight", Arg.yesNo(game.isTwilightsFallMode())));
            case SabotageEligibility.GHOST_PROTOCOL ->
                MessageHelper.sendMessageToChannel(
                        player.getCardsInfoThread(),
                        Msg.of("ac.sabotage.ghostProtocolUnavailable")
                                .withPlayer(player, PlayerForm.REPRESENTATION_NO_PING),
                        game);
            default -> {}
        }
    }

    @Nullable
    private static PlayableSabotage findSabotage(Game game, Player player) {
        for (Map.Entry<String, Integer> card : player.getActionCards().entrySet()) {
            if (isSabotageCard(card.getKey())) {
                return new PlayableSabotage(card.getKey(), String.valueOf(card.getValue()));
            }
        }
        if (!player.hasPlanet("garbozia")) return null;
        for (Map.Entry<String, Integer> card :
                ActionCardHelper.getGarboziaActionCards(game).entrySet()) {
            if (isSabotageCard(card.getKey())) {
                return new PlayableSabotage(card.getKey(), String.valueOf(card.getValue()));
            }
        }
        return null;
    }

    private static boolean isSabotageCard(String acId) {
        return acId.contains("sabo") || acId.contains("shatter");
    }

    static String findSabotageNumber(Game game, Player player) {
        PlayableSabotage sabotage = findSabotage(game, player);
        return sabotage == null ? null : sabotage.number();
    }

    static boolean payForCancel(
            @Nullable GenericInteractionCreateEvent event,
            Game game,
            Player canceller,
            @Nullable Player cardPlayer,
            String method) {
        switch (method) {
            case SabotageEligibility.WATCHER ->
                MessageHelper.sendMessageToChannelWithButtons(
                        canceller.getCorrectChannel(),
                        Msg.of("ac.sabotage.removeWatcher"),
                        Lang.of(canceller),
                        ButtonHelperModifyUnits.getRemoveThisTypeOfUnitButton(canceller, game, "mech", true));
            case SabotageEligibility.TRIUNE ->
                MessageHelper.sendMessageToChannelWithButtons(
                        canceller.getCorrectChannel(),
                        Msg.of("ac.sabotage.removeFighters"),
                        Lang.of(canceller),
                        ButtonHelperModifyUnits.getRemoveThisTypeOfUnitButton(canceller, game, "ff", true));
            case SabotageEligibility.INSTINCT_TRAINING -> {
                if (!canceller.hasTech(AliasHandler.resolveTech("Instinct Training"))) {
                    explainCannotPay(game, canceller, method);
                    return false;
                }
                if (!game.isTwilightsFallMode()) canceller.exhaustTech(AliasHandler.resolveTech("Instinct Training"));
                if (canceller.getStrategicCC() > 0) {
                    canceller.setStrategicCC(canceller.getStrategicCC() - 1);
                    ButtonHelperCommanders.resolveMuaatCommanderCheck(canceller, game, event);
                }
            }
            case SabotageEligibility.GHOST_PROTOCOL -> {
                if (cardPlayer == null
                        || !BeansMonumentHandler.resolveNetrunnersMonumentCancellation(game, canceller, cardPlayer)) {
                    explainCannotPay(game, canceller, method);
                    return false;
                }
            }
            default -> {}
        }
        return true;
    }

    static void applyCancellation(
            @Nullable GenericInteractionCreateEvent event,
            Game game,
            Player canceller,
            @Nullable Player cardPlayer,
            String cardName,
            String method) {
        recordCanceled(game, canceller, cardPlayer, cardName, method);
        if (cardPlayer != null) ActionCardPingButtonHandler.forgetPingedPlanet(game, cardPlayer);
        if (game.getGameStats().markLatestPlayCanceled(cardName)) {
            SabotageService.undoEffectsOfCanceledCard(game, cardPlayer, cardName);
            AgendaRiderHelper.reverseCanceledCard(game, canceller, cardPlayer, cardName);
            if ("Veto".equals(cardName) && cardPlayer != null && event instanceof ButtonInteractionEvent buttonEvent) {
                AgendaWhensAftersHelper.resumeWhenQueueAfterCanceledVeto(buttonEvent, game, cardPlayer);
            }
        }
        if ("Relitigate".equals(cardName) && cardPlayer != null) {
            RelitigateLLButtonHandler.onRelitigateSabotaged(game, cardPlayer);
        }
        EscapeClauseActionCardHandler.resolveSabotagedEscapeClause(event, game, cardPlayer, cardName);
        announceCancellation(game, canceller, cardPlayer, cardName, method);
    }

    private static void announceCancellation(
            Game game, Player canceller, @Nullable Player cardPlayer, String cardName, String method) {
        String gamePing = game.getPing();
        if (game.isFowMode()) {
            MessageHelper.sendMessageToChannel(
                    game.getActionsChannel(),
                    withCard(Msg.of("ac.sabotage.canceledFog").with("gamePing", Arg.raw(gamePing)), cardName),
                    game);
            return;
        }
        String target = cardPlayer == null ? "somebody" : cardPlayer.getRepresentationUnfogged();
        if (SabotageEligibility.GHOST_PROTOCOL.equals(method)) {
            MessageHelper.sendMessageToChannel(
                    game.getActionsChannel(),
                    withCard(Msg.of("ac.sabotage.canceledWithGhostProtocol"), cardName)
                            .with("gamePing", Arg.raw(gamePing))
                            .with("target", Arg.raw(target))
                            .withPlayer(canceller, PlayerForm.UNFOGGED),
                    game);
            return;
        }
        Msg canceled = withCard(Msg.of("ac.sabotage.canceled"), cardName)
                .with("gamePing", Arg.raw(gamePing))
                .with("targetKnown", Arg.yesNo(cardPlayer != null))
                .with("target", Arg.raw(target))
                .withPlayer(canceller, PlayerForm.UNFOGGED)
                .with("method", announcedMethod(method))
                .with("exhaust", announcedExhaust(game, method));
        MessageHelper.sendMessageToChannel(game.getActionsChannel(), canceled, game);
    }

    private static String announcedMethod(String method) {
        return switch (method) {
            case SabotageEligibility.WATCHER -> "watcher";
            case SabotageEligibility.TRIUNE -> "triune";
            case SabotageEligibility.INSTINCT_TRAINING -> "instinctTraining";
            case SabotageEligibility.SABOTAGE -> "sabotage";
            default -> "none";
        };
    }

    private static String announcedExhaust(Game game, String method) {
        if (!SabotageEligibility.INSTINCT_TRAINING.equals(method)) return "none";
        return game.isTwilightsFallMode() ? "twilight" : "yes";
    }

    private static void recordCanceled(
            Game game, Player canceller, @Nullable Player cardPlayer, String cardName, String method) {
        String targetFaction = cardPlayer == null ? null : cardPlayer.getFaction();
        GameSubEvent.CardCanceled canceled =
                new GameSubEvent.CardCanceled(targetFaction, cardName, canceller.getFaction(), method);
        if (GameEventDraft.stage(game, canceled)) return;
        Map<String, Object> payload = new HashMap<>();
        payload.put("cardName", cardName);
        payload.put("method", method);
        if (targetFaction != null) payload.put("targetFaction", targetFaction);
        GameEventService.commit(game, GameEventType.CARD_CANCELED, canceller, payload);
    }

    private static void revealSettled(Game game, SabotageWindow window) {
        List<String> newlySettled = window.revealNewlySettled();
        if (newlySettled.isEmpty()) return;
        windowMessageId(game, window).ifPresent(messageId -> reveal(game, messageId, newlySettled));
    }

    private static void reveal(Game game, String messageId, List<String> factions) {
        for (String faction : factions) {
            Player player = game.getPlayerFromColorOrFaction(faction);
            if (player == null) continue;
            Emoji emoji = Helper.getPlayerReactionEmoji(game, player, messageId);
            game.getMainGameChannel()
                    .addReactionById(messageId, emoji)
                    .queue(Consumers.nop(), BotLogger::catchRestError);
            GameMessageManager.addReaction(game.getName(), faction, messageId);
        }
    }

    private static Optional<SabotageWindow> childWindow(Game game, String parentAcId) {
        return game.getStoredValueMap().keySet().stream()
                .filter(key -> key.startsWith(WINDOW_KEY) && !key.startsWith(CLOSED_KEY))
                .map(key -> load(game, key.substring(WINDOW_KEY.length())))
                .filter(child -> child != null && parentAcId.equals(child.parentAcId()))
                .findFirst();
    }

    private static Optional<String> windowMessageId(Game game, SabotageWindow window) {
        return GameMessageManager.getOne(game.getName(), GameMessageType.ACTION_CARD, window.acId())
                .map(GameMessage::messageId);
    }

    private static void tellPrivately(
            @Nullable GenericInteractionCreateEvent event, Game game, Player player, Msg message) {
        if (event != null) {
            MessageHelper.sendEphemeralMessageToEventChannel(event, message, game);
        } else if (game.isFowMode()) {
            MessageHelper.sendPrivateMessageToPlayer(player, game, message);
        }
    }

    private static void save(Game game, SabotageWindow window) {
        game.setStoredValue(WINDOW_KEY + window.acId(), window.serialize());
    }

    private static void forget(Game game, SabotageWindow window) {
        game.removeStoredValue(WINDOW_KEY + window.acId());
    }

    private static void close(Game game, SabotageWindow window) {
        forget(game, window);
        game.setStoredValue(CLOSED_KEY + window.acId(), "closed");
    }

    private static String cardName(String acId) {
        if (ActionCardButtonRefs.isCardId(acId)) return ActionCardButtonRefs.cardName(acId);
        var card = Mapper.getActionCard(acId);
        return card == null ? acId : card.getName();
    }

    private static String cancelName(Game game) {
        return game.isTwilightsFallMode() ? "shatter" : "sabotage";
    }

    private static Msg withCard(Msg msg, String cardName) {
        return msg.with("card", Arg.raw(cardName));
    }
}
