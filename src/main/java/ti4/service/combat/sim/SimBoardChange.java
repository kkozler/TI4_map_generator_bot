package ti4.service.combat.sim;

import ti4.game.Game;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.model.AttachmentModel;
import ti4.model.Mapper;

public sealed interface SimBoardChange {

    void apply(Game game, Tile tile, Player player);

    record UnlockLeader(String leader) implements SimBoardChange {
        public void apply(Game game, Tile tile, Player player) {
            player.getLeader(leader).ifPresent(held -> held.setLocked(false));
        }
    }

    record Attach(String planet, String attachment) implements SimBoardChange {
        public void apply(Game game, Tile tile, Player player) {
            AttachmentModel model = Mapper.getAttachmentInfo(attachment);
            if (model == null || tile.getUnitHolderFromPlanet(planet) == null) return;
            tile.addToken(model.getImagePath(), planet);
        }
    }
}
