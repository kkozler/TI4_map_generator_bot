package ti4.service.actioncard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import ti4.game.Game;
import ti4.game.Player;
import ti4.testUtils.BaseTi4Test;

class SabotageEligibilityTest extends BaseTi4Test {

    @Test
    void aSabotageCanOnlyBeAnsweredByNonCardCancels() {
        Game game = new Game();
        Player saboteur = createPlayer(game, "1", "sol", "red");
        Player responder = createPlayer(game, "2", "hacan", "blue");
        responder.setActionCard("sabo2");

        assertThat(SabotageEligibility.visibleCancelMethods(game, saboteur, "sabo1", responder))
                .doesNotContain(SabotageEligibility.SABOTAGE);
        assertThat(SabotageEligibility.canCancel(game, saboteur, "sabo1", responder))
                .isFalse();
    }

    @Test
    void instinctTrainingCanAnswerASabotage() {
        Game game = new Game();
        Player saboteur = createPlayer(game, "1", "sol", "red");
        Player xxcha = createPlayer(game, "2", "xxcha", "green");
        xxcha.addTech("it");
        xxcha.setStrategicCC(1);

        assertThat(SabotageEligibility.visibleCancelMethods(game, saboteur, "sabo1", xxcha))
                .containsExactly(SabotageEligibility.INSTINCT_TRAINING);
    }

    @Test
    void instinctTrainingWithoutAStrategyTokenIsNotACancel() {
        Game game = new Game();
        Player saboteur = createPlayer(game, "1", "sol", "red");
        Player xxcha = createPlayer(game, "2", "xxcha", "green");
        xxcha.addTech("it");
        xxcha.setStrategicCC(0);

        assertThat(SabotageEligibility.mightCancel(game, saboteur, "sabo1", xxcha))
                .isFalse();
    }

    @Test
    void theCardPlayerCannotCancelTheirOwnCard() {
        Game game = new Game();
        Player cardPlayer = createPlayer(game, "1", "sol", "red");
        cardPlayer.setActionCard("sabo1");

        assertThat(SabotageEligibility.mightCancel(game, cardPlayer, "ac_card", cardPlayer))
                .isFalse();
    }

    private static Player createPlayer(Game game, String userId, String faction, String color) {
        Player player = game.addPlayer(userId, "user" + userId);
        player.setFaction(faction);
        player.setColor(color);
        return player;
    }
}
