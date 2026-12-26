package ti4.service.actioncard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import ti4.game.Game;
import ti4.game.Player;
import ti4.testUtils.BaseTi4Test;

class SabotageOrderTest extends BaseTi4Test {

    @Test
    void actionPhaseStartsWithTheActivePlayerAndSkipsTheCardPlayer() {
        Game game = new Game();
        Player sol = createPlayer(game, "1", "sol", "red", 1);
        Player hacan = createPlayer(game, "2", "hacan", "blue", 2);
        createPlayer(game, "3", "jolnar", "green", 3);
        createPlayer(game, "4", "xxcha", "yellow", 4);
        game.setPhaseOfGame("action");
        game.setActivePlayerID(hacan.getUserID());

        // LRR 1.19: initiative order, beginning with the active player.
        assertThat(SabotageOrder.responderFactions(game, sol)).containsExactly("hacan", "jolnar", "xxcha");
        assertThat(SabotageOrder.responderFactions(game, hacan)).containsExactly("jolnar", "xxcha", "sol");
    }

    @Test
    void agendaPhaseStartsWithTheSpeaker() {
        Game game = new Game();
        createPlayer(game, "1", "sol", "red", 1);
        Player hacan = createPlayer(game, "2", "hacan", "blue", 2);
        Player jolnar = createPlayer(game, "3", "jolnar", "green", 3);
        createPlayer(game, "4", "xxcha", "yellow", 4);
        game.setPhaseOfGame("agenda");
        game.setSpeakerUserID(jolnar.getUserID());

        // LRR 1.20: speaker, then clockwise.
        assertThat(SabotageOrder.responderFactions(game, hacan)).containsExactly("jolnar", "xxcha", "sol");
    }

    private static Player createPlayer(Game game, String userId, String faction, String color, int strategyCard) {
        Player player = game.addPlayer(userId, "user" + userId);
        player.setFaction(faction);
        player.setColor(color);
        player.addSC(strategyCard);
        return player;
    }
}
