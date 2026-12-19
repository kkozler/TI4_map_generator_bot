package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import ti4.testUtils.BaseTi4Test;

/**
 * Testing layer 4 of docs/combat-odds/DESIGN.md, <b>ENGINE tier</b>: the Monte Carlo engine must
 * agree with <a href="https://github.com/pgsandstrom/ti4calc">ti4calc</a>, an independently written
 * TI4 combat simulator, across the frozen fixture corpus in
 * {@code src/test/resources/combat-odds/ti4calc}.
 *
 * <p>The exact-solver suites ({@code CombatSimulatorExactAgreementTest},
 * {@code CombatSimulatorOpenerAgreementTest}) already prove the engine computes what <i>we</i>
 * think the rules are. This suite is the different question: whether what we think the rules are
 * matches what someone else, working from the same rulebook and sharing no code with us, thinks
 * they are. A bug that exists in both our engine and our exact solver — a misread rule, an
 * inverted default — is invisible to those suites and visible here.
 *
 * <p><b>Tier.</b> Here a fixture is translated into engine vocabulary directly
 * ({@link Ti4calcFixtureTranslator}); {@code Game}, {@code Player} and
 * {@link CombatSimStateMapper} never run, which is deliberate — the oracle's job at this tier is to
 * pin the <i>engine</i>. The corpus's {@code pipe-*} fixtures additionally carry a {@code botSetup}
 * and run the full bot chain in {@code Ti4calcPipelineFixtureTest}; that is where tech-id-to-effect
 * data wiring gets its oracle. A fixture the translator cannot represent by design — a faction
 * combat modifier, a faction unit upgrade — declares {@code engineComparable: false} with a reason
 * and is skipped here rather than mistranslated, and {@link #everyEngineSkipIsJustified} enforces
 * that the skip costs no coverage.
 *
 * <p>The tolerance, the survivor-histogram preconditions, the divergence skip and the born-failing
 * procedure all live on {@link Ti4calcAgreementComparator}, shared with the pipeline tier.
 *
 * <p><b>Three survivor-histogram traps</b> stand between the two engines' outputs; all are handled
 * by {@link Ti4calcFixture}'s decoding and are restated here because they are the likeliest source
 * of a spurious failure. ti4calc records survivors <i>only for the winning side</i> and nothing at
 * all on a draw, whereas {@link CombatSimResult} records both sides every trial — so only bins
 * {@code k >= 1} are comparable, and the comparator asserts the bot's own "survives iff wins"
 * identity first. ti4calc's histogram is keyed by fleet-composition strings where a trailing
 * {@code -} is a damage marker on the preceding unit ({@code "D-D-"} is two units). And ti4calc
 * lists every unit a side still holds regardless of whether it could fight there, so a survivor
 * string carries units the bot's side does not contain — PDS in space ({@code "ppCfff"}),
 * bombarding ships and PDS on the ground ({@code "DDiiii"}, {@code "piii"}) — which
 * {@link Ti4calcFixture#comparableSurvivorCount} drops per place.
 */
class Ti4calcFixtureAgreementTest extends BaseTi4Test {

    /**
     * Bot trials per fixture. An order of magnitude below the corpus's own trial count on purpose:
     * the two-sample tolerance is dominated by whichever side is noisier, and pushing the bot to
     * 1 000 000 would shrink the bound by only ~5% while costing ten times the wall clock.
     */
    private static final int ITERATIONS = 100_000;

    /** Every fixture {@link Ti4calcFixtureTranslator} can represent. */
    static List<Ti4calcFixture> fixtures() {
        return Ti4calcFixture.loadAll().stream()
                .filter(Ti4calcFixture::engineComparable)
                .toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    void botAgreesWithTi4calc(Ti4calcFixture fixture) {
        long seed = Ti4calcAgreementComparator.seedFor(fixture.id());
        Ti4calcFixtureTranslator.TranslatedBattle battle = Ti4calcFixtureTranslator.translate(fixture);
        CombatSimResult bot = battle.simulate(ITERATIONS, new SplittableRandom(seed));
        Ti4calcAgreementComparator.assertAgrees(fixture, bot, ITERATIONS, seed, "ENGINE");
    }

    // ---------------------------------------------------------------------------------------
    // Meta-tests over the corpus itself
    // ---------------------------------------------------------------------------------------

    /**
     * The corpus is one measurement of one version of the oracle. A directory holding files
     * generated against two ti4calc commits is not a corpus, it is two half-corpora whose numbers
     * cannot be reasoned about together.
     */
    @Test
    void everyFixtureWasGeneratedAgainstTheSameTi4calcCommit() {
        List<Ti4calcFixture> fixtures = Ti4calcFixture.loadAll();
        assertFalse(fixtures.isEmpty(), "the ti4calc corpus is empty");
        String expected = fixtures.getFirst().generator().ti4calcCommit();
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : fixtures) {
            if (!expected.equals(fixture.generator().ti4calcCommit())) {
                failures.add(fixture.sourceFile() + " was generated against "
                        + fixture.generator().ti4calcCommit() + ", but "
                        + fixtures.getFirst().sourceFile() + " against " + expected);
            }
        }
        assertTrue(
                failures.isEmpty(),
                () -> "The ti4calc corpus straddles more than one oracle commit; regenerate it as a whole:\n"
                        + String.join("\n", failures));
    }

