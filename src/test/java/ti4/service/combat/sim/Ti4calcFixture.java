package ti4.service.combat.sim;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;
import ti4.json.JsonMapperManager;
import tools.jackson.databind.JsonNode;

/**
 * One frozen ti4calc oracle fixture, parsed from {@code src/test/resources/combat-odds/ti4calc}.
 * The corpus, its schema and its invariants are documented in that directory's {@code README.md};
 * this type is the Java-side mirror of that schema and nothing more — it deliberately does no
 * translation into engine terms (that is {@link Ti4calcFixtureTranslator}) and no statistics
 * (that is {@code Ti4calcFixtureAgreementTest}).
 *
 * <p>Two traps from the corpus are handled here rather than left to every reader:
 *
 * <ul>
 *   <li><b>The survivor histograms are keyed by fleet-composition strings, not by counts.</b>
 *       {@code "D-D-"} is <i>two</i> damaged dreadnoughts, because a trailing {@code -} is a
 *       damage marker suffixed to the preceding unit's character. {@link #decodeSurvivors} turns
 *       a key into the list of units it describes; {@link #comparableSurvivorBins} turns a whole
 *       histogram into count bins.
 *   <li><b>ti4calc's survivor strings list units the bot's side does not contain, and which units
 *       those are depends on the place.</b> {@code getBattleResultUnitString}
 *       ({@code core/battleResult.ts:4-24}) filters out only {@code other}, so it reports every
 *       unit a participant still holds regardless of whether that unit could fight where the
 *       battle happened. In space that means surviving PDS ({@code "ppCfff"}); on the ground it
 *       means the bombarding ships and the defending PDS ({@code "DDiiii"}, {@code "piii"}).
 *       {@link #comparableSurvivorBins(Map, String, String)} is therefore place-aware: it counts
 *       only the characters the bot models as units in that place and rejects the rest loudly if
 *       they are not a documented non-participant. Both engines agree a side left with only
 *       non-participants is dead, so dropping them cannot turn a loss into a win — see
 *       {@code DIVERGENCES.md#survivor-histogram-shape} and
 *       {@code DIVERGENCES.md#kill-order-ground}.
 * </ul>
 *
 * <p>The histograms are also <b>winner-only</b>: ti4calc records survivors for the winning side
 * only and records nothing at all on a draw, so {@code sum(attackerSurvivers) == attacker}
 * exactly. The bot's {@link CombatSimResult} histograms are unconditional, which is why the
 * comparator only ever compares bins {@code k >= 1}.
 *
 * @param id stable identifier, equal to the source filename without {@code .json}
 * @param description prose statement of what the fixture exercises
 * @param place ti4calc's {@code Place} — {@code "space"} or {@code "ground"}
 * @param attacker the attacking side's setup
 * @param defender the defending side's setup
 * @param result ti4calc's raw {@code BattleReport} counts
 * @param generator provenance of the run that produced {@code result}
 * @param divergence the catalogued divergence this fixture knowingly straddles, or {@code null}
 *     when it straddles none (the normal case); a comparator skips the statistical comparison for
 *     a fixture that carries one
 * @param engineComparable whether {@link Ti4calcFixtureTranslator} can represent this fixture, i.e.
 *     whether it participates in the ENGINE tier ({@code Ti4calcFixtureAgreementTest}). Absent from
 *     a fixture file means {@code true}: the field arrived with the pipeline tier and the older
 *     files predate it, and defaulting is what lets them stay byte-frozen at their original oracle
 *     run
 * @param engineIncomparableReason why the translator cannot represent it; non-null exactly when
 *     {@code engineComparable} is false
 * @param botSetup the PIPELINE-tier reproduction — the bot-side game state that produces the same
 *     battle through {@link CombatSimStateMapper} — or {@code null} for a fixture compared only at
 *     the engine level (every fixture before the pipeline tier)
 * @param sourceFile the file the fixture was read from, for failure messages
 */
