package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.SortedMap;
import ti4.testUtils.MonteCarloTolerance;

/**
 * The comparison a ti4calc fixture is judged by, shared verbatim between the corpus's two tiers:
 * {@code Ti4calcFixtureAgreementTest} (ENGINE — {@link Ti4calcFixtureTranslator} builds
 * {@link SimUnit}s straight from the fixture) and {@code Ti4calcPipelineFixtureTest} (PIPELINE —
 * bot game state through {@link CombatSimStateMapper}). Both run the same battle against the same
 * frozen oracle numbers, so they must be judged by the same rule: one tolerance, one set of
 * preconditions, one divergence-skip. Two copies of a statistical threshold is two thresholds.
 *
 * <p><b>Tolerance.</b> Both sides of every comparison are sampled — ti4calc's numbers are a frozen
 * Monte Carlo run of its own (read per fixture from {@code result.numberOfRolls}, never assumed)
 * and the bot's are this run's iterations — so the bound is
 * {@link MonteCarloTolerance#twoSampleFiveSigma}, which accounts for the oracle's own noise. The
 * one-sample bound the exact-solver suites use would be wrong in the strict direction. <b>Never
 * widen it:</b> the tolerance is derived, and a derived threshold edited to make a test pass stops
 * being evidence of anything.
 *
 * <p><b>Survivor-histogram preconditions.</b> ti4calc records survivors <i>only for the winning
 * side</i> and nothing at all on a draw, whereas {@link CombatSimResult} records both sides every
 * trial. That makes only bins {@code k >= 1} comparable, and it makes the bot's "survives iff wins"
 * identity a precondition rather than a nicety — {@link #assertSurvivesIffWins} checks it first,
 * because a battle that hit the engine's round cap is scored a draw with units standing and the
 * whole comparison below becomes meaningless.
 */
final class Ti4calcAgreementComparator {

    private Ti4calcAgreementComparator() {}

    /** Fixed seed base; each fixture runs on {@link #seedFor(String)}. */
    static final long SEED_BASE = 0x714CA1C_0AC1EL;

    /** Classpath location of the divergence catalogue the fixtures' {@code ref} anchors point into. */
    private static final String DIVERGENCES_RESOURCE = Ti4calcFixture.FIXTURE_DIRECTORY + "/DIVERGENCES.md";

    /**
     * The seed a fixture runs on, in either tier. Deliberately the same both ways: an
     * engine-comparable pipeline fixture that maps to the same engine input as the translator
     * builds will then produce the same numbers, and a difference is a difference in the mapping
     * rather than in the dice.
     */
    static long seedFor(String fixtureId) {
        return SEED_BASE ^ fixtureId.hashCode();
    }