    /** Corpus invariants 2, 3 and 4 from the fixture directory's README, restated as assertions. */
    @Test
    void everyFixtureIsInternallyConsistent() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : Ti4calcFixture.loadAll()) {
            try {
                Ti4calcAgreementComparator.assertResultCountInvariants(fixture);
            } catch (AssertionError e) {
                failures.add(e.getMessage());
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /** Every {@code divergence.ref} a fixture carries must resolve to a real heading anchor. */
    @Test
    void everyFixtureDivergenceReferenceResolves() {
        Set<String> anchors = Ti4calcAgreementComparator.divergenceAnchors();
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : Ti4calcFixture.loadAll()) {
            Ti4calcFixture.Divergence divergence = fixture.divergence();
            if (divergence == null) {
                continue;
            }
            if (divergence.ref() == null || divergence.ref().isBlank()) {
                failures.add(fixture.sourceFile() + " carries a divergence with no ref");
                continue;
            }
            String anchor = Ti4calcAgreementComparator.anchorOf(divergence.ref());
            if (!anchors.contains(anchor)) {
                failures.add(fixture.sourceFile() + " references '" + divergence.ref()
                        + "', but DIVERGENCES.md defines no heading with anchor '" + anchor + "'. Known anchors: "
                        + anchors);
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /**
     * §D of {@code DIVERGENCES.md} is fixture-carried divergences, so an entry there without a
     * fixture pointing at it is a dead entry: the relationship is documented as discoverable from
     * both ends, and half of it has rotted. §A–C are prose about the engines themselves and are
     * exempt — they exist precisely to describe shapes the corpus <i>avoids</i>.
     */
    @Test
    void everySectionDAnchorIsReferencedByAFixture() {
        Set<String> referenced = new LinkedHashSet<>();
        for (Ti4calcFixture fixture : Ti4calcFixture.loadAll()) {
            if (fixture.divergence() != null && fixture.divergence().ref() != null) {
                referenced.add(
                        Ti4calcAgreementComparator.anchorOf(fixture.divergence().ref()));
            }
        }
        List<String> failures = new ArrayList<>();
        for (String anchor : Ti4calcAgreementComparator.sectionDAnchors()) {
            if (!referenced.contains(anchor)) {
                failures.add("DIVERGENCES.md §D entry '#" + anchor + "' is referenced by no fixture. A §D entry is a"
                        + " load-bearing part of this suite — it tells the comparator which fixture to relax — so an"
                        + " unreferenced one is either a stale entry to delete or a fixture that lost its divergence"
                        + " block");
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /**
     * A fixture skipped here must still be compared somewhere, and must say why it is skipped.
     * {@code engineComparable: false} is a statement that the ENGINE tier's translator cannot
     * represent the shape by design — a faction combat modifier, a faction unit upgrade — not a
     * licence to stop comparing: the pipeline tier picks it up with the same oracle numbers and the
     * same tolerance. A fixture compared at neither tier is a file, not a test.
     */
    @Test
    void everyEngineSkipIsJustified() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : Ti4calcFixture.loadAll()) {
            if (fixture.engineComparable()) {
                if (fixture.engineIncomparableReason() != null) {
                    failures.add(
                            fixture.sourceFile()
                                    + " is engineComparable but carries an engineIncomparableReason; the two fields must agree");
                }
                continue;
            }
            if (fixture.engineIncomparableReason() == null
                    || fixture.engineIncomparableReason().isBlank()) {
                failures.add(fixture.sourceFile()
                        + " sets engineComparable: false with no engineIncomparableReason. Say which part of the"
                        + " translator's table cannot express it, so the next reader knows whether it is a design"
                        + " boundary or a gap to close");
            }
            if (fixture.botSetup() == null) {
                failures.add(fixture.sourceFile()
                        + " sets engineComparable: false and carries no botSetup, so it is compared at neither"
                        + " tier — the oracle run behind it is measuring nothing");
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /**
     * The tier partition must be non-degenerate in both directions: dropping the
     * {@code engineComparable} filter silently to {@code false} everywhere, or losing the pipeline
     * fixtures entirely, would leave this suite green while testing far less. Pinned as counts
     * rather than ids so adding a fixture is a one-number edit, and pinned at all because both
     * failures are invisible otherwise.
     */
    @Test
    void theCorpusCoversBothTiers() {
        List<Ti4calcFixture> all = Ti4calcFixture.loadAll();
        long engine = all.stream().filter(Ti4calcFixture::engineComparable).count();
        long pipeline =
                all.stream().filter(fixture -> fixture.botSetup() != null).count();
        assertEquals(51, all.size(), "corpus size");
        // 48 = 51 minus the three the translator cannot represent by design: pipe-03's faction
        // tech (Table B), pipe-08's faction combat modifier (out of scope entirely) and pipe-10's
        // faction unit upgrade (Table A resolves the generic one).
        assertEquals(48, engine, "engine-comparable fixtures");
        assertEquals(10, pipeline, "pipeline fixtures");
    }
}
