package ti4.discord.interactions.buttons.handlers.actioncards;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

import java.util.Optional;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import ti4.discord.interactions.buttons.ids.SabotageButtonIds;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.ActionCardHelper;
import ti4.helpers.ButtonHelper;
import ti4.message.GameMessage;
import ti4.message.GameMessageManager;
import ti4.message.GameMessageType;
import ti4.message.MessageHelper;
import ti4.testUtils.BaseTi4Test;

// Sol (active, initiative 3) plays Mining Initiative. Hacan (5) decides before Jol-Nar (7). Jol-Nar holds a
// Sabotage; Hacan holds Instinct Training, which can also cancel that Sabotage.
class SabotageWindowFlowTest extends BaseTi4Test {

    private static final String CARD = "mining_initiative";
    private static final String CARD_MESSAGE = "111";
    private static final String SABOTAGE = "sabo1";
    private static final String SABOTAGE_MESSAGE = "222";

    private Game game;
    private Player sol;
    private Player hacan;
    private Player jolnar;
    private MockedStatic<GameMessageManager> messages;
    private MockedStatic<ActionCardHelper> cards;
    private MockedStatic<MessageHelper> helper;
    private MockedStatic<ButtonHelper> buttons;

    @BeforeEach
    void setUp() {
        game = new Game();
        game.setName("sabotage-window-flow-test");
        sol = addPlayer("200000000000000001", "sol", "blue", 3);
        hacan = addPlayer("200000000000000002", "hacan", "yellow", 5);
        jolnar = addPlayer("200000000000000003", "jolnar", "purple", 7);
        game.setPhaseOfGame("action");
        game.setActivePlayerID(sol.getUserID());
        hacan.addTech("it");
        hacan.setStrategicCC(2);
        hacan.setActionCard("plagiarize", 5);
        jolnar.setActionCard(SABOTAGE, 1);
        jolnar.setActionCard("plague", 6);

        messages = mockStatic(GameMessageManager.class);
        postedAs(CARD_MESSAGE, CARD);
        postedAs(SABOTAGE_MESSAGE, SABOTAGE);
        cards = mockStatic(ActionCardHelper.class, CALLS_REAL_METHODS);
        cards.when(() -> ActionCardHelper.playAC(any(), any(), any(), anyString(), any()))
                .thenAnswer(call -> {
                    Player player = call.getArgument(2);
                    player.removeActionCard(Integer.parseInt(call.getArgument(3)));
                    SabotageWindowFlow.open(game, player, SABOTAGE);
                    return null;
                });
        helper = mockStatic(MessageHelper.class);
        buttons = mockStatic(ButtonHelper.class);

        game.getGameStats().recordAcPlay("Mining Initiative", sol);
        SabotageWindowFlow.open(game, sol, CARD);
    }

    @AfterEach
    void tearDown() {
        buttons.close();
        helper.close();
        cards.close();
        messages.close();
    }

    @Test
    void aCancelWaitsBehindAnUndecidedPlayer() {
        cancel(jolnar, "ac", CARD, sol);

        assertThat(jolnar.getActionCards()).containsKey(SABOTAGE);
        assertThat(cardIsCanceled()).isFalse();
        assertThat(SabotageWindowFlow.load(game, CARD).queuedMethod("jolnar")).isEqualTo("ac");
    }

    @Test
    void theQueuedCancelIsPlayedWhenThePlayerAheadDeclines() {
        cancel(jolnar, "ac", CARD, sol);
        decline(hacan, CARD_MESSAGE);

        assertThat(jolnar.getActionCards()).doesNotContainKey(SABOTAGE);
        assertThat(SabotageWindowFlow.load(game, CARD).isPending()).isTrue();
        assertThat(cardIsCanceled()).isFalse();
    }

    @Test
    void theCardIsCanceledOnceNobodyAnswersTheSabotage() {
        cancel(jolnar, "ac", CARD, sol);
        decline(hacan, CARD_MESSAGE);
        pass(hacan, SABOTAGE);

        assertThat(cardIsCanceled()).isTrue();
        assertThat(SabotageWindowFlow.load(game, CARD)).isNull();
        assertThat(SabotageWindowFlow.load(game, SABOTAGE)).isNull();
    }