    /**
     * The whole comparison, in order: the survivor/win identity precondition, the corpus's own
     * count invariants, the divergence skip, then the statistics.
     *
     * <p><b>When it fails.</b> Re-run the failing fixture with {@code SEED_BASE + 1} — a one-off
     * 5-sigma excursion happens roughly once in 130 000 comparisons, and two independent seeds
     * agreeing that something is wrong is not luck. If it persists it is a candidate real
     * divergence: work out which engine is doing what from both sources ({@code DIVERGENCES.md}
     * may already say), then <b>either</b> fix the genuine bug <b>or</b>, if the difference is real
     * and intended, add a {@code divergence} block in {@code matrix.ts} and a §D entry to
     * {@code DIVERGENCES.md}. For a PIPELINE-tier failure the first suspect is always the
     * {@code expectedSpec} golden instead: a mapping difference is deterministic and diagnosable,
     * and only once the spec matches is a statistical deviation evidence about the engine or the
     * data.
     *
     * @param fixture the fixture under comparison
     * @param bot the bot's tallies for it
     * @param iterations trials behind {@code bot}
     * @param seed the seed {@code bot} was produced with, for the failure message
     * @param tier a label naming which tier is comparing, e.g. {@code "ENGINE"}
     */
    static void assertAgrees(Ti4calcFixture fixture, CombatSimResult bot, int iterations, long seed, String tier) {
        assertSurvivesIffWins(fixture, bot, seed, tier);
        assertResultCountInvariants(fixture);

        if (fixture.divergence() != null) {
            // A fixture that knowingly straddles a catalogued divergence keeps its structural
            // assertions and drops the statistical ones — the numbers are expected to differ, by
            // the amount the referenced entry explains.
            assertTrue(
                    divergenceAnchors().contains(anchorOf(fixture.divergence().ref())),
                    () -> fixture.id() + " references divergence anchor '"
                            + fixture.divergence().ref() + "', which DIVERGENCES.md does not define");
            return;
        }

        long oracleTrials = fixture.result().numberOfRolls();
        List<String> failures = new ArrayList<>();
        check(
                failures,
                seed,
                iterations,
                "P(attacker wins)",
                fixture.result().attackerWinProbability(),
                oracleTrials,
                bot.attackerWinProbability());
        check(
                failures,
                seed,
                iterations,
                "P(draw)",
                fixture.result().drawProbability(),
                oracleTrials,
                bot.drawProbability());
        check(
                failures,
                seed,
                iterations,
                "P(defender wins)",
                fixture.result().defenderWinProbability(),
                oracleTrials,
                bot.defenderWinProbability());

        compareSurvivors(failures, fixture, seed, iterations, true, bot.attackerSurvivorCounts());
        compareSurvivors(failures, fixture, seed, iterations, false, bot.defenderSurvivorCounts());

        assertTrue(
                failures.isEmpty(),
                () -> fixture.id() + " [" + tier + "]: " + failures.size()
                        + " comparison(s) beyond the two-sample 5-sigma bound against ti4calc. Re-run this fixture"
                        + " with SEED_BASE + 1 before believing it; if it persists, see the born-failing procedure on"
                        + " Ti4calcAgreementComparator and DIVERGENCES.md. Do not widen the tolerance.\n"
                        + String.join("\n", failures));
    }

    /**
     * The precondition that makes ti4calc's winner-only histogram comparable with the bot's
     * unconditional one: a side survives iff it wins. It holds on the ground too, where a
     * pre-combat opener can leave a side with nothing — Space Cannon Defence wiping the landing
     * force is a defender win with zero attacker survivors, not a survival without a win.
     */
    static void assertSurvivesIffWins(Ti4calcFixture fixture, CombatSimResult bot, long seed, String tier) {
        int[] attackerSurvivors = bot.attackerSurvivorCounts();
        int[] defenderSurvivors = bot.defenderSurvivorCounts();
        assertEquals(
                (long) bot.defenderWins() + bot.draws(),
                attackerSurvivors[0],
                () -> fixture.id() + " [" + tier + "]: the attacker survived a trial it did not win (seed " + seed
                        + "). Zero-survivor trials were " + attackerSurvivors[0] + " but defenderWins + draws was "
                        + (bot.defenderWins() + bot.draws()) + " — round-cap territory, and ti4calc's winner-only"
                        + " histogram is not comparable with the bot's under it");
        assertEquals(
                (long) bot.attackerWins() + bot.draws(),
                defenderSurvivors[0],
                () -> fixture.id() + " [" + tier + "]: the defender survived a trial it did not win (seed " + seed
                        + "). Zero-survivor trials were " + defenderSurvivors[0] + " but attackerWins + draws was "
                        + (bot.attackerWins() + bot.draws()) + " — round-cap territory, and ti4calc's winner-only"
                        + " histogram is not comparable with the bot's under it");
    }

    /** Corpus invariants 2, 3 and 4 from the fixture directory's README, restated as assertions. */
    static void assertResultCountInvariants(Ti4calcFixture fixture) {
        Ti4calcFixture.Result result = fixture.result();
        assertEquals(
                result.numberOfRolls(),
                result.attackerWins() + result.draws() + result.defenderWins(),
                () -> fixture.sourceFile() + ": attacker + draw + defender != numberOfRolls (corpus invariant 2)");
        assertEquals(
                result.numberOfRolls(),
                fixture.generator().iterations(),
                () -> fixture.sourceFile() + ": numberOfRolls != generator.iterations (corpus invariant 4)");
        for (boolean attacking : new boolean[] {true, false}) {
            long recorded = 0;
            for (long count : result.survivers(attacking).values()) {
                recorded += count;
            }
            long expected = result.wins(attacking);
            long finalRecorded = recorded;
            assertEquals(
                    expected,
                    recorded,
                    () -> fixture.sourceFile() + ": " + (attacking ? "attacker" : "defender") + " survivor trials ("
                            + finalRecorded + ") != wins (" + expected + "). ti4calc records exactly one survivor"
                            + " bucket per win and nothing on a draw, so this is exact equality (corpus invariant 3)");
        }
    }

