package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.game.persistence.GameSnapshots;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitKey;
import ti4.model.UnitModel;

final class SimBoard {

    private final Game game;
    private final Tile tile;

    private SimBoard(Game game, Tile tile) {
        this.game = game;
        this.tile = tile;
    }

    static SimBoard copyOf(Game game, Tile tile, Player activePlayer) {
        Game copy = GameSnapshots.copy(game);
        copy.setActivePlayerID(activePlayer.getUserID());
        return new SimBoard(copy, copy.getTileByPosition(tile.getPosition()));
    }

    Game game() {
        return game;
    }

    Tile tile() {
        return tile;
    }

    UnitHolder space() {
        return tile.getUnitHolders().get(Constants.SPACE);
    }

    Planet planet(Planet original) {
        return tile.getUnitHolderFromPlanet(original.getName());
    }

    Player player(Player original) {
        return game.getPlayer(original.getUserID());
    }

    SimSideInput side(SimSideInput original) {
        return new SimSideInput(
                player(original.player()),
                original.unitCounts(),
                original.damagedCounts(),
                original.hypotheticals(),
                original.staged());
    }

    void placeShips(SimSideInput side) {
        if (side.staged()) {
            replaceShips(space(), player(side.player()), side.unitCounts());
        }
    }

    private void replaceShips(UnitHolder holder, Player player, Map<UnitModel, Integer> units) {
        for (UnitKey key : new ArrayList<>(holder.getUnitKeysForPlayer(player))) {
            UnitModel model = player.getUnitFromUnitKey(key);
            if (model != null && model.getIsShip()) {
                tile.removeUnit(holder.getName(), key, holder.getUnitCount(key));
            }
        }
        units.forEach((model, count) ->
                tile.addUnit(holder.getName(), Units.getUnitKey(model.getUnitType(), player.getColorID()), count));
    }
}
