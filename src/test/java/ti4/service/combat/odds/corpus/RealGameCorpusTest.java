package ti4.service.combat.odds.corpus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import ti4.game.Game;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.persistence.TestGameHarness;
import ti4.helpers.ButtonHelper;
import ti4.helpers.ButtonHelperModifyUnits;
import ti4.helpers.Constants;
import ti4.helpers.FoWHelper;
import ti4.helpers.Storage;
import ti4.json.JsonMapperManager;
import ti4.service.combat.odds.CombatOddsService;
import ti4.service.combat.odds.GroundOddsRequest;
import ti4.service.combat.odds.OddsRequest;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.SimSideInput;
import ti4.testUtils.BaseTi4Test;
import tools.jackson.databind.JsonNode;

/**
 * The milestone-9 real-game regression corpus: every checked-in saved game under {@code
 * DB_PATH/maps} is loaded, swept for combat scenarios, run through the odds pipeline on pinned
 * seeds, and compared against a checked-in golden file. Saves auto-enroll — dropping a new
 * {@code .txt} under {@code src/test/resources/maps} adds it to the sweep with zero code changes
 * (see {@code src/test/resources/combat-odds/corpus/README.md} for the two-step golden drop).
 *
 * <p>What this guards, in order of how loudly it fails:
 *
 * <ol>
 *   <li><b>Save-format rot.</b> {@code GameLoadService.readGame} returns {@code null} on a parse
 *       failure and {@code GameManager.warmup()} swallows that silently, so a save-format change
 *       that stops reading old files is otherwise invisible to the suite. The load canaries turn
 *       it into a failure.
 *   <li><b>Silent scenario loss.</b> The golden records exactly which combats each save yields;
 *       a save that stops producing one (or starts producing an extra) fails just as hard as a
 *       changed number, because a vanished combat is a regression in the enumeration mirrors
 *       (({@link #combatStartCombatants} and friends, which track {@code StartCombatService})), not a harmless diff.
 *   <li><b>Numeric drift.</b> Exact golden equality on the {@code (attackerWins, defenderWins,
 *       draws)} integer triple of every scenario — the sim is deterministic given a seed, so any
 *       change to mapping, modifiers, effect detection or the engine's roll consumption order
 *       moves these numbers.
 * </ol>
 *
 * <p>Deliberately <b>never</b> touches {@code CombatRollService}: the real roller's {@code _best_}
 * die placement iterates identity-hashed state, so its output is not reproducible across JVM runs
 * and cannot be pinned. Everything asserted here comes from the sim/odds side, whose orderings are
 * value-based ({@code UnitModel} is a Lombok {@code @Data} type and the state mapper sorts groups
 * by {@code (cost, id)}).
 */
class RealGameCorpusTest extends BaseTi4Test {

    /**
     * Iterations per scenario. Small next to the production 30k default because the corpus runs
     * dozens of scenarios per save on every build and the goldens pin exact counts, not
     * confidence intervals — precision buys nothing here, only wall time.
     */
    private static final int ITERATIONS = 2000;

    /**
     * Fixed seed base; each scenario runs on {@code SEED_BASE ^ scenarioId.hashCode()}. The
     * scenario id is deliberately the only per-scenario ingredient: {@link TestGameHarness} copies
     * each save under a random name, so anything derived from the loaded game's name would reseed
     * on every run.
     */
    private static final long SEED_BASE = 0x5EEDC0DEL;

    /**
     * Cap on planner-tier tiles per save. Bounds CI time, not correctness — the tier exists to
     * guarantee nonzero coverage on quiet saves, and a dozen hypothetical battles do that. Raising
     * it only adds scenarios (and requires refreshing every golden).
     */
    private static final int MAX_PLANNER_TILES = 12;

    /** The planner tier's hypothetical attacking fleet, as async unit ids. */
    private static final Map<String, Integer> PLANNER_FLEET = Map.of("dn", 2, "ff", 3);

    /** The landing tier's hypothetical landing party, as async unit ids. */
    private static final Map<String, Integer> LANDING_PARTY = Map.of("gf", 4, "mf", 1);

    private static final String PRINT_GOLDENS_PROPERTY = "combat.corpus.printGoldens";
    private static final String GOLDEN_CLASSPATH_DIR = "/combat-odds/corpus/";
    private static final String GOLDEN_SOURCE_DIR = "src/test/resources/combat-odds/corpus/";
    private static final String GOLDEN_SUFFIX = ".golden.json";

