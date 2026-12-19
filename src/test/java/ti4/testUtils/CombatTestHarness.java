package ti4.testUtils;

import java.util.HashSet;
import ti4.game.Game;
import ti4.game.Leader;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.model.FactionModel;
import ti4.model.MapPositionMapper;
import ti4.model.Mapper;
import ti4.service.player.PlayerColorService;

/**
 * Builds minimal in-memory {@link Game} states for combat tests: real players with their faction
 * setup (units, techs, unlocked leaders) and tiles with units, but no Discord objects. Extracted
 * from the combat roll payload renderer parity test so combat-simulator tests can drive the same
 * states through both the real roll path and the simulator's state mapping.
 *
 * <p><b>Two player kits.</b> {@link #player(String)} comes fully kitted: the faction's starting
 * techs are applied <i>and</i> all of its faction techs are researched — which grants faction
 * unit upgrades, e.g. Sol owns a sustaining Advanced Carrier II, not the printed base carrier —
 * and breakthroughs and leaders are unlocked. {@link #pristinePlayer(String)} is the printed
 * baseline: same faction identity, units, abilities and home planets, but <b>no technology
 * researched at all</b> and nothing unlocked. Pick the kit that matches what the test is
 * measuring, and pick fixture units accordingly when a test needs a unit without some property.
 */
public final class CombatTestHarness {

    public final Game game = new Game();

    public CombatTestHarness() {
        game.newGameSetup();
        game.setName("Combat Test Harness");
        game.setCcNPlasticLimit(false);
    }

    /**
     * A fully kitted player: faction setup plus every faction technology researched, the faction's
     * starting technologies applied, and its breakthrough and leaders unlocked. See
     * {@link #pristinePlayer(String)} for the printed-baseline alternative, and the class javadoc
     * for how the two kits differ.
     */
    public Player player(String faction) {
        FactionModel model = Mapper.getFaction(faction);
        Player player = game.addPlayer(model.getAlias(), model.getFactionName());
        player.setFaction(game, faction);
        player.setFactionEmoji("<" + faction + ">");
        player.setColor(PlayerColorService.getPreferredColor(player));
        player.setUnitsOwned(new HashSet<>(model.getUnits()));
        player.addBreakthrough(model.getBreakthrough());
        player.setBreakthroughUnlocked(model.getBreakthrough(), true);
        player.setCommoditiesBase(model.getCommodities());
        player.setPlanets(model.getHomePlanets());
        player.setFactionTechs(model.getFactionTech());
        if (model.getStartingTech() != null) {
            player.setTechs(model.getStartingTech());
        }
        for (String tech : player.getFactionTechs()) {
            player.addTech(tech);
        }
        for (Leader leader : player.getLeaders()) {
            leader.setLocked(false);
        }
        return player;
    }

    /**
     * A <b>printed-baseline</b> player — the bot's image of a default ti4calc {@code Participant}
     * ({@code unitUpgrades: {}}, {@code battleEffects: {}}). It carries the faction's identity,
     * emoji, colour, owned units, abilities, home planets and the <i>list</i> of technologies it is
     * allowed to research, and nothing that has to be earned in play.
     *
     * <p>Concretely, versus {@link #player(String)} this omits three kitting steps, each of which
     * would otherwise leak an effect into a combat the test never declared:
     *
     * <ul>
     *   <li><b>No faction technologies researched.</b> {@code setFactionTechs} still records what
     *       the faction <i>may</i> research, but {@code addTech} is never called, so the faction
     *       unit upgrades those techs grant are not owned: a pristine Sol flies {@code sol_carrier}
     *       (Advanced Carrier I — no Sustain Damage), not the kitted {@code sol_carrier2}.
     *   <li><b>No starting technologies applied.</b> This is the subtle one: Letnev starts with
     *       {@code amd} + {@code ps}, Jol-Nar with those plus {@code st} + {@code nm}, Sol with
     *       {@code amd} + {@code nm}, and
     *       {@code SimEffectDetector} / {@code combat_modifiers.json} read researched techs
     *       directly — a pristine player that carried them would silently shift Space Cannon
     *       thresholds and grant bonus dice.
     *   <li><b>Nothing unlocked.</b> Leaders keep the lock state {@code initLeaders} gives them —
     *       agents start unlocked, commanders and heroes locked, exactly as at setup — where the
     *       kitted player force-unlocks all three; and the breakthrough, if the faction has one, is
     *       added locked. Both matter because the auto-effect detectors key on unlocked leader and
     *       breakthrough state.
     * </ul>
     *
     * <p>Research on top of this baseline with {@link #researchTech(Player, String)}, which is the
     * only supported way to turn a technology on: it is the same {@code Player.addTech} the real
     * bot uses, so a unit-upgrade tech swaps the owned unit model exactly as it does in play.
     *
     * <p>Unlike {@link #player(String)} this may be called twice for the same faction — the two
     * players get distinct user ids — which is what lets a fixture put the same (deliberately
     * inert) faction on both sides of a battle.
     */
    public Player pristinePlayer(String faction) {
        FactionModel model = Mapper.getFaction(faction);
        Player player = game.addPlayer(nextUserId(model.getAlias()), model.getFactionName());
        player.setFaction(game, faction);
        player.setFactionEmoji("<" + faction + ">");
        player.setColor(PlayerColorService.getPreferredColor(player));
        player.setUnitsOwned(new HashSet<>(model.getUnits()));
        if (model.getBreakthrough() != null) {
            // addBreakthrough registers it LOCKED; pristine deliberately never unlocks it.
            player.addBreakthrough(model.getBreakthrough());
        }
        player.setCommoditiesBase(model.getCommodities());
        player.setPlanets(model.getHomePlanets());
        player.setFactionTechs(model.getFactionTech());
        return player;
    }

