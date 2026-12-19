package ti4.service.combat.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ti4.service.combat.odds.CombatOddsService;
import ti4.service.combat.odds.OddsRequest;
import ti4.service.combat.sim.CombatSimStateMapper.SimBattleSpec;
import ti4.testUtils.BaseTi4Test;

/**
 * Ties the ti4calc pipeline tier to the code path production actually runs.
 *
 * <p>{@code Ti4calcPipelineFixtureTest} maps a fixture and calls {@link CombatSimulator} directly,
 * which is what lets it choose its own iteration count and seed. Every real surface instead goes
 * through {@link CombatOddsService}, the compute choke point — so the oracle only says anything
 * about the shipped product for as long as those two do the same thing. This suite pins that:
 * for the same game state and the same seed, {@code CombatOddsService.compute} must produce the
 * service's mapped spec and simulation <i>exactly</i>, trial for trial and bin for bin.
 *
 * <p>It is a drift guard, not a rules test. If the service ever grows a step the direct call does
 * not have — a different mapping entry point, a pre-pass over the spec, its own RNG — this fails
 * and the pipeline tier's guarantee has to be re-established rather than quietly weakened.
 *
 * <p>Run at {@link CombatOddsService#DEFAULT_ITERATIONS} because that is the service's hard cap:
 * asking for more is silently clamped, so a comparison above it would compare different trial
 * counts and pass for the wrong reason.
 *
 * <p><b>Why the results are compared field by field.</b> {@link CombatSimResult} is a record with
 * {@code int[]} components, so its generated {@code equals} is reference equality on the
 * histograms and would report two identical runs as unequal.
 */
class Ti4calcServiceMirrorTest extends BaseTi4Test {

    /** The service's own cap; asking for more is clamped, so this is the only comparable count. */
    private static final int ITERATIONS = CombatOddsService.DEFAULT_ITERATIONS;

    /** Fixed seed, shared by both legs — the whole point is that they consume dice identically. */
    private static final long SEED = 0x5E_C0DE_5EEDL;

    /**
     * Three space pipeline fixtures spanning what the service's mapping has to carry: opener-less
     * combat rounds with an auto-detected effect and a declared one (pipe-02), a Space Cannon
     * opener with an extra-die modifier (pipe-05), and an opener whose assignment policy comes
     * from a declared what-if (pipe-07). The invasion fixture is deliberately absent — the service
     * routes invasions through {@code computeInvasion} and a {@code GroundOddsRequest}, a
     * different entry point with its own tests.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"pipe-02-duranium", "pipe-05-plasma-scoring", "pipe-07-graviton"})
    void serviceComputeEqualsTheDirectCall(String fixtureId) {
        Ti4calcFixture fixture = Ti4calcFixture.load(fixtureId + ".json");
        Ti4calcPipelineHarness.Built built = Ti4calcPipelineHarness.build(fixture);

        CombatOddsService.OddsOutcome service = CombatOddsService.compute(
                new OddsRequest(built.game(), built.tile(), built.attacker(), built.defender()),
                ITERATIONS,
                new SplittableRandom(SEED));

        SimBattleSpec direct = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                built.game(), built.tile(), built.attacker(), built.defender());
        CombatSimResult directResult = CombatSimulator.simulate(
                direct.attackerUnits(),
                direct.defenderUnits(),
                direct.volleys(),
                direct.attackerEffects(),
                direct.defenderEffects(),
                ITERATIONS,
                new SplittableRandom(SEED));

        List<String> expectedSpec = Ti4calcPipelineFixtureTest.render(direct);
        assertEquals(
                String.join("\n", expectedSpec),
                String.join("\n", Ti4calcPipelineFixtureTest.render(service.spec())),
                fixtureId + ": the service mapped a different battle than the direct call");
        assertResultsMatch(fixtureId, directResult, service.result());
    }

    private static void assertResultsMatch(String fixtureId, CombatSimResult expected, CombatSimResult actual) {
        assertEquals(expected.iterations(), actual.iterations(), fixtureId + ": iterations");
        assertEquals(expected.attackerWins(), actual.attackerWins(), fixtureId + ": attacker wins");
        assertEquals(expected.defenderWins(), actual.defenderWins(), fixtureId + ": defender wins");
        assertEquals(expected.draws(), actual.draws(), fixtureId + ": draws");
        assertArrayEquals(
                expected.attackerSurvivorCounts(),
                actual.attackerSurvivorCounts(),
                fixtureId + ": attacker survivor histogram");
        assertArrayEquals(
                expected.defenderSurvivorCounts(),
                actual.defenderSurvivorCounts(),
                fixtureId + ": defender survivor histogram");
    }
}
