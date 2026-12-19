package ti4.service.combat.sim;

import java.util.LinkedHashMap;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.ButtonHelper;
import ti4.helpers.Units.UnitKey;
import ti4.model.UnitModel;
import ti4.service.actioncard.DisableService;
import ti4.service.combat.CombatRollType;
import ti4.service.combat.sim.SimOpenerSelectionHelper.ShooterCollection;

final class SimInvasionSelectionHelper {

    private SimInvasionSelectionHelper() {}

    static ShooterCollection collectBombardmentShooters(SimBoard board, Player attacker) {
        ShooterCollection shooters = SimOpenerSelectionHelper.collectRollingUnits(
                board, board.space(), new SimSideInput(attacker, Map.of(), Map.of()), CombatRollType.bombardment);
        return new ShooterCollection(Map.of(), shooters.unbound());
    }

    static ShooterCollection collectScdShooters(SimBoard board, Planet planet, SimSideInput defender) {
        return SimOpenerSelectionHelper.collectRollingUnits(board, planet, defender, CombatRollType.SpaceCannonDefence);
    }

    static boolean isScdBlocked(Game game, Tile tile, Player attacker) {
        return attacker.hasTech("l4")
                || attacker.hasTech("l4_br")
                || ButtonHelper.doesPlayerHaveFSHere("netrunners_flagship", attacker, tile);
    }

    static SimBombardmentBlock bombardmentBlock(
            SimBoard board, Planet planet, SimSideInput attacker, SimSideInput defender) {
        Game game = board.game();
        boolean conventionsBlocked =
                planet.getPlanetTypes().contains("cultural") && ButtonHelper.isLawInPlay(game, "conventions");
        boolean shieldUp = hasActiveShieldSource(board, planet, defender) && !bypassesShield(board, attacker.player());
        return new SimBombardmentBlock(shieldUp, conventionsBlocked);
    }

    private static boolean bypassesShield(SimBoard board, Player attacker) {
        if (board.game().playerHasLeaderUnlockedOrAlliance(attacker, "l1z1xcommander")) {
            return true;
        }
        return unitsOnTile(board.tile(), attacker).keySet().stream().anyMatch(UnitModel::getDisablesPlanetaryShield);
    }

    private static boolean hasActiveShieldSource(SimBoard board, Planet planet, SimSideInput defender) {
        Player player = defender.player();
        Map<UnitModel, Integer> sources = new LinkedHashMap<>(unitsOn(planet, player));
        defender.unitCounts().forEach((model, count) -> sources.merge(model, count, Integer::sum));
        return sources.keySet().stream()
                .anyMatch(model -> model.getPlanetaryShield()
                        && !DisableService.losesPdsAbilities(board.game(), board.tile(), player, model));
    }

    private static Map<UnitModel, Integer> unitsOnTile(Tile tile, Player player) {
        Map<UnitModel, Integer> units = new LinkedHashMap<>();
        tile.getUnitHolders()
                .values()
                .forEach(holder ->
                        unitsOn(holder, player).forEach((model, count) -> units.merge(model, count, Integer::sum)));
        return units;
    }

    private static Map<UnitModel, Integer> unitsOn(UnitHolder holder, Player player) {
        Map<UnitModel, Integer> units = new LinkedHashMap<>();
        for (UnitKey key : holder.getUnitKeysForPlayer(player)) {
            UnitModel model = player.getUnitFromUnitKey(key);
            if (model != null) {
                units.merge(model, holder.getUnitCount(key), Integer::sum);
            }
        }
        return units;
    }
}
