package ti4.service.combat.odds.whatif;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ti4.game.Game;
import ti4.game.Player;
import ti4.model.ActionCardModel;
import ti4.model.DeckModel;
import ti4.model.LeaderModel;
import ti4.model.Mapper;

public sealed interface SwitchSource {

    Player player();

    List<String> actionCards();

    boolean holdsPromissory(String alias);

    boolean leaderReady(String alias);

    boolean techReady(String alias);

    int optionCap();

    static SwitchSource hand(Player player) {
        return new Hand(player);
    }

    static SwitchSource catalog(Game game, Player player) {
        return new Catalog(game, player, oneAliasPerCardName(game));
    }

    record Hand(Player player) implements SwitchSource {
        public List<String> actionCards() {
            return player.getPlayableActionCards();
        }

        public boolean holdsPromissory(String alias) {
            return player.hasPlayablePromissoryInHand(alias);
        }

        public boolean leaderReady(String alias) {
            return player.hasLeaderUnlocked(alias) && player.hasUnexhaustedLeader(alias);
        }

        public boolean techReady(String alias) {
            return player.hasTechReady(alias);
        }

        public int optionCap() {
            return WhatIfToggles.MAX_OPTIONS;
        }
    }

    record Catalog(Game game, Player player, List<String> actionCards) implements SwitchSource {
        public boolean holdsPromissory(String alias) {
            return game.getRealPlayers().stream()
                    .anyMatch(other ->
                            other != player && other.getPromissoryNotesOwned().contains(alias));
        }

        public boolean leaderReady(String alias) {
            LeaderModel leader = Mapper.getLeader(alias);
            if (leader != null && "agent".equalsIgnoreCase(leader.getType())) {
                return game.getRealPlayers().stream().anyMatch(other -> other.hasLeader(alias));
            }
            return player.hasLeader(alias);
        }

        public boolean techReady(String alias) {
            return player.hasTech(alias);
        }

        public int optionCap() {
            return Integer.MAX_VALUE;
        }
    }

    private static List<String> oneAliasPerCardName(Game game) {
        DeckModel deck = Mapper.getDecks().get(game.getAcDeckID());
        if (deck == null) return List.of();
        Map<String, String> aliasByName = new LinkedHashMap<>();
        for (String alias : deck.getNewDeck()) {
            ActionCardModel card = Mapper.isValidActionCard(alias) ? Mapper.getActionCard(alias) : null;
            if (card != null) aliasByName.putIfAbsent(card.getName(), alias);
        }
        return List.copyOf(aliasByName.values());
    }
}
