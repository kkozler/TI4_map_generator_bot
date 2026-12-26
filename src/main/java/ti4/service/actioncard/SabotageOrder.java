package ti4.service.actioncard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import lombok.experimental.UtilityClass;
import org.apache.commons.lang3.StringUtils;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.Helper;

@UtilityClass
public class SabotageOrder {

    public static List<String> responderFactions(Game game, Player cardPlayer) {
        List<Player> ordered = new ArrayList<>(phaseOrder(game));
        for (Player player : game.getRealPlayers()) {
            if (!ordered.contains(player)) ordered.add(player);
        }
        return ordered.stream()
                .filter(Player::isRealPlayer)
                .filter(player -> player != cardPlayer)
                .map(Player::getFaction)
                .distinct()
                .toList();
    }

    private static List<Player> phaseOrder(Game game) {
        String phase = StringUtils.defaultString(game.getPhaseOfGame()).toLowerCase(Locale.ROOT);
        boolean actionPhase = phase.startsWith("action");
        if (!actionPhase && !phase.startsWith("status")) {
            return Helper.getSpeakerOrFullPriorityOrder(game);
        }
        List<Player> initiative = game.getActionPhaseTurnOrder();
        Player activePlayer = game.getActivePlayer();
        if (actionPhase && activePlayer != null && initiative.contains(activePlayer)) {
            Collections.rotate(initiative, -initiative.indexOf(activePlayer));
        }
        return initiative;
    }
}
