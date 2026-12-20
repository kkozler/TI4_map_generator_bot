package ti4.service.combat.sim;

import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.model.UnitModel;

public record SimEffectContext(
        Game game,
        Tile tile,
        Planet planet,
        Player player,
        Player opponent,
        Map<UnitModel, Integer> composition,
        boolean ground,
        boolean openersIncluded,
        boolean attacking) {

    public static SimEffectContext space(
            Game game, Tile tile, Player player, Map<UnitModel, Integer> composition, boolean openersIncluded) {
        return new SimEffectContext(game, tile, null, player, null, composition, false, openersIncluded, false);
    }

    public static SimEffectContext ground(
            Game game,
            Planet planet,
            Player player,
            Player opponent,
            Map<UnitModel, Integer> composition,
            boolean openersIncluded) {
        return new SimEffectContext(game, null, planet, player, opponent, composition, true, openersIncluded, false);
    }
}
