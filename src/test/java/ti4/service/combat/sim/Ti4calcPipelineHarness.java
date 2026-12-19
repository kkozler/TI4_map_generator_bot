package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.helpers.Units;
import ti4.helpers.Units.UnitType;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.testUtils.CombatTestHarness;

/**
 * Builds the bot-side game state a PIPELINE-tier {@link Ti4calcFixture} describes, and maps it —
 * the shared setup behind {@code Ti4calcPipelineFixtureTest} (spec golden + statistics) and
 * {@code Ti4calcServiceMirrorTest} (the service compute must equal the direct one). One builder so
 * the two suites cannot drift into testing subtly different battles.
 *
 * <p>Three setup decisions are load-bearing and are made here rather than left to callers:
 *
 * <ul>
 *   <li><b>Pristine players.</b> Both sides are {@link CombatTestHarness#pristinePlayer} — the
 *       printed baseline, nothing researched, nothing unlocked — so the fixture's {@code techs}
 *       list is a complete statement of what is on. The kitted {@code player(...)} would research
 *       every faction tech AND apply the faction's starting techs, and
 *       {@link SimEffectDetector} reads researched techs directly, so a kitted Letnev would arrive
 *       carrying Antimass Deflectors and Plasma Scoring into a battle whose fixture declares
 *       neither.
 *   <li><b>The battle tile is created last.</b> {@code CombatTestHarness.tile} sets the active
 *       system to whatever it just created, and several modifier conditions read it. There is only
 *       ever one tile here, so "last" is trivially satisfied — but it is stated because adding a
 *       second tile above this line would silently move the active system.
 *   <li><b>An active player is always set.</b> {@code CombatModHelper}'s {@code opponent_tech}
 *       block (Antimass Deflectors and its homebrew twins) applies only when the rolling player or
 *       its opponent is the game's active player — as is always true when the step really fires,
 *       since an opener resolves during the active player's tactical action. Without it,
 *       {@code pipe-06-antimass} would map an unmodified Space Cannon threshold and disagree with
 *       ti4calc for a reason that has nothing to do with either engine.
 * </ul>
 */
final class Ti4calcPipelineHarness {

    private Ti4calcPipelineHarness() {}

    /**
     * A built pipeline fixture: the game state, both sides' mapped inputs, and the mapped spec.
     *
     * @param harness the game state, for tests that need to reach {@code Game} directly
     * @param tile the battle tile, also the game's active system
     * @param planet the tile's planet — the invaded planet, or the PDS's home in a space fixture
     * @param attackerPlayer the attacking player
     * @param defenderPlayer the defending player
     * @param attacker the attacking side's mapper input, carrying any declared what-if state
     * @param defender the defending side's mapper input
     * @param spec the mapped battle
     */
    record Built(
            CombatTestHarness harness,
            Tile tile,
            Planet planet,
            Player attackerPlayer,
            Player defenderPlayer,
            SimSideInput attacker,
            SimSideInput defender,
            SimBattleSpec spec) {

        Game game() {
            return harness.game;
        }
    }