public record Ti4calcFixture(
        String id,
        String description,
        String place,
        Side attacker,
        Side defender,
        Result result,
        Generator generator,
        Divergence divergence,
        boolean engineComparable,
        String engineIncomparableReason,
        BotSetup botSetup,
        String sourceFile) {

    /** Classpath directory holding the corpus. */
    public static final String FIXTURE_DIRECTORY = "/combat-odds/ti4calc";

    /** ti4calc's {@code Place} value for a space battle. */
    public static final String PLACE_SPACE = "space";

    /** ti4calc's {@code Place} value for a ground battle. */
    public static final String PLACE_GROUND = "ground";

    /**
     * ti4calc's twelve unit-type keys ({@code core/battle-types.ts}). A {@code spec.<side>.units}
     * map may only use these.
     */
    public static final List<String> UNIT_TYPES = List.of(
            "flagship",
            "warsun",
            "dreadnought",
            "carrier",
            "cruiser",
            "destroyer",
            "fighter",
            "mech",
            "infantry",
            "pds",
            "other",
            "nonunit");

    /**
     * The survivor-string character for a PDS. ti4calc includes surviving PDS in survivor strings
     * in both places even though they never fight in either; the bot has no PDS unit in a space
     * battle and none in a ground battle either (the ground tier's PDS is a Space Cannon Defense
     * volley source, never a {@link SimUnit}), so this character is dropped before a count is
     * compared.
     */
    public static final char SURVIVOR_PDS = 'p';

    /** The survivor-string suffix marking the preceding unit as damaged. */
    public static final char SURVIVOR_DAMAGE_MARKER = '-';

    /**
     * ti4calc's survivor-string character map ({@code core/battleResult.ts:26-52}), corrected
     * ordering per the corpus README: {@code F} flagship, {@code W} war sun, {@code D}
     * dreadnought, {@code C} carrier, {@code c} cruiser, {@code d} destroyer, {@code f} fighter,
     * {@code M} mech, {@code i} infantry, {@code p} PDS. {@code o} (other) is filtered out before
     * the string is built and never appears; {@code n} (nonunit) is <i>not</i> filtered and is
     * therefore rejected loudly rather than silently counted — nothing in the corpus produces
     * one, and if something starts to, the comparator's semantics need a decision, not a default.
     */
    private static final String SURVIVOR_UNIT_CHARACTERS = "FWDCcdfMip";

    /**
     * Survivor-string characters the bot models as {@link SimUnit}s in a <b>space</b> battle:
     * every ship. A space side is composed from {@code UnitModel::getIsShip} alone.
     */
    private static final String SPACE_PARTICIPANT_CHARACTERS = "FWDCcdf";

    /**
     * Survivor-string characters ti4calc reports in a <b>space</b> battle that the bot's space
     * side does not contain: the PDS, which ti4calc excludes from space combat via {@code isShip}
     * but still prints. Dropped from the count rather than rejected.
     */
    private static final String SPACE_NON_PARTICIPANT_CHARACTERS = "p";

    /**
     * Survivor-string characters the bot models as {@link SimUnit}s in a <b>ground</b> battle:
     * mech and infantry, the two ground forces. Ground {@link SimUnit}s are ground forces only —
     * ships enter a ground request as Bombardment volley shooters and PDS as Space Cannon Defense
     * shooters, never as units.
     */
    private static final String GROUND_PARTICIPANT_CHARACTERS = "Mi";

    /**
     * Survivor-string characters ti4calc reports in a <b>ground</b> battle that the bot's ground
     * side does not contain: the attacker's bombarding ships and the defender's PDS. Neither
     * engine lets any of them fight, be targeted or die on the ground — ti4calc because
     * {@code doesUnitFitPlace} requires {@code isGroundForce} ({@code core/unitGet.ts:301-309}),
     * the bot because they are volley shooters rather than units. Dropped from the count.
     *
     * <p>{@code f} is deliberately <b>absent</b>: a fighter in a ground survivor string would mean
     * ti4calc had kept a committed fighter as a ground participant, which it cannot
     * ({@code core/unit.ts:186} sets {@code isGroundForce: false}) while the bot fights them as
     * real units. That shape is unfixturable against this oracle, so its appearance is an error to
     * report, not a character to skip — see {@code DIVERGENCES.md#kill-order-ground}.
     */
    private static final String GROUND_NON_PARTICIPANT_CHARACTERS = "FWDCcdp";

    public Ti4calcFixture {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(place, "place");
        Objects.requireNonNull(attacker, "attacker");
        Objects.requireNonNull(defender, "defender");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(generator, "generator");
    }

    /** Whether this fixture is a space battle. */
    public boolean isSpace() {
        return PLACE_SPACE.equals(place);
    }

    /** Whether this fixture is a ground battle. */
    public boolean isGround() {
        return PLACE_GROUND.equals(place);
    }

    /** The fixture's side for {@code attacking}, so callers can loop over both sides. */
    public Side side(boolean attacking) {
        return attacking ? attacker : defender;
    }

    @Override
    public String toString() {
        return id;
    }

    /**
     * One side's setup — ti4calc's {@code Participant} ({@code core/battle-types.ts:77-91}) minus
     * {@code side}, which is implied by which component of the fixture it occupies.
     *
     * @param faction ti4calc faction name; {@code "Yssaril"} throughout the space tier, whose only
     *     ti4calc faction entry is a flagship stat transform and is therefore inert with no
     *     flagship declared
     * @param units participating units by ti4calc unit type. <b>Nonzero entries only</b> — ti4calc
     *     itself requires the full twelve-key map and the generator expands this before handing it
     *     over, so a reader must treat an absent key as 0
     * @param unitUpgrades ti4calc unit types whose upgrade tech this side holds, {@code true}-valued
     *     entries only
     * @param damagedUnits units per type entering with Sustain Damage already spent; nonzero only
     * @param galvanizedUnits units per type that are galvanized (+1 die on every roll type);
     *     nonzero only
     * @param battleEffects ti4calc effect names to the number of copies held; nonzero only
     * @param riskDirectHit ti4calc's {@code riskDirectHit}; {@code true} throughout the corpus,
     *     which is the one setting where it agrees with the bot's
     *     {@link SustainPolicy#RISK_DIRECT_HIT} — see {@code DIVERGENCES.md#risk-direct-hit-semantics}
     */
    public record Side(
            String faction,
            Map<String, Integer> units,
            Map<String, Boolean> unitUpgrades,
            Map<String, Integer> damagedUnits,
            Map<String, Integer> galvanizedUnits,
            Map<String, Integer> battleEffects,
            boolean riskDirectHit) {

        public Side {
            units = Map.copyOf(units);
            unitUpgrades = Map.copyOf(unitUpgrades);
            damagedUnits = Map.copyOf(damagedUnits);
            galvanizedUnits = Map.copyOf(galvanizedUnits);
            battleEffects = Map.copyOf(battleEffects);
        }

        /** Count of {@code unitType} on this side, 0 when absent. */
        public int unitCount(String unitType) {
            return units.getOrDefault(unitType, 0);
        }

        /** Whether this side holds the upgrade tech for {@code unitType}. */
        public boolean hasUpgrade(String unitType) {
            return Boolean.TRUE.equals(unitUpgrades.get(unitType));
        }

        /** How many {@code unitType} enter already damaged, 0 when absent. */
        public int damagedCount(String unitType) {
            return damagedUnits.getOrDefault(unitType, 0);
        }

        /** How many {@code unitType} are galvanized, 0 when absent. */
        public int galvanizedCount(String unitType) {
            return galvanizedUnits.getOrDefault(unitType, 0);
        }

        /** Copies of {@code effectName} this side holds, 0 when absent. */
        public int effectCount(String effectName) {
            return battleEffects.getOrDefault(effectName, 0);
        }
    }

    /**
     * ti4calc's raw {@code BattleReport} ({@code core/index.ts:8-15}), verbatim. Note the field
     * spelling: ti4calc writes {@code Survivers}, and the fixtures preserve it.
     *
     * @param attackerWins trials the attacker won ({@code attacker} in the file)
     * @param draws trials that ended in a draw ({@code draw} in the file)
     * @param defenderWins trials the defender won ({@code defender} in the file)
     * @param numberOfRolls total trials — read per fixture, never assumed
     * @param attackerSurvivers histogram over the attacker's surviving-fleet composition strings,
     *     recorded on attacker wins only
     * @param defenderSurvivers the defender's twin
     */
    public record Result(
            long attackerWins,
            long draws,
            long defenderWins,
            long numberOfRolls,
            Map<String, Long> attackerSurvivers,
            Map<String, Long> defenderSurvivers) {

        public Result {
            attackerSurvivers = Map.copyOf(attackerSurvivers);
            defenderSurvivers = Map.copyOf(defenderSurvivers);
        }

        public double attackerWinProbability() {
            return (double) attackerWins / numberOfRolls;
        }

        public double defenderWinProbability() {
            return (double) defenderWins / numberOfRolls;
        }

        public double drawProbability() {
            return (double) draws / numberOfRolls;
        }

        /** Wins recorded for {@code attacking}'s side. */
        public long wins(boolean attacking) {
            return attacking ? attackerWins : defenderWins;
        }

        /** Survivor histogram for {@code attacking}'s side. */
        public Map<String, Long> survivers(boolean attacking) {
            return attacking ? attackerSurvivers : defenderSurvivers;
        }
    }

    /**
     * Provenance of the run behind {@link Result}.
     *
     * @param tool repo-relative path of the generator
     * @param ti4calcCommit full 40-char SHA of the ti4calc checkout; identical across the corpus
     * @param ti4calcDirty paths dirty in that checkout but outside the simulation-relevant scope
     * @param generatedAt ISO 8601 run timestamp
     * @param iterations trials requested; equals {@link Result#numberOfRolls}
     */
    public record Generator(
            String tool, String ti4calcCommit, List<String> ti4calcDirty, String generatedAt, long iterations) {

        public Generator {
            ti4calcDirty = List.copyOf(ti4calcDirty);
        }
    }

    /**
     * A catalogued divergence this fixture knowingly straddles.
     *
     * @param summary what disagrees in this specific fixture, and how far
     * @param ref anchor into {@code DIVERGENCES.md}, e.g. {@code "DIVERGENCES.md#sustain-order"}
     */
    public record Divergence(String summary, String ref) {}

    /** Which {@link CombatSimStateMapper} entry point a {@link BotSetup} runs through. */
    public enum Surface {
        /** {@link CombatSimStateMapper#mapSpaceCombatWithOpeners}. */
        SPACE_WITH_OPENERS,
        /** {@link CombatSimStateMapper#mapInvasion}. */
        INVASION
    }

    /**
     * The PIPELINE-tier reproduction of a fixture: enough bot-side state to rebuild the same battle
     * on a {@code CombatTestHarness} game and push it through {@link CombatSimStateMapper}. Only
     * pipeline fixtures carry one; the schema is documented in the corpus README and authored in
     * {@code scripts/ti4calc-fixtures/matrix.ts}.
     *
     * @param surface which mapper entry point to use
     * @param tile bot system id the battle happens in
     * @param planet the tile's planet — the invaded planet for {@link Surface#INVASION}, the PDS's
     *     home for a space fixture
     * @param activePlayer which side is the game's active player; not cosmetic, because
     *     {@code CombatModHelper}'s {@code opponent_tech} block is active-player gated
     * @param disableDeclared the <i>Disable</i> invasion option
     * @param blitzDeclared the <i>Blitz</i> invasion option
     * @param attacker the attacking side's bot-side setup
     * @param defender the defending side's bot-side setup
     * @param expectedSpec canonical deterministic rendering of the mapped {@code SimBattleSpec},
     *     one entry per line — the mapping golden, print-then-paste authored
     */
    public record BotSetup(
            Surface surface,
            String tile,
            String planet,
            String activePlayer,
            boolean disableDeclared,
            boolean blitzDeclared,
            BotSide attacker,
            BotSide defender,
            List<String> expectedSpec) {

        public BotSetup {
            expectedSpec = expectedSpec == null ? null : List.copyOf(expectedSpec);
        }

        /** This setup's side for {@code attacking}, so callers can loop over both sides. */
        public BotSide side(boolean attacking) {
            return attacking ? attacker : defender;
        }

        /** Whether {@code attacking}'s side is the game's active player. */
        public boolean isActive(boolean attacking) {
            return (attacking ? "attacker" : "defender").equals(activePlayer);
        }
    }

    /**
     * One side of a {@link BotSetup}. The player is always a printed-baseline
     * {@code CombatTestHarness.pristinePlayer}, so {@code techs} is a complete statement of what is
     * researched — which is the whole point of the tier: it is where a tech id's wiring to an
     * effect, a modifier or an upgraded unit model gets an independent oracle.
     *
     * @param faction bot faction alias, e.g. {@code "yssaril"}
     * @param techs technology ids to research, in application order
     * @param space units placed in the battle tile's space area, by bot async unit id
     * @param planet units placed on {@link BotSetup#planet}, by bot async unit id
     * @param directHitCharges declared Direct Hit charges, injected as a hypothetical
     *     {@code SimEffect.DirectHit} — a played action card has no board state, so a declaration
     *     is the only headless route to it
     * @param gravitonDeclared hypothetically declared Graviton Laser System
     *     ({@code SimHypotheticals.gravitonDeclared}); the real declaration writes a stored value
     *     the sim must never write
     */
    public record BotSide(
            String faction,
            List<String> techs,
            Map<String, Integer> space,
            Map<String, Integer> planet,
            int directHitCharges,
            boolean gravitonDeclared) {

        public BotSide {
            techs = List.copyOf(techs);
            space = Map.copyOf(space);
            planet = Map.copyOf(planet);
        }

        /** Whether this side declares any what-if state at all. */
        public boolean hasHypotheticals() {
            return directHitCharges > 0 || gravitonDeclared;
        }
    }

    /**
     * One unit inside a decoded survivor string.
     *
     * @param code the unit's character from ti4calc's map
     * @param damaged whether the character carried a trailing {@code -} damage marker
     */
    public record SurvivorUnit(char code, boolean damaged) {}

    // ---------------------------------------------------------------------------------------
    // Loading
    // ---------------------------------------------------------------------------------------

    /**
     * Reads every {@code *.json} under {@link #FIXTURE_DIRECTORY} on the test classpath, sorted by
     * id. Throws rather than returning a short list: a corpus that silently shrinks is a suite
     * that silently stops testing.
     */
    public static List<Ti4calcFixture> loadAll() {
        URL directory = Ti4calcFixture.class.getResource(FIXTURE_DIRECTORY);
        if (directory == null) {
            throw new IllegalStateException(
                    "ti4calc fixture directory " + FIXTURE_DIRECTORY + " is not on the test classpath");
        }
        Path path;
        try {
            path = Path.of(directory.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("ti4calc fixture directory " + directory + " is not a readable path", e);
        }
        List<String> fileNames = new ArrayList<>();
        try (Stream<Path> entries = Files.list(path)) {
            entries.filter(Files::isRegularFile)
                    .map(entry -> entry.getFileName().toString())
                    .filter(name -> name.endsWith(".json"))
                    .forEach(fileNames::add);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to list ti4calc fixture directory " + path, e);
        }
        fileNames.sort(Comparator.naturalOrder());
        if (fileNames.isEmpty()) {
            throw new IllegalStateException("No ti4calc fixtures found under " + FIXTURE_DIRECTORY);
        }
        List<Ti4calcFixture> fixtures = new ArrayList<>(fileNames.size());
        for (String fileName : fileNames) {
            fixtures.add(load(fileName));
        }
        fixtures.sort(Comparator.comparing(Ti4calcFixture::id));
        return List.copyOf(fixtures);
    }

    /** Reads one fixture by file name (e.g. {@code "space-01-plain-cruisers.json"}). */
    public static Ti4calcFixture load(String fileName) {
        String resource = FIXTURE_DIRECTORY + "/" + fileName;
        String body;
        try (InputStream stream = Ti4calcFixture.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("ti4calc fixture " + resource + " is not on the test classpath");
            }
            body = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read ti4calc fixture " + resource, e);
        }
        JsonNode root = JsonMapperManager.basic().readTree(body);
        String expectedId = fileName.substring(0, fileName.length() - ".json".length());
        String id = requiredText(root, "id", fileName);
        if (!expectedId.equals(id)) {
            throw new IllegalStateException("ti4calc fixture " + fileName + " declares id '" + id
                    + "'; id must equal the filename without" + " .json (corpus invariant 1)");
        }
        String place = requiredText(root, "place", fileName);
        if (!PLACE_SPACE.equals(place) && !PLACE_GROUND.equals(place)) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " declares place '" + place + "'; expected 'space' or 'ground'");
        }
        JsonNode spec = requiredNode(root, "spec", fileName);
        JsonNode divergenceNode = root.get("divergence");
        Divergence divergence = divergenceNode == null || divergenceNode.isNull()
                ? null
                : new Divergence(
                        requiredText(divergenceNode, "summary", fileName),
                        requiredText(divergenceNode, "ref", fileName));
        // Both tier fields default when absent. The 41 pre-pipeline-tier files were generated
        // before either existed and must stay byte-frozen — regenerating one would move its
        // `result`, and the corpus is a single measurement of a single oracle commit.
        boolean engineComparable = root.path("engineComparable").asBoolean(true);
        JsonNode reasonNode = root.get("engineIncomparableReason");
        String engineIncomparableReason = reasonNode == null || reasonNode.isNull() ? null : reasonNode.asString("");
        return new Ti4calcFixture(
                id,
                root.path("description").asString(""),
                place,
                readSide(requiredNode(spec, "attacker", fileName), fileName, "attacker"),
                readSide(requiredNode(spec, "defender", fileName), fileName, "defender"),
                readResult(requiredNode(root, "result", fileName), fileName),
                readGenerator(requiredNode(root, "generator", fileName), fileName),
                divergence,
                engineComparable,
                engineIncomparableReason,
                readBotSetup(root.get("botSetup"), fileName),
                fileName);
    }

    private static BotSetup readBotSetup(JsonNode node, String fileName) {
        if (node == null || node.isNull()) {
            return null;
        }
        String surfaceName = requiredText(node, "surface", fileName);
        Surface surface;
        try {
            surface = Surface.valueOf(surfaceName);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " declares botSetup.surface '" + surfaceName
                            + "'; known surfaces are " + java.util.Arrays.toString(Surface.values()),
                    e);
        }
        String activePlayer = requiredText(node, "activePlayer", fileName);
        if (!"attacker".equals(activePlayer) && !"defender".equals(activePlayer)) {
            throw new IllegalStateException("ti4calc fixture " + fileName + " declares botSetup.activePlayer '"
                    + activePlayer + "'; expected 'attacker' or 'defender'");
        }
        JsonNode options = node.path("invasionOptions");
        JsonNode expected = node.get("expectedSpec");
        List<String> expectedSpec = null;
        if (expected != null && !expected.isNull()) {
            if (!expected.isArray()) {
                throw new IllegalStateException(
                        "ti4calc fixture " + fileName + " botSetup.expectedSpec must be an array of lines");
            }
            expectedSpec = new ArrayList<>();
            for (JsonNode line : expected) {
                expectedSpec.add(line.asString(""));
            }
        }
        return new BotSetup(
                surface,
                requiredText(node, "tile", fileName),
                requiredText(node, "planet", fileName),
                activePlayer,
                options.path("disableDeclared").asBoolean(false),
                options.path("blitzDeclared").asBoolean(false),
                readBotSide(requiredNode(node, "attacker", fileName), fileName, "attacker"),
                readBotSide(requiredNode(node, "defender", fileName), fileName, "defender"),
                expectedSpec);
    }

    private static BotSide readBotSide(JsonNode node, String fileName, String sideName) {
        List<String> techs = new ArrayList<>();
        for (JsonNode tech : node.path("techs")) {
            techs.add(tech.asString(""));
        }
        return new BotSide(
                requiredText(node, "faction", fileName),
                techs,
                readIntMap(node, "space", fileName, "botSetup." + sideName),
                readIntMap(node, "planet", fileName, "botSetup." + sideName),
                node.path("directHitCharges").asInt(0),
                node.path("gravitonDeclared").asBoolean(false));
    }

    private static Side readSide(JsonNode node, String fileName, String sideName) {
        Map<String, Integer> units = readIntMap(node, "units", fileName, sideName);
        for (String unitType : units.keySet()) {
            if (!UNIT_TYPES.contains(unitType)) {
                throw new IllegalStateException("ti4calc fixture " + fileName + " " + sideName
                        + " declares unknown unit type '" + unitType + "' (corpus invariant 7); ti4calc's twelve are "
                        + UNIT_TYPES);
            }
        }
        Map<String, Boolean> upgrades = new LinkedHashMap<>();
        JsonNode upgradeNode = node.path("unitUpgrades");
        for (String name : upgradeNode.propertyNames()) {
            upgrades.put(name, upgradeNode.path(name).asBoolean(false));
        }
        return new Side(
                node.path("faction").asString(""),
                units,
                upgrades,
                readIntMap(node, "damagedUnits", fileName, sideName),
                readIntMap(node, "galvanizedUnits", fileName, sideName),
                readIntMap(node, "battleEffects", fileName, sideName),
                node.path("riskDirectHit").asBoolean(false));
    }

    private static Map<String, Integer> readIntMap(JsonNode node, String field, String fileName, String sideName) {
        Map<String, Integer> map = new LinkedHashMap<>();
        JsonNode child = node.path(field);
        if (child.isMissingNode() || child.isNull()) {
            return map;
        }
        if (!child.isObject()) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " " + sideName + "." + field + " must be an object");
        }
        for (String name : child.propertyNames()) {
            map.put(name, child.path(name).asInt());
        }
        return map;
    }

    private static Result readResult(JsonNode node, String fileName) {
        return new Result(
                requiredLong(node, "attacker", fileName),
                requiredLong(node, "draw", fileName),
                requiredLong(node, "defender", fileName),
                requiredLong(node, "numberOfRolls", fileName),
                readSurvivorHistogram(node, "attackerSurvivers", fileName),
                readSurvivorHistogram(node, "defenderSurvivers", fileName));
    }

    private static Map<String, Long> readSurvivorHistogram(JsonNode node, String field, String fileName) {
        Map<String, Long> histogram = new LinkedHashMap<>();
        JsonNode child = node.path(field);
        if (child.isMissingNode() || child.isNull()) {
            return histogram;
        }
        for (String key : child.propertyNames()) {
            // Validates the key's shape as a side effect; a malformed key must fail at load, not
            // silently decode to a wrong count later.
            decodeSurvivors(key, fileName + " " + field);
            histogram.put(key, child.path(key).asLong());
        }
        return histogram;
    }

    private static Generator readGenerator(JsonNode node, String fileName) {
        List<String> dirty = new ArrayList<>();
        for (JsonNode entry : node.path("ti4calcDirty")) {
            dirty.add(entry.asString(""));
        }
        return new Generator(
                node.path("tool").asString(""),
                requiredText(node, "ti4calcCommit", fileName),
                dirty,
                node.path("generatedAt").asString(""),
                requiredLong(node, "iterations", fileName));
    }

    private static JsonNode requiredNode(JsonNode parent, String field, String fileName) {
        JsonNode child = parent.get(field);
        if (child == null || child.isNull()) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " is missing required object '" + field + "'");
        }
        return child;
    }

    private static String requiredText(JsonNode parent, String field, String fileName) {
        JsonNode child = parent.get(field);
        if (child == null || child.isNull() || child.asString("").isEmpty()) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " is missing required string '" + field + "'");
        }
        return child.asString();
    }

    private static long requiredLong(JsonNode parent, String field, String fileName) {
        JsonNode child = parent.get(field);
        if (child == null || !child.isNumber()) {
            throw new IllegalStateException(
                    "ti4calc fixture " + fileName + " is missing required number '" + field + "'");
        }
        return child.asLong();
    }

    // ---------------------------------------------------------------------------------------
    // Survivor-string decoding
    // ---------------------------------------------------------------------------------------

    /**
     * Decodes one ti4calc survivor-composition string into the units it describes, in the string's
     * own order (ascending {@code diePriority}, most valuable first).
     *
     * <p>A trailing {@code -} is a damage marker on the <b>preceding</b> unit's character, not a
     * unit of its own: {@code "D-D-"} decodes to two damaged dreadnoughts, not four units. PDS are
     * decoded like any other unit here — dropping them is
     * {@link #comparableSurvivorCount(String)}'s job, because whether they belong in a comparison
     * depends on what they are being compared against.
     *
     * @param key the survivor string
     * @param context a label used in the failure message (fixture and field)
     */
    public static List<SurvivorUnit> decodeSurvivors(String key, String context) {
        if (key == null || key.isEmpty()) {
            throw new IllegalStateException("Empty ti4calc survivor key in " + context
                    + "; every key describes at least one surviving unit (corpus invariant 6)");
        }
        List<SurvivorUnit> units = new ArrayList<>(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == SURVIVOR_DAMAGE_MARKER) {
                if (units.isEmpty()) {
                    throw new IllegalStateException("ti4calc survivor key '" + key + "' in " + context
                            + " starts with a damage marker; '-' is a suffix on the preceding unit's character");
                }
                SurvivorUnit previous = units.getLast();
                if (previous.damaged()) {
                    throw new IllegalStateException("ti4calc survivor key '" + key + "' in " + context
                            + " carries two damage markers on one unit at index " + i);
                }
                units.set(units.size() - 1, new SurvivorUnit(previous.code(), true));
                continue;
            }
            if (SURVIVOR_UNIT_CHARACTERS.indexOf(c) < 0) {
                throw new IllegalStateException("ti4calc survivor key '" + key + "' in " + context
                        + " contains unknown character '" + c + "'; ti4calc's map is "
                        + SURVIVOR_UNIT_CHARACTERS + " plus the '-' damage marker (corpus invariant 6). 'n' (nonunit)"
                        + " is deliberately not accepted: nothing in the corpus produces one, and if something starts"
                        + " to, the comparator needs a decision about it rather than a silent default");
            }
            units.add(new SurvivorUnit(c, false));
        }
        return units;
    }

    /**
     * Number of units a ti4calc survivor string describes, ti4calc's own accounting: every
     * character that is not a {@code -} damage marker, PDS included.
     */
    public static int survivorCount(String key, String context) {
        return decodeSurvivors(key, context).size();
    }

    /**
     * Number of surviving units a ti4calc survivor string describes <b>in bot terms for
     * {@code place}</b>: as {@link #survivorCount}, minus the units the bot does not model as
     * {@link SimUnit}s there.
     *
     * <p>In space that means dropping the PDS; on the ground it means dropping the attacker's
     * bombarding ships and the defender's PDS, so {@code "DDiiii"} is <b>four</b> comparable
     * survivors, not six. A character that is neither a participant nor a documented
     * non-participant for the place throws: the corpus has produced a shape whose comparison
     * semantics nobody has decided, and guessing one silently is how an oracle ends up agreeing
     * about the wrong battle.
     *
     * @param key the survivor string
     * @param place {@link #PLACE_SPACE} or {@link #PLACE_GROUND}
     * @param context a label used in the failure message (fixture and field)
     */
    public static int comparableSurvivorCount(String key, String place, String context) {
        boolean ground = PLACE_GROUND.equals(place);
        if (!ground && !PLACE_SPACE.equals(place)) {
            throw new IllegalStateException(
                    "Cannot count ti4calc survivors in " + context + " for unknown place '" + place + "'");
        }
        String participants = ground ? GROUND_PARTICIPANT_CHARACTERS : SPACE_PARTICIPANT_CHARACTERS;
        String nonParticipants = ground ? GROUND_NON_PARTICIPANT_CHARACTERS : SPACE_NON_PARTICIPANT_CHARACTERS;
        int count = 0;
        for (SurvivorUnit unit : decodeSurvivors(key, context)) {
            if (participants.indexOf(unit.code()) >= 0) {
                count++;
            } else if (nonParticipants.indexOf(unit.code()) < 0) {
                throw new IllegalStateException("ti4calc survivor key '" + key + "' in " + context + " contains '"
                        + unit.code() + "', which is neither a unit the bot models in a " + place
                        + " battle (" + participants + ") nor one of that place's known non-participants ("
                        + nonParticipants + "). The two engines' unit sets have diverged in a way the comparator has"
                        + " no rule for — decide what it means before counting it (DIVERGENCES.md"
                        + "#survivor-histogram-shape, DIVERGENCES.md#kill-order-ground)");
            }
        }
        return count;
    }

    /**
     * Collapses a ti4calc survivor histogram into bot-comparable count bins: trials keyed by
     * number of surviving units the bot models in {@code place}. Bin 0 can only appear if a side
     * won with nothing but non-participants standing, which neither engine considers alive — its
     * presence is a corpus bug and the caller should say so.
     *
     * @param survivers one of {@link Result#attackerSurvivers} / {@link Result#defenderSurvivers}
     * @param place {@link #PLACE_SPACE} or {@link #PLACE_GROUND}
     * @param context a label used in failure messages
     */
    public static SortedMap<Integer, Long> comparableSurvivorBins(
            Map<String, Long> survivers, String place, String context) {
        SortedMap<Integer, Long> bins = new TreeMap<>();
        for (Map.Entry<String, Long> entry : survivers.entrySet()) {
            int count = comparableSurvivorCount(entry.getKey(), place, context);
            bins.merge(count, entry.getValue(), Long::sum);
        }
        return bins;
    }

    /** {@link #comparableSurvivorBins(Map, String, String)} for one side of this fixture. */
    public SortedMap<Integer, Long> comparableSurvivorBins(boolean attacking) {
        String sideName = attacking ? "attacker" : "defender";
        return comparableSurvivorBins(result.survivers(attacking), place, id + " " + sideName + "Survivers");
    }
}
