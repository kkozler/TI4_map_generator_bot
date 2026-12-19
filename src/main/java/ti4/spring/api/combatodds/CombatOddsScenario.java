package ti4.spring.api.combatodds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.game.persistence.GameSnapshots;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitKey;
import ti4.helpers.Units.UnitType;
import ti4.model.Mapper;
import ti4.model.TechnologyModel;
import ti4.service.combat.odds.CombatOddsService;

record CombatOddsScenario(
        Game game,
        Tile tile,
        Planet planet,
        Player attacker,
        Player defender,
        PerSide<List<CombatOddsOptions.Tech>> techs) {

    static CombatOddsScenario of(Game original, CombatOddsRequest request) {
        if (original.isFowMode()) {
            throw CombatOddsRefusedException.unprocessable("Combat odds are not available in Fog of War games.");
        }
        if (request.scope() == null) throw CombatOddsRefusedException.badRequest("A combat scope is required.");
        if (request.attacker() == null || request.defender() == null) {
            throw CombatOddsRefusedException.badRequest("Both an attacker and a defender are required.");
        }
        Tile originalTile = request.position() == null ? null : original.getTileByPosition(request.position());
        if (originalTile == null) throw CombatOddsRefusedException.badRequest("The system is not on the map.");
        Player originalAttacker = player(original, request.attacker().faction());
        Player originalDefender = player(original, request.defender().faction());
        if (originalAttacker == originalDefender) {
            throw CombatOddsRefusedException.badRequest("The attacker and the defender must be different players.");
        }
        planet(originalTile, request);

        Game game = GameSnapshots.copy(original);
        Tile tile = game.getTileByPosition(originalTile.getPosition());
        Planet planet = planet(tile, request);
        Player attacker = game.getPlayer(originalAttacker.getUserID());
        Player defender = game.getPlayer(originalDefender.getUserID());
        PerSide<List<CombatOddsOptions.Tech>> techs =
                new PerSide<>(techCatalog(game, attacker), techCatalog(game, defender));
        applyTechs(attacker, request.attacker().techs(), techs.attacker());
        applyTechs(defender, request.defender().techs(), techs.defender());
        applyPds(tile, pdsPlanet(tile, planet), attacker, request.attacker().pds());
        applyPds(tile, pdsPlanet(tile, planet), defender, request.defender().pds());
        return new CombatOddsScenario(game, tile, planet, attacker, defender, techs);
    }

    private static Planet planet(Tile tile, CombatOddsRequest request) {
        if (request.scope() == CombatOddsScope.SPACE) return null;
        Planet planet = request.planet() == null ? null : tile.getUnitHolderFromPlanet(request.planet());
        if (planet == null) throw CombatOddsRefusedException.badRequest("The planet is not in that system.");
        return planet;
    }

    private static Player player(Game game, String faction) {
        Player player = faction == null ? null : game.getPlayerFromColorOrFaction(faction);
        if (player == null || !player.isRealPlayer()) {
            throw CombatOddsRefusedException.badRequest("No player plays " + faction + " in this game.");
        }
        return player;
    }

    private static List<CombatOddsOptions.Tech> techCatalog(Game game, Player player) {
        Set<String> othersFactionTechs = new HashSet<>();
        for (Player other : game.getRealPlayers()) {
            if (other != player) othersFactionTechs.addAll(other.getFactionTechs());
        }
        othersFactionTechs.removeAll(player.getFactionTechs());
        Set<String> ids = new LinkedHashSet<>(player.getTechs());
        for (String id : game.getTechnologyDeck()) {
            if (!othersFactionTechs.contains(id)) ids.add(id);
        }
        List<CombatOddsOptions.Tech> catalog = new ArrayList<>();
        for (String id : ids) {
            TechnologyModel tech = Mapper.getTech(id);
            if (tech == null) continue;
            catalog.add(new CombatOddsOptions.Tech(
                    id, tech.getName(), player.getTechs().contains(id), tech.isUnitUpgrade()));
        }
        catalog.sort(Comparator.comparing(CombatOddsOptions.Tech::name).thenComparing(CombatOddsOptions.Tech::id));
        return List.copyOf(catalog);
    }

    private static void applyTechs(Player player, List<String> wanted, List<CombatOddsOptions.Tech> catalog) {
        if (wanted == null) return;
        Set<String> known = new HashSet<>();
        catalog.forEach(tech -> known.add(tech.id()));
        for (String id : wanted) {
            if (!known.contains(id)) throw CombatOddsRefusedException.badRequest("Unknown technology: " + id + ".");
        }
        Set<String> target = new LinkedHashSet<>(wanted);
        for (String id : new ArrayList<>(player.getTechs())) {
            if (!target.contains(id)) player.removeTech(id);
        }
        for (String id : target) {
            if (player.getTechs().contains(id)) continue;
            player.getTechs().add(id);
            player.ownUnitUpgradeOf(id);
        }
    }

    private static UnitHolder pdsPlanet(Tile tile, Planet planet) {
        if (planet != null) return planet;
        return tile.getPlanetUnitHolders().stream().findFirst().orElse(null);
    }

    private static void applyPds(Tile tile, UnitHolder target, Player player, Integer pds) {
        if (pds == null || target == null) return;
        if (pds < 0 || pds > CombatOddsService.MAX_UNITS_PER_TYPE) {
            throw CombatOddsRefusedException.badRequest(
                    "PDS counts must be between 0 and " + CombatOddsService.MAX_UNITS_PER_TYPE + ".");
        }
        UnitKey key = Units.getUnitKey(UnitType.Pds, player.getColorID());
        for (UnitHolder holder : tile.getPlanetUnitHolders()) {
            int count = holder.getUnitCount(key);
            if (count > 0) tile.removeUnit(holder.getName(), key, count);
        }
        if (pds > 0) tile.addUnit(target.getName(), key, pds);
    }
}
