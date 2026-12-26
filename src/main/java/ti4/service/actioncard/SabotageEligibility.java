package ti4.service.actioncard;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.experimental.UtilityClass;
import ti4.discord.interactions.buttons.handlers.unit.monuments.BeansMonumentHandler;
import ti4.game.Game;
import ti4.game.Player;
import ti4.helpers.ActionCardHelper;
import ti4.helpers.ButtonHelper;
import ti4.helpers.ButtonHelperFactionSpecific;
import ti4.helpers.Helper;

@UtilityClass
public class SabotageEligibility {

    public static final String SABOTAGE = "ac";
    public static final String INSTINCT_TRAINING = "xxcha";
    public static final String WATCHER = "empy";
    public static final String TRIUNE = "tf";
    public static final String GHOST_PROTOCOL = "netrunners";

    public static Set<String> visibleCancelMethods(Game game, Player cardPlayer, String acId, Player responder) {
        Set<String> methods = new LinkedHashSet<>();
        if (responder == cardPlayer || SabotageService.isShameixBaneCancellationBlocked(responder, cardPlayer)) {
            return methods;
        }
        if (!ActionCardHelper.isSabotageOrShatter(acId)
                && SabotageService.couldFeasiblyPlaySabotageCard(responder, game)) {
            methods.add(SABOTAGE);
        }
        if (canOfferInstinctTraining(responder)) methods.add(INSTINCT_TRAINING);
        if (canOfferWatcher(game, cardPlayer, responder)) methods.add(WATCHER);
        if (canOfferTriune(game, cardPlayer, responder)) methods.add(TRIUNE);
        if (BeansMonumentHandler.canUseNetrunnersMonumentCancellation(game, responder, cardPlayer)) {
            methods.add(GHOST_PROTOCOL);
        }
        return methods;
    }

    public static boolean mightCancel(Game game, Player cardPlayer, String acId, Player responder) {
        return !visibleCancelMethods(game, cardPlayer, acId, responder).isEmpty();
    }

    public static boolean canCancel(Game game, Player cardPlayer, String acId, Player responder) {
        Set<String> methods = visibleCancelMethods(game, cardPlayer, acId, responder);
        if (methods.remove(SABOTAGE) && SabotageService.mayHoldSabotageCard(responder, game)) return true;
        return !methods.isEmpty();
    }

    public static List<String> factionsUnableToCancel(
            Game game, Player cardPlayer, String acId, List<String> responderFactions) {
        return responderFactions.stream()
                .filter(faction -> {
                    Player responder = game.getPlayerFromColorOrFaction(faction);
                    return responder == null || !mightCancel(game, cardPlayer, acId, responder);
                })
                .toList();
    }

    public static boolean canOfferInstinctTraining(Player responder) {
        return responder.hasTechReady("it") && responder.getStrategicCC() > 0;
    }

    public static boolean canOfferWatcher(Game game, Player cardPlayer, Player responder) {
        return responder.hasUnit("empyrean_mech")
                && ButtonHelperFactionSpecific.isNextToEmpyMechs(game, cardPlayer, responder)
                && !ButtonHelper.isLawInPlay(game, "articles_war");
    }

    public static boolean canOfferTriune(Game game, Player cardPlayer, Player responder) {
        return responder == Helper.getPlayerFromUnit(game, "tf-triune")
                && ButtonHelperFactionSpecific.isNextToTriunes(game, cardPlayer, responder);
    }
}