    /**
     * Researches one technology, through the real {@code Player.addTech} — so a unit-upgrade tech
     * swaps the player's owned unit model the same way it does in play, whatever model the data
     * resolves that tech to ({@code ac2} replaces Sol's Advanced Carrier I with its Advanced
     * Carrier II, and {@code Mapper.getUnitModelByTechUpgrade}'s unordered {@code findFirst} is
     * what picks between same-tech models — which is exactly the behaviour a test wants pinned
     * rather than bypassed). Throws on an id the data does not know,
     * because {@code addTech} silently ignores one and a fixture built on a typo would test nothing.
     *
     * @param player the player to research on, typically from {@link #pristinePlayer(String)}
     * @param techId the technology's data id, e.g. {@code "da"}, {@code "nes"}, {@code "x89c4"}
     */
    public static void researchTech(Player player, String techId) {
        if (Mapper.getTech(techId) == null) {
            throw new IllegalArgumentException("Unknown technology id '" + techId + "'");
        }
        player.addTech(techId);
        if (!player.hasTech(techId)) {
            throw new IllegalStateException("Technology '" + techId + "' did not stick on " + player.getFaction());
        }
    }

    /** A user id not yet taken in this game; {@code Game.addPlayer} keys its map on it. */
    private String nextUserId(String alias) {
        String userId = alias;
        for (int suffix = 2; game.getPlayer(userId) != null; suffix++) {
            userId = alias + "-" + suffix;
        }
        return userId;
    }

    public Tile tile(String tileId) {
        return tile(tileId, getNextPosition());
    }

    /**
     * Places a tile at an explicit position, for tests that need controlled adjacency (standard
     * positions: {@code 000} center, ring 1 {@code 101}-{@code 106} around it, ...). Like
     * {@link #tile(String)}, the most recently created tile becomes the active system — create
     * the battle tile last, or set the active system explicitly.
     */
    public Tile tile(String tileId, String position) {
        Tile tile = new Tile(tileId, position);
        game.setTile(tile);
        game.setActiveSystem(tile.getPosition());
        return tile;
    }

    public static void add(Tile tile, Player player, UnitType unitType, int count) {
        tile.addUnit(Constants.SPACE, Units.getUnitKey(unitType, player.getColorID()), count);
    }

    /** Places units on a named planet of the tile (ground-combat twin of {@link #add}). */
    public static void add(Tile tile, String planetName, Player player, UnitType unitType, int count) {
        tile.addUnit(planetName, Units.getUnitKey(unitType, player.getColorID()), count);
    }

    /**
     * Marks units on a holder as damaged (Sustain Damage spent). {@code holderName} is a planet
     * name or {@link Constants#SPACE}; the units must already be on the holder.
     */
    public static void damage(Tile tile, String holderName, Player player, UnitType unitType, int count) {
        tile.addUnitDamage(holderName, Units.getUnitKey(unitType, player.getColorID()), count);
    }

    private String getNextPosition() {
        for (String position : MapPositionMapper.getTilePositions()) {
            if (game.getTileByPosition(position) == null) return position;
        }
        return null;
    }
}