    /**
     * Compares one side's winner-only survivor distribution, bin by bin, over surviving-unit
     * counts {@code k >= 1}.
     */
    private static void compareSurvivors(
            List<String> failures,
            Ti4calcFixture fixture,
            long seed,
            int iterations,
            boolean attacking,
            int[] botCounts) {
        String sideName = attacking ? "attacker" : "defender";
        String context = fixture.id() + " " + sideName + "Survivers";
        SortedMap<Integer, Long> oracleBins = fixture.comparableSurvivorBins(attacking);
        assertFalse(
                oracleBins.containsKey(0),
                () -> context + " has a winning trial whose survivors are all units the bot does not model in a "
                        + fixture.place() + " battle, which neither engine considers alive — the corpus is"
                        + " inconsistent, not the bot");

        long oracleTrials = fixture.result().numberOfRolls();
        int maxBin = Math.max(botCounts.length - 1, oracleBins.isEmpty() ? 0 : oracleBins.lastKey());
        for (int k = 1; k <= maxBin; k++) {
            double oracle = oracleBins.getOrDefault(k, 0L) / (double) oracleTrials;
            double bot = k < botCounts.length ? botCounts[k] / (double) iterations : 0.0;
            check(failures, seed, iterations, sideName + " survivors=" + k, oracle, oracleTrials, bot);
        }
    }

    private static void check(
            List<String> failures,
            long seed,
            int iterations,
            String label,
            double oracle,
            long oracleTrials,
            double bot) {
        double tolerance = MonteCarloTolerance.twoSampleFiveSigma(oracle, oracleTrials, iterations);
        double deviation = Math.abs(bot - oracle);
        if (deviation > tolerance) {
            failures.add("  " + label + ": ti4calc=" + oracle + " (n=" + oracleTrials + ") bot=" + bot + " (n="
                    + iterations + ", seed=" + seed + ") |diff|=" + deviation + " tol=" + tolerance);
        }
    }

    // ---------------------------------------------------------------------------------------
    // DIVERGENCES.md anchor plumbing, shared by both tiers' meta-tests
    // ---------------------------------------------------------------------------------------

    /** The anchor part of a {@code DIVERGENCES.md#some-heading} reference. */
    static String anchorOf(String ref) {
        int hash = ref.indexOf('#');
        return hash < 0 ? ref : ref.substring(hash + 1);
    }

    /** GitHub-style heading anchors of every {@code ###} heading in {@code DIVERGENCES.md}. */
    static Set<String> divergenceAnchors() {
        Set<String> anchors = new LinkedHashSet<>();
        for (String line : divergencesLines()) {
            if (line.startsWith("### ")) {
                anchors.add(slug(line.substring(4)));
            }
        }
        return anchors;
    }

    /** GitHub-style heading anchors of the {@code ###} headings inside §D specifically. */
    static Set<String> sectionDAnchors() {
        Set<String> anchors = new LinkedHashSet<>();
        boolean inSectionD = false;
        for (String line : divergencesLines()) {
            if (line.startsWith("## ")) {
                inSectionD = line.startsWith("## §D");
                continue;
            }
            if (inSectionD && line.startsWith("### ")) {
                anchors.add(slug(line.substring(4)));
            }
        }
        return anchors;
    }

    private static List<String> divergencesLines() {
        try (InputStream stream = Ti4calcAgreementComparator.class.getResourceAsStream(DIVERGENCES_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException(DIVERGENCES_RESOURCE + " is not on the test classpath");
            }
            return List.of(new String(stream.readAllBytes(), StandardCharsets.UTF_8).split("\n", -1));
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to read " + DIVERGENCES_RESOURCE, e);
        }
    }

    /** GitHub's heading-to-anchor rule: lowercase, drop punctuation, spaces become hyphens. */
    private static String slug(String heading) {
        StringBuilder slug = new StringBuilder(heading.length());
        for (char c : heading.trim().toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') {
                slug.append(c);
            } else if (c == ' ') {
                slug.append('-');
            }
        }
        return slug.toString();
    }
}
