package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.testUtils.BaseTi4Test;

/**
 * Testing layer 4 of docs/combat-odds/DESIGN.md, <b>PIPELINE tier</b>: the same ti4calc oracle, but
 * reached through the bot's whole chain — a real {@code Game}/{@code Player}/{@code Tile} built by
 * {@code CombatTestHarness}, mapped by {@link CombatSimStateMapper}, run by
 * {@link CombatSimulator}.
 *
 * <p><b>Why a second tier.</b> {@code Ti4calcFixtureAgreementTest} translates a fixture into
 * {@link SimUnit}s directly, in Java, from the fixture's own description. That pins the engine and
 * nothing else: every statement about what a technology <i>does</i> — {@code da} is Duranium
 * Armor, {@code nes} is Non-Euclidean Shielding, {@code asc} is Assault Cannon behind a
 * three-non-fighter-ship gate, {@code x89c4} doubles ground and bombardment hits, {@code amd} is a
 * −1 on the enemy space cannon, Sardakk's {@code unrelenting} is a +1 in
 * {@code combat_modifiers.json}, {@code ac2} is a <i>sustaining</i> Sol carrier — is restated in
 * the translator's own tables there, so the engine tier would agree with itself even if the
 * <b>data</b> said something else entirely. This tier is where that data gets an independent
 * oracle, and it is the only place in the suite that has one.
 *
 * <p><b>Two assertions per fixture, in this order.</b>
 *
 * <ol>
 *   <li><b>The mapping golden.</b> A canonical deterministic rendering of the mapped
 *       {@link SimBattleSpec} must equal the fixture's {@code botSetup.expectedSpec}. Groups are
 *       ordered by (cost, unit id) by the mapper and volleys by construction, so the rendering is
 *       stable across JVMs and runs; it is authored by print-then-paste, never by hand.
 *   <li><b>The statistics.</b> The mapped spec runs on the engine and is compared against ti4calc
 *       by {@link Ti4calcAgreementComparator} — the same tolerance, the same preconditions, the
 *       same divergence rule as the engine tier.
 * </ol>
 *
 * <p>The order is the debugging procedure. A mapping difference is deterministic and diagnosable;
 * a statistical deviation is neither. So when a pipeline fixture fails, the golden is always the
 * first suspect, and only once the spec matches is a deviation evidence about the engine or the
 * data. (The rest of the born-failing procedure — reseed once, then investigate, never widen the
 * tolerance — is on {@link Ti4calcAgreementComparator}.)
 */
class Ti4calcPipelineFixtureTest extends BaseTi4Test {

    /** Bot trials per fixture; the engine tier's count, for the same reason (see that class). */
    private static final int ITERATIONS = 100_000;