    /**
     * Every saved game at the top level of the games directory, by name. Read through
     * {@link Storage} rather than a hardcoded path so the sweep follows {@code DB_PATH} wherever
     * it points (surefire sets it to {@code ./src/test/resources}). Directories — notably
     * {@code maps/undo} — are skipped.
     */
    static List<String> corpusGameNames() {
        File[] entries = Storage.getGamesDirectory().listFiles();
        if (entries == null) {
            return List.of();
        }
        return Arrays.stream(entries)
                .filter(File::isFile)
                .map(File::getName)
                .filter(name -> name.endsWith(Constants.TXT))
                .map(name -> name.substring(0, name.length() - Constants.TXT.length()))
                .sorted()
                .toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corpusGameNames")
    void savedGameReproducesItsGoldenCombatOdds(String sourceGameName) {
        try (TestGameHarness harness = TestGameHarness.fromSourceGame(sourceGameName)) {
            Game game = harness.load();

            assertNotNull(
                    game,
                    "Saved game '" + sourceGameName + "' no longer loads — GameLoadService.readGame returned null,"
                            + " which the bot's warmup path swallows silently. The save format changed"
                            + " incompatibly, or the save is corrupt.");
            assertTrue(
                    game.getRealPlayers().size() >= 2,
                    "Saved game '" + sourceGameName + "' loaded with fewer than two real players ("
                            + game.getRealPlayers().size() + ") — it parsed, but not into a usable game.");
            assertFalse(
                    game.getTileMap().isEmpty(),
                    "Saved game '" + sourceGameName + "' loaded with an empty tile map — it parsed, but not into a"
                            + " usable map.");

            List<Scenario> scenarios = sweep(game);

            if (Boolean.getBoolean(PRINT_GOLDENS_PROPERTY)) {
                printGolden(sourceGameName, scenarios);
                Assumptions.abort("-D" + PRINT_GOLDENS_PROPERTY + "=true: printed goldens, skipped golden equality");
            }
            assertGoldensMatch(sourceGameName, scenarios);
        }
    }

    // ----------------------------------------------------------------------------------------
    // Scenario sweep
    // ----------------------------------------------------------------------------------------

    /** One swept scenario's pinned tallies. */
    private record Scenario(String id, int attackerWins, int defenderWins, int draws) {

        List<Integer> counts() {
            return List.of(attackerWins, defenderWins, draws);
        }
    }

    /**
     * Enumerates and runs every scenario the save yields, in a fixed order: tiles by position
     * string, planets by name, players by faction. Four tiers, each independently able to be
     * empty — a mid-game save with no live combat still gets planner and landing coverage.
     */
    private static List<Scenario> sweep(Game game) {
        List<Tile> tiles = game.getTileMap().values().stream()
                .sorted(Comparator.comparing(Tile::getPosition))
                .toList();
        List<Player> players = game.getRealPlayers().stream()
                .sorted(Comparator.comparing(Player::getFaction, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(Player::getUserID, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        List<Scenario> scenarios = new ArrayList<>();
        sweepRealSpaceCombats(game, tiles, scenarios);
        sweepRealGroundCombats(game, tiles, scenarios);
        sweepPlannerTier(game, tiles, players, scenarios);
        sweepLandingTier(game, tiles, players, scenarios);
        assertUniqueIds(scenarios);
        return scenarios;
    }

    /**
     * Live space combats: every tile whose combat-start mirror derives an attacker/defender pair,
     * computed rounds-only — the mid-combat surface's compute, because openers have already
     * resolved onto the board the sides are read from.
     */
    private static void sweepRealSpaceCombats(Game game, List<Tile> tiles, List<Scenario> scenarios) {
        for (Tile tile : tiles) {
            Optional<Combatants> combatants = combatStartCombatants(game, tile);
            if (combatants.isEmpty()) continue;
            Combatants pair = combatants.get();
            String id = "space:" + tile.getPosition();
            OddsRequest request = new OddsRequest(
                    game,
                    tile,
                    SimSideInput.fromTile(tile, pair.attacker()),
                    SimSideInput.fromTile(tile, pair.defender()));
            CombatOddsService.OddsOutcome outcome =
                    CombatOddsService.computeCombatRoundsOnly(request, ITERATIONS, rngFor(id));
            scenarios.add(record(id, outcome.spec(), outcome.result()));
        }
    }

    /**
     * Live ground combats: every contested planet, computed both ways — rounds-only (the
     * mid-ground-combat surface) and as a full invasion with no declared options (the openered
     * leg: Bombardment, Space Cannon Defence, Harrow). Two ids per planet, because the two
     * mappings exercise disjoint halves of the ground pipeline.
     */
    private static void sweepRealGroundCombats(Game game, List<Tile> tiles, List<Scenario> scenarios) {
        for (Tile tile : tiles) {
            List<Planet> contested = contestedGroundPlanets(game, tile).stream()
                    .sorted(Comparator.comparing(Planet::getName))
                    .toList();
            for (Planet planet : contested) {
                Optional<Combatants> combatants = groundCombatCombatants(game, planet);
                if (combatants.isEmpty()) continue;
                Combatants pair = combatants.get();
                GroundOddsRequest request = new GroundOddsRequest(
                        game,
                        tile,
                        planet,
                        SimSideInput.fromPlanet(tile, planet, pair.attacker()),
                        SimSideInput.fromPlanet(tile, planet, pair.defender()),
                        CombatSimStateMapper.InvasionOptions.NONE);

                String roundsId = "ground:" + tile.getPosition() + ":" + planet.getName();
                CombatOddsService.GroundOddsOutcome rounds =
                        CombatOddsService.computeGroundRoundsOnly(request, ITERATIONS, rngFor(roundsId));
                scenarios.add(record(roundsId, rounds.spec(), rounds.result()));

                String invasionId = "invasion:" + tile.getPosition() + ":" + planet.getName();
                CombatOddsService.GroundOddsOutcome invasion =
                        CombatOddsService.computeInvasion(request, ITERATIONS, rngFor(invasionId));
                scenarios.add(record(invasionId, invasion.spec(), invasion.result()));
            }
        }
    }

    /**
     * Hypothetical space battles — the planner's pre-move question, and the tier that guarantees
     * a quiet save still covers the opener-aware compute. For the first {@link #MAX_PLANNER_TILES}
     * tiles held by exactly one real player, the next player in faction order attacks with a fixed
     * fleet.
     */
    private static void sweepPlannerTier(Game game, List<Tile> tiles, List<Player> players, List<Scenario> scenarios) {
        if (players.size() < 2) return;
        int planned = 0;
        for (Tile tile : tiles) {
            if (planned >= MAX_PLANNER_TILES) break;
            Player holder = soleShipOwner(game, tile, players);
            if (holder == null) continue;
            Player attacker = players.get((players.indexOf(holder) + 1) % players.size());
            planned++;
            String id = "planner:" + tile.getPosition() + ":" + attacker.getFaction();
            OddsRequest request = new OddsRequest(
                    game,
                    tile,
                    SimSideInput.hypothetical(attacker, PLANNER_FLEET),
                    SimSideInput.fromTile(tile, holder));
            CombatOddsService.OddsOutcome outcome = CombatOddsService.compute(request, ITERATIONS, rngFor(id));
            scenarios.add(record(id, outcome.spec(), outcome.result()));
        }
    }

    /**
     * The landing preview's hypothetical invasion, on the first planet (in sweep order) that
     * opposes some invader — {@link #landingDefender} yields either a ground-force
     * holder or, on a structures-only planet, the owner whose Space Cannon Defence still fires.
     * One scenario per save: this tier is a smoke test of the landing assembly, not a sweep.
     */
    private static void sweepLandingTier(Game game, List<Tile> tiles, List<Player> players, List<Scenario> scenarios) {
        for (Tile tile : tiles) {
            List<Planet> planets = tile.getPlanetUnitHolders().stream()
                    .sorted(Comparator.comparing(Planet::getName))
                    .toList();
            for (Planet planet : planets) {
                for (Player invader : players) {
                    Optional<Player> defender = landingDefender(game, planet, invader);
                    if (defender.isEmpty()) continue;
                    String id = "landing:" + tile.getPosition() + ":" + planet.getName();
                    GroundOddsRequest request = new GroundOddsRequest(
                            game,
                            tile,
                            planet,
                            SimSideInput.hypotheticalGround(invader, LANDING_PARTY),
                            SimSideInput.fromPlanet(tile, planet, defender.get()),
                            CombatSimStateMapper.InvasionOptions.NONE);
                    CombatOddsService.GroundOddsOutcome outcome =
                            CombatOddsService.computeInvasion(request, ITERATIONS, rngFor(id));
                    scenarios.add(record(id, outcome.spec(), outcome.result()));
                    return;
                }
            }
        }
    }

    /**
     * The one real player with ships in the tile's space area, or {@code null} when the count is
     * not exactly one. Reads through the same helper the combat-start mirror uses, then narrows to
     * real players so a dummy/neutral holder never becomes a planner defender.
     */
    private static Player soleShipOwner(Game game, Tile tile, List<Player> realPlayers) {
        List<Player> owners = ButtonHelper.getPlayersWithShipsInTheSystem(game, tile).stream()
                .filter(realPlayers::contains)
                .toList();
        return owners.size() == 1 ? owners.getFirst() : null;
    }

    private static SplittableRandom rngFor(String scenarioId) {
        return new SplittableRandom(SEED_BASE ^ scenarioId.hashCode());
    }

    // ----------------------------------------------------------------------------------------
    // Per-scenario invariants
    // ----------------------------------------------------------------------------------------

    /**
     * Checks the shape of one outcome — the assertions that must hold for every battle regardless
     * of what the goldens say — and returns its pinned triple.
     */
    private static Scenario record(String id, CombatSimStateMapper.SimBattleSpec spec, CombatSimResult result) {
        assertEquals(ITERATIONS, result.iterations(), id + ": iterations");
        assertProbability(id + ": attacker win probability", result.attackerWinProbability());
        assertProbability(id + ": defender win probability", result.defenderWinProbability());
        assertProbability(id + ": draw probability", result.drawProbability());
        assertEquals(
                1.0,
                result.attackerWinProbability() + result.defenderWinProbability() + result.drawProbability(),
                1e-9,
                id + ": outcome probabilities must sum to 1");
        assertHistogram(
                id + ": attacker",
                result.attackerSurvivorCounts(),
                spec.attackerUnits().size());
        assertHistogram(
                id + ": defender",
                result.defenderSurvivorCounts(),
                spec.defenderUnits().size());
        return new Scenario(id, result.attackerWins(), result.defenderWins(), result.draws());
    }

    private static void assertProbability(String label, double probability) {
        assertTrue(probability >= 0.0 && probability <= 1.0, label + " out of [0,1]: " + probability);
    }

    private static void assertHistogram(String label, int[] counts, int unitCount) {
        assertEquals(unitCount + 1, counts.length, label + " survivor histogram length");
        long total = 0;
        for (int count : counts) {
            total += count;
        }
        assertEquals(ITERATIONS, total, label + " survivor histogram must sum to iterations");
    }

    private static void assertUniqueIds(List<Scenario> scenarios) {
        Set<String> seen = new LinkedHashSet<>();
        for (Scenario scenario : scenarios) {
            assertTrue(seen.add(scenario.id()), "duplicate scenario id in the sweep: " + scenario.id());
        }
    }

    // ----------------------------------------------------------------------------------------
    // Goldens
    // ----------------------------------------------------------------------------------------

    /**
     * Compares the sweep against the checked-in golden, collecting every discrepancy before
     * failing so one run tells the whole story. A missing scenario, an extra golden entry and a
     * changed triple are all failures; the message always ends with the exact file to paste.
     */
    private static void assertGoldensMatch(String gameName, List<Scenario> scenarios) {
        String rendered = renderGolden(scenarios);
        String goldenBody = readGolden(gameName);
        if (goldenBody == null) {
            fail("No golden file for corpus game '" + gameName + "'. Create " + goldenSourcePath(gameName)
                    + " with exactly:\n" + rendered);
        }

        JsonNode root = JsonMapperManager.basic().readTree(goldenBody);
        JsonNode goldenScenarios = root.path("scenarios");
        List<String> problems = new ArrayList<>();
        if (root.path("iterations").asInt() != ITERATIONS) {
            problems.add("golden was recorded at " + root.path("iterations").asInt() + " iterations, the suite runs "
                    + ITERATIONS);
        }

        Set<String> sweptIds = new LinkedHashSet<>();
        for (Scenario scenario : scenarios) {
            sweptIds.add(scenario.id());
            JsonNode entry = goldenScenarios.path(scenario.id());
            if (entry.isMissingNode()) {
                problems.add("new scenario not in the golden: " + scenario.id() + " -> " + scenario.counts());
                continue;
            }
            List<Integer> golden = new ArrayList<>();
            entry.forEach(value -> golden.add(value.asInt()));
            if (!golden.equals(scenario.counts())) {
                problems.add("changed odds for " + scenario.id() + ": golden " + golden + ", now " + scenario.counts());
            }
        }
        for (String goldenId : goldenScenarios.propertyNames()) {
            if (!sweptIds.contains(goldenId)) {
                problems.add("scenario vanished from the save's sweep: " + goldenId
                        + " (a combat the enumeration no longer finds is a regression, not a diff)");
            }
        }

        if (!problems.isEmpty()) {
            fail("Combat-odds corpus regression on '" + gameName + "':\n  - " + String.join("\n  - ", problems)
                    + "\n\nIf every change above is intended, replace " + goldenSourcePath(gameName) + " with:\n"
                    + rendered);
        }
    }

    private static void printGolden(String gameName, List<Scenario> scenarios) {
        System.out.println("===== combat-odds corpus golden: " + goldenSourcePath(gameName) + " =====");
        System.out.println(renderGolden(scenarios));
        System.out.println("===== end " + goldenSourcePath(gameName) + " =====");
    }

    private static String renderGolden(List<Scenario> scenarios) {
        Map<String, List<Integer>> byId = new LinkedHashMap<>();
        for (Scenario scenario : scenarios) {
            byId.put(scenario.id(), scenario.counts());
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("iterations", ITERATIONS);
        root.put("scenarios", byId);
        return JsonMapperManager.basic().writerWithDefaultPrettyPrinter().writeValueAsString(root);
    }

    private static String goldenSourcePath(String gameName) {
        return GOLDEN_SOURCE_DIR + gameName + GOLDEN_SUFFIX;
    }

    /** The checked-in golden's contents, or {@code null} when the game has no golden yet. */
    private static String readGolden(String gameName) {
        String resource = GOLDEN_CLASSPATH_DIR + gameName + GOLDEN_SUFFIX;
        try (InputStream stream = RealGameCorpusTest.class.getResourceAsStream(resource)) {
            if (stream == null) {
                return null;
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read golden resource: " + resource, e);
        }
    }

    /** The two sides of a combat that would (or did) start. */
    private record Combatants(Player attacker, Player defender) {}

    /**
     * Mirrors {@code StartCombatService.spaceCombatCheck}'s combatant derivation: the active
     * player when among those with ships in the system (else the first such player) attacks the
     * first non-allied other player with ships there.
     */
    private static Optional<Combatants> combatStartCombatants(Game game, Tile tile) {
        List<Player> playersWithShipsInSystem = ButtonHelper.getPlayersWithShipsInTheSystem(game, tile);
        if (playersWithShipsInSystem.size() <= 1) {
            return Optional.empty();
        }
        Player attacker = playersWithShipsInSystem.contains(game.getActivePlayer())
                ? game.getActivePlayer()
                : playersWithShipsInSystem.getFirst();
        return playersWithShipsInSystem.stream()
                .filter(other -> attacker != other && !attacker.isPlayerMemberOfAlliance(other))
                .findFirst()
                .map(defender -> new Combatants(attacker, defender));
    }

    /**
     * Mirrors {@code StartCombatService}'s ground-combat pair derivation: players with ground
     * forces on the planet in player order (skipping allies of the first), the active player
     * preferred as attacker and the planet's controller as defender.
     */
    private static Optional<Combatants> groundCombatCombatants(Game game, Planet planet) {
        List<Player> playersWithGF = new ArrayList<>();
        for (Player player : game.getRealPlayersNDummies()) {
            if (ButtonHelperModifyUnits.doesPlayerHaveGfOnPlanet(planet, player)
                    && (playersWithGF.isEmpty()
                            || !playersWithGF.getFirst().getAllianceMembers().contains(player.getFaction()))) {
                playersWithGF.add(player);
            }
        }
        if (playersWithGF.size() < 2) {
            return Optional.empty();
        }
        Player attacker = playersWithGF.get(0);
        Player defender = playersWithGF.get(1);
        Player active = game.getActivePlayer();
        if (active != null && playersWithGF.contains(active)) {
            attacker = active;
            if (defender == attacker) {
                defender = playersWithGF.getFirst();
            }
        }
        for (Player player : playersWithGF) {
            if (player.getPlanets().contains(planet.getName()) && player != attacker) {
                defender = player;
            }
        }
        return Optional.of(new Combatants(attacker, defender));
    }

    private static List<Planet> contestedGroundPlanets(Game game, Tile tile) {
        return tile.getPlanetUnitHolders().stream()
                .filter(planet -> groundCombatCombatants(game, planet).isPresent())
                .toList();
    }

    /**
     * The first non-allied other player with ground forces on the planet, or failing that the
     * first with any units there (a structures-only planet whose Space Cannon Defence still
     * fires).
     */
    private static Optional<Player> landingDefender(Game game, Planet planet, Player invader) {
        Player structuresOwner = null;
        for (Player player : game.getRealPlayersNDummies()) {
            if (player == invader || invader.isPlayerMemberOfAlliance(player)) {
                continue;
            }
            if (ButtonHelperModifyUnits.doesPlayerHaveGfOnPlanet(planet, player)) {
                return Optional.of(player);
            }
            if (structuresOwner == null && FoWHelper.playerHasUnitsOnPlanet(player, planet)) {
                structuresOwner = player;
            }
        }
        return Optional.ofNullable(structuresOwner);
    }
}
