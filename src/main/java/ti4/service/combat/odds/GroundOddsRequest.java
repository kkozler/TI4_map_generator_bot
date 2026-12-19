package ti4.service.combat.odds;

import java.util.Objects;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Tile;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;

public record GroundOddsRequest(
        Game game,
        Tile tile,
        Planet planet,
        SimSideInput attacker,
        SimSideInput defender,
        CombatSimStateMapper.InvasionOptions options) {
    public GroundOddsRequest {
        Objects.requireNonNull(options, "options");
    }

    public GroundOddsRequest(Game game, Tile tile, Planet planet, SimSideInput attacker, SimSideInput defender) {
        this(game, tile, planet, attacker, defender, CombatSimStateMapper.InvasionOptions.NONE);
    }
}