    /** Builds and maps {@code fixture}; throws if it carries no {@code botSetup}. */
    static Built build(Ti4calcFixture fixture) {
        Ti4calcFixture.BotSetup setup = fixture.botSetup();
        if (setup == null) {
            throw new IllegalArgumentException(fixture.id() + " carries no botSetup and is not a pipeline fixture");
        }
        CombatTestHarness harness = new CombatTestHarness();
        Player attackerPlayer = pristine(harness, setup.attacker(), fixture);
        Player defenderPlayer = pristine(harness, setup.defender(), fixture);

        // Created last on purpose — see the class javadoc.
        Tile tile = harness.tile(setup.tile());
        UnitHolder planetHolder = tile.getUnitHolders().get(setup.planet());
        if (!(planetHolder instanceof Planet planet)) {
            throw new IllegalStateException(fixture.id() + ": tile " + setup.tile() + " has no planet named '"
                    + setup.planet() + "'; its holders are "
                    + tile.getUnitHolders().keySet());
        }
        place(fixture, tile, attackerPlayer, setup.attacker(), setup.planet());
        place(fixture, tile, defenderPlayer, setup.defender(), setup.planet());

        harness.game.setActivePlayerID(setup.isActive(true) ? attackerPlayer.getUserID() : defenderPlayer.getUserID());

        SimSideInput attacker = sideInput(setup, true, tile, planet, attackerPlayer);
        SimSideInput defender = sideInput(setup, false, tile, planet, defenderPlayer);
        SimBattleSpec spec = switch (setup.surface()) {
            case SPACE_WITH_OPENERS ->
                CombatSimStateMapper.mapSpaceCombatWithOpeners(harness.game, tile, attacker, defender);
            case INVASION ->
                CombatSimStateMapper.mapInvasion(
                        harness.game,
                        tile,
                        planet,
                        attacker,
                        defender,
                        new CombatSimStateMapper.InvasionOptions(setup.disableDeclared(), setup.blitzDeclared()));
        };
        return new Built(harness, tile, planet, attackerPlayer, defenderPlayer, attacker, defender, spec);
    }

    private static Player pristine(CombatTestHarness harness, Ti4calcFixture.BotSide side, Ti4calcFixture fixture) {
        Player player = harness.pristinePlayer(side.faction());
        if (player == null) {
            throw new IllegalStateException(fixture.id() + ": unknown bot faction alias '" + side.faction() + "'");
        }
        for (String tech : side.techs()) {
            CombatTestHarness.researchTech(player, tech);
        }
        return player;
    }

    /**
     * Places one side's units. Async ids are resolved by the bot's own
     * {@code Units.findUnitType}, and the two holder maps are walked in sorted key order so the
     * board is built identically run to run — the mapper sorts its groups by (cost, unit id)
     * anyway, but a deterministic board keeps any future holder-order-sensitive rule honest.
     */
    private static void place(
            Ti4calcFixture fixture, Tile tile, Player player, Ti4calcFixture.BotSide side, String planetName) {
        placeInto(fixture, tile, player, side.space(), Constants.SPACE);
        placeInto(fixture, tile, player, side.planet(), planetName);
    }

    private static void placeInto(
            Ti4calcFixture fixture, Tile tile, Player player, Map<String, Integer> units, String holderName) {
        for (Map.Entry<String, Integer> entry : new TreeMap<>(units).entrySet()) {
            UnitType unitType = Units.findUnitType(entry.getKey());
            if (unitType == null) {
                throw new IllegalStateException(fixture.id() + ": '" + entry.getKey() + "' is not a bot async unit id");
            }
            tile.addUnit(holderName, Units.getUnitKey(unitType, player.getColorID()), entry.getValue());
        }
    }

    /**
     * One side's mapper input: the real board selection for the fixture's surface, plus any
     * declared what-if state. Direct Hit is a played action card with no board state at all and
     * Graviton's real declaration writes a stored value the sim must never write, so both reach the
     * mapping the way the milestone-6/7 toggle layer sends them — through
     * {@link SimHypotheticals}.
     */
    private static SimSideInput sideInput(
            Ti4calcFixture.BotSetup setup, boolean attacking, Tile tile, Planet planet, Player player) {
        Ti4calcFixture.BotSide side = setup.side(attacking);
        SimSideInput input = setup.surface() == Ti4calcFixture.Surface.INVASION
                ? SimSideInput.fromPlanet(tile, planet, player)
                : SimSideInput.fromTile(tile, player);
        if (!side.hasHypotheticals()) {
            return input;
        }
        List<SimEffect> effects = new ArrayList<>();
        if (side.directHitCharges() > 0) {
            effects.add(new SimEffect.DirectHit(side.directHitCharges()));
        }
        return input.withHypotheticals(
                new SimHypotheticals(List.of(), effects, SustainPolicy.RISK_DIRECT_HIT, side.gravitonDeclared()));
    }
}