    @Test
    void instinctTrainingOnTheSabotageReopensTheCard() {
        cancel(jolnar, "ac", CARD, sol);
        decline(hacan, CARD_MESSAGE);
        cancel(hacan, "xxcha", SABOTAGE, jolnar);

        assertThat(hacan.getStrategicCC()).isEqualTo(1);
        assertThat(hacan.getExhaustedTechs()).contains("it");
        assertThat(cardIsCanceled()).isFalse();
        assertThat(SabotageWindowFlow.load(game, SABOTAGE)).isNull();
        assertThat(SabotageWindowFlow.load(game, CARD).round()).isEqualTo(1);
        assertThat(SabotageWindowFlow.load(game, CARD).isPending()).isFalse();
        assertThat(SabotageWindowFlow.isUndecided(game, CARD, hacan)).isTrue();
        assertThat(SabotageWindowFlow.isUndecided(game, CARD, jolnar)).isTrue();
        helper.verify(() -> MessageHelper.sendOrderedSabotageWindowMessage(
                any(), contains("can be canceled again"), eq(game), eq(sol), anyList(), anyList(), any(), eq(CARD)));
    }

    @Test
    void theReopenedWindowClosesWhenEveryoneDeclines() {
        cancel(jolnar, "ac", CARD, sol);
        decline(hacan, CARD_MESSAGE);
        cancel(hacan, "xxcha", SABOTAGE, jolnar);
        messages.when(() -> GameMessageManager.getOne(anyString(), eq(GameMessageType.ACTION_CARD), eq(CARD)))
                .thenReturn(Optional.empty());

        decline(jolnar, CARD_MESSAGE);
        assertThat(SabotageWindowFlow.load(game, CARD)).isNotNull();
        decline(hacan, CARD_MESSAGE);

        assertThat(SabotageWindowFlow.load(game, CARD)).isNull();
        assertThat(cardIsCanceled()).isFalse();
    }

    @Test
    void aClosedWindowRefusesALateCancel() {
        decline(hacan, CARD_MESSAGE);
        messages.when(() -> GameMessageManager.getOne(anyString(), eq(GameMessageType.ACTION_CARD), eq(CARD)))
                .thenReturn(Optional.empty());
        decline(jolnar, CARD_MESSAGE);

        cancel(jolnar, "ac", CARD, sol);

        cards.verify(() -> ActionCardHelper.playAC(any(), any(), any(), anyString(), any()), never());
        assertThat(cardIsCanceled()).isFalse();
    }

    private Player addPlayer(String userId, String faction, String color, int strategyCard) {
        Player player = game.addPlayer(userId, faction);
        player.setFaction(faction);
        player.setColor(color);
        player.addSC(strategyCard);
        return player;
    }

    private void postedAs(String messageId, String acId) {
        GameMessage message = new GameMessage(messageId, GameMessageType.ACTION_CARD, 0, acId);
        messages.when(() -> GameMessageManager.getOne(game.getName(), messageId))
                .thenReturn(Optional.of(message));
    }

    private void cancel(Player player, String method, String acId, Player cardPlayer) {
        ActionCardButtonHandler.sabotage(
                pressBy(player, CARD_MESSAGE),
                player,
                SabotageButtonIds.format(method, acId, cardPlayer.getFaction()),
                game);
    }

    private void decline(Player player, String messageId) {
        ActionCardButtonHandler.noSabotage(pressBy(player, messageId), game, player);
    }

    private void pass(Player player, String acId) {
        SabotageWindowFlow.passOnCancel(pressBy(player, SABOTAGE_MESSAGE), game, player, "saboWindowPass_" + acId);
    }

    private static ButtonInteractionEvent pressBy(Player player, String messageId) {
        ButtonInteractionEvent event = mock(ButtonInteractionEvent.class);
        User user = mock(User.class);
        when(user.getId()).thenReturn(player.getUserID());
        when(event.getUser()).thenReturn(user);
        when(event.getMessageId()).thenReturn(messageId);
        return event;
    }

    private boolean cardIsCanceled() {
        return game.getGameStats().getActionCardPlays().getFirst().isCanceled();
    }
}
