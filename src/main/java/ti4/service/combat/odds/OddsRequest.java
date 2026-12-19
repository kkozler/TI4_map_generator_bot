package ti4.service.combat.odds;

import ti4.game.Game;
import ti4.game.Tile;
import ti4.service.combat.sim.SimSideInput;

public record OddsRequest(Game game, Tile tile, SimSideInput attacker, SimSideInput defender) {}