    /** Every fixture carrying a bot-side reproduction. */
    static List<Ti4calcFixture> pipelineFixtures() {
        return Ti4calcFixture.loadAll().stream()
                .filter(fixture -> fixture.botSetup() != null)
                .toList();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pipelineFixtures")
    void mappedBattleAgreesWithTi4calc(Ti4calcFixture fixture) {
        Ti4calcPipelineHarness.Built built = Ti4calcPipelineHarness.build(fixture);
        List<String> actual = render(built.spec());
        List<String> expected = fixture.botSetup().expectedSpec();
        assertEquals(
                expected == null ? null : String.join("\n", expected),
                String.join("\n", actual),
                () -> fixture.id() + ": the mapped SimBattleSpec does not match botSetup.expectedSpec. This is a"
                        + " MAPPING difference, which is deterministic — diagnose it before looking at any"
                        + " statistics. If the new rendering is correct, paste it into the fixture's expectedSpec in"
                        + " scripts/ti4calc-fixtures/matrix.ts and regenerate that fixture; never hand-edit the JSON."
                        + " Actual:\n" + String.join("\n", actual));

        long seed = Ti4calcAgreementComparator.seedFor(fixture.id());
        SimBattleSpec spec = built.spec();
        CombatSimResult bot = CombatSimulator.simulate(
                spec.kind(),
                spec.attackerUnits(),
                spec.defenderUnits(),
                spec.volleys(),
                spec.attackerEffects(),
                spec.defenderEffects(),
                ITERATIONS,
                new SplittableRandom(seed));
        Ti4calcAgreementComparator.assertAgrees(fixture, bot, ITERATIONS, seed, "PIPELINE");
    }

    // ---------------------------------------------------------------------------------------
    // Meta-tests
    // ---------------------------------------------------------------------------------------

    /**
     * A pipeline fixture without a golden is half a fixture: it would still compare statistics, but
     * a mapping regression could only ever surface as an unexplained deviation — the exact failure
     * mode the golden exists to convert into a readable diff.
     */
    @Test
    void everyPipelineFixtureCarriesAGolden() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : pipelineFixtures()) {
            List<String> expected = fixture.botSetup().expectedSpec();
            if (expected == null || expected.isEmpty()) {
                failures.add(fixture.sourceFile() + " carries a botSetup with no expectedSpec");
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /**
     * The tier's own premise, pinned: a pipeline player is the printed baseline. If
     * {@code pristinePlayer} ever started researching something, every fixture below would keep
     * passing on shapes where the extra technology happens not to bite, and would then silently
     * mistest the ones where it does — the leak this whole tier is built to notice.
     */
    @Test
    void pipelinePlayersResearchExactlyWhatTheFixtureDeclares() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : pipelineFixtures()) {
            Ti4calcPipelineHarness.Built built = Ti4calcPipelineHarness.build(fixture);
            for (boolean attacking : new boolean[] {true, false}) {
                Ti4calcFixture.BotSide side = fixture.botSetup().side(attacking);
                var player = attacking ? built.attackerPlayer() : built.defenderPlayer();
                List<String> researched = List.copyOf(player.getTechs());
                if (!researched.equals(side.techs())) {
                    failures.add(fixture.id() + " " + (attacking ? "attacker" : "defender") + " (" + side.faction()
                            + ") researched " + researched + " but the fixture declares " + side.techs());
                }
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /**
     * Mapping a battle must leave no footprint — the standing contract on
     * {@link CombatSimStateMapper}, and the reason a declared Direct Hit and a declared Graviton
     * arrive as hypotheticals here rather than as written state. Checked on the two fixtures that
     * declare any what-if at all, since those are the only ones with something to write.
     */
    @Test
    void declaringWhatIfStateWritesNothingToTheGame() {
        List<String> failures = new ArrayList<>();
        for (Ti4calcFixture fixture : pipelineFixtures()) {
            Ti4calcFixture.BotSetup setup = fixture.botSetup();
            if (!setup.attacker().hasHypotheticals() && !setup.defender().hasHypotheticals()) {
                continue;
            }
            Ti4calcPipelineHarness.Built built = Ti4calcPipelineHarness.build(fixture);
            for (var player : built.game().getRealPlayers()) {
                if (!built.game()
                        .getStoredValue(player.getFaction() + "graviton")
                        .isEmpty()) {
                    failures.add(fixture.id() + ": mapping wrote a graviton declaration for " + player.getFaction());
                }
                if (!player.getTempCombatModifiers().isEmpty()
                        || !player.getNewTempCombatModifiers().isEmpty()) {
                    failures.add(
                            fixture.id() + ": mapping wrote a temporary combat modifier for " + player.getFaction());
                }
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    /** The declared what-if routes are exercised at all — a guard against a silently empty tier. */
    @Test
    void theTierExercisesBothDeclarationRoutes() {
        List<Ti4calcFixture> fixtures = pipelineFixtures();
        assertFalse(fixtures.isEmpty(), "the pipeline tier is empty");
        assertTrue(
                fixtures.stream()
                        .anyMatch(fixture -> fixture.botSetup().attacker().directHitCharges() > 0
                                || fixture.botSetup().defender().directHitCharges() > 0),
                "no pipeline fixture declares Direct Hit, so the hypothetical-effect route is untested");
        assertTrue(
                fixtures.stream()
                        .anyMatch(fixture -> fixture.botSetup().attacker().gravitonDeclared()
                                || fixture.botSetup().defender().gravitonDeclared()),
                "no pipeline fixture declares Graviton, so the hypothetical-declaration route is untested");
        assertTrue(
                fixtures.stream().anyMatch(fixture -> fixture.botSetup().surface() == Ti4calcFixture.Surface.INVASION),
                "no pipeline fixture runs the invasion surface");
    }

    // ---------------------------------------------------------------------------------------
    // The canonical spec rendering
    // ---------------------------------------------------------------------------------------

    /**
     * The mapping golden's format: one line per element of the mapped {@link SimBattleSpec}, in the
     * spec's own order — which is deterministic, because the mapper sorts combat and volley groups
     * by (cost, unit id) and emits volleys in a fixed phase order.
     *
     * <p>Every field the engine reads appears, and nothing that it does not: a golden that omitted
     * (say) {@code extra} would let a lost Plasma Scoring die pass as a statistical deviation
     * instead of a one-line diff. {@code tags} is spelled out rather than left as the bitfield
     * integer for the same reason.
     */
    static List<String> render(SimBattleSpec spec) {
        List<String> lines = new ArrayList<>();
        lines.add("kind=" + spec.kind());
        lines.add("bombardmentBlock shield=" + spec.bombardmentBlock().planetaryShield() + " conventions="
                + spec.bombardmentBlock().conventionsOfWar());
        for (SimUnitGroup group : spec.attackerGroups()) {
            lines.add("attacker.group " + renderGroup(group));
        }
        for (SimUnitGroup group : spec.defenderGroups()) {
            lines.add("defender.group " + renderGroup(group));
        }
        for (SimVolleySpec volley : spec.volleySpecs()) {
            lines.add("volley " + volley.phase() + " targetsAttacker=" + volley.targetsAttacker() + " policy="
                    + volley.policy() + " reroll=" + volley.rerollMisses());
            for (SimVolleyGroup group : volley.groups()) {
                lines.add("  volley.group " + group.unitId() + " x" + group.quantity() + " dice="
                        + group.dicePerUnit() + " extra=" + group.extraDice() + " hitsOn=" + group.hitsOn()
                        + " bound=" + group.boundToCombatUnits() + " owner=" + group.ownerName());
            }
        }
        lines.add("attacker.effects=" + renderEffects(spec.attackerEffects()));
        lines.add("attacker.sustainPolicy=" + spec.attackerEffects().sustainPolicy());
        lines.add("defender.effects=" + renderEffects(spec.defenderEffects()));
        lines.add("defender.sustainPolicy=" + spec.defenderEffects().sustainPolicy());
        return lines;
    }

    private static String renderGroup(SimUnitGroup group) {
        return group.unitId() + " x" + group.quantity() + " dice=" + group.dicePerUnit() + " extra="
                + group.extraDice() + " hitsOn=" + group.hitsOn() + " first=" + group.firstRoundHitsOn() + " sustain="
                + group.sustainDamage() + " damaged=" + group.startsDamagedCount() + " fighter=" + group.fighter()
                + " ship=" + group.ship() + " cost=" + group.cost() + " tags=" + renderTags(group.tags());
    }

    private static String renderEffects(SimSideEffects effects) {
        return effects.effects().stream().map(Object::toString).toList().toString();
    }

    /** {@link SimUnitTags} bit names, low bit first; {@code "-"} when none are set. */
    private static String renderTags(int tags) {
        List<String> names = new ArrayList<>();
        if ((tags & SimUnitTags.DIRECT_HIT_IMMUNE) != 0) names.add("DIRECT_HIT_IMMUNE");
        if ((tags & SimUnitTags.DEVOTION_FODDER) != 0) names.add("DEVOTION_FODDER");
        if ((tags & SimUnitTags.WIPES_SIDES_ON_DEATH) != 0) names.add("WIPES_SIDES_ON_DEATH");
        if ((tags & SimUnitTags.MECH) != 0) names.add("MECH");
        if ((tags & SimUnitTags.STRUCTURE_FODDER) != 0) names.add("STRUCTURE_FODDER");
        return names.isEmpty() ? "-" : String.join("|", names);
    }
}
