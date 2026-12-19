package ti4.service.combat.odds;

import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import ti4.service.combat.sim.CombatSimCampaignResult;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.CombatSimulator;
import ti4.service.combat.sim.SimCampaignSpec;

/**
 * The compute choke point every combat-odds surface calls (the milestone-4 battle planner, the
 * milestone-5 in-flow buttons, and the milestone-6 what-if pairs): maps an
 * {@link OddsRequest} through the milestone-3 state mapping — opener-aware
 * ({@link CombatSimStateMapper#mapSpaceCombatWithOpeners}) for pre-battle surfaces, combat rounds
 * only ({@link CombatSimStateMapper#mapSpaceCombat}) for the mid-combat one — and runs the Monte
 * Carlo engine. This
 * class owns the global guardrails — the iteration hard cap and the per-side unit ceiling that
 * surfaces clamp fleet edits against — so no caller can amplify a button press into unbounded
 * work.
 *
 * <p>JDA-free and read-only with respect to game state; at the default 30,000 iterations a
 * 20-vs-20 battle with openers simulates in ~13&nbsp;ms (see the Performance section of
 * docs/combat-odds/DESIGN.md), so callers run it inline on their handler thread.
 */
public final class CombatOddsService {

    /**
     * Default and hard cap on Monte Carlo iterations per request. 30k keeps the binomial
     * standard error of a win probability under ~0.3 percentage points while staying trivially
     * cheap next to map rendering.
     */
    public static final int DEFAULT_ITERATIONS = 30_000;

    /**
     * Ceiling on one side's total unit count that fleet-editing surfaces must clamp against.
     * The engine itself scales fine past this; the cap bounds planner message length and keeps
     * sim time flat under adversarial button-mashing.
     */
    public static final int MAX_UNITS_PER_SIDE = 100;

    private CombatOddsService() {}

    /**
     * Everything a renderer needs from one computation: the request it answered, the mapped
     * battle spec (per-group dice/hit numbers and opener volleys — the "how was this modeled"
     * layer), and the simulation tallies.
     */
    public record OddsOutcome(OddsRequest request, CombatSimStateMapper.SimBattleSpec spec, CombatSimResult result) {}

    /** Computes odds with {@link #DEFAULT_ITERATIONS} and a fresh {@link SplittableRandom}. */
    public static OddsOutcome compute(OddsRequest request) {
        return compute(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    /**
     * Computes odds for {@code request}: maps both sides plus opener volleys and each side's
     * sim-effect hooks (auto-detected ∪ hypothetical), then simulates. {@code iterations} is
     * clamped to {@code [1, DEFAULT_ITERATIONS]} — the cap is not a request parameter callers
     * can raise.
     *
     * @param request the battle to evaluate; never mutated
     * @param iterations requested iteration count, clamped to {@code [1, DEFAULT_ITERATIONS]}
     * @param rng injected randomness — seeded in tests, fresh per request in production
     */
    public static OddsOutcome compute(OddsRequest request, int iterations, RandomGenerator rng) {
        int clampedIterations = Math.clamp(iterations, 1, DEFAULT_ITERATIONS);
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombatWithOpeners(
                request.game(), request.tile(), request.attacker(), request.defender());
        CombatSimResult result = CombatSimulator.simulate(
                spec.attackerUnits(),
                spec.defenderUnits(),
                spec.volleys(),
                spec.attackerEffects(),
                spec.defenderEffects(),
                clampedIterations,
                rng);
        return new OddsOutcome(request, spec, result);
    }

    /**
     * Combat-rounds-only variant of {@link #compute(OddsRequest)}: {@link #DEFAULT_ITERATIONS}
     * and a fresh {@link SplittableRandom}, without opener volleys.
     */
    public static OddsOutcome computeCombatRoundsOnly(OddsRequest request) {
        return computeCombatRoundsOnly(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    /**
     * Computes odds without the pre-combat opener volleys, mapping through
     * {@link CombatSimStateMapper#mapSpaceCombat}: combat rounds only, same {@code [1,
     * DEFAULT_ITERATIONS]} clamp as {@link #compute(OddsRequest, int, RandomGenerator)}. This is
     * the combat-start surface's compute — when odds are requested from inside a live combat,
     * Space Cannon Offense and Anti-Fighter Barrage have already resolved and their casualties
     * are on the board both sides are read from, so simulating them again would double-count.
     * The same exclusion covers the start-of-combat effect family (Assault Cannon, Dimensional
     * Splicer, Mentak Ambush — see {@link CombatSimStateMapper#mapSpaceCombat}); duration
     * effects such as Duranium Armor still apply.
     *
     * @param request the battle to evaluate; never mutated
     * @param iterations requested iteration count, clamped to {@code [1, DEFAULT_ITERATIONS]}
     * @param rng injected randomness — seeded in tests, fresh per request in production
     */
    public static OddsOutcome computeCombatRoundsOnly(OddsRequest request, int iterations, RandomGenerator rng) {
        int clampedIterations = Math.clamp(iterations, 1, DEFAULT_ITERATIONS);
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapSpaceCombat(
                request.game(), request.tile(), request.attacker(), request.defender());
        CombatSimResult result = CombatSimulator.simulate(
                spec.attackerUnits(),
                spec.defenderUnits(),
                spec.volleys(),
                spec.attackerEffects(),
                spec.defenderEffects(),
                clampedIterations,
                rng);
        return new OddsOutcome(request, spec, result);
    }

    /**
     * A paired baseline/what-if computation (the milestone-6 toggle surfaces render these side by
     * side). Both legs ran on common random numbers — the same seed, a fresh
     * {@link SplittableRandom} each — so their difference is the what-if modifiers' effect, not
     * sampling noise, and a no-op what-if reproduces the baseline bit for bit. Cooldown policy is
     * the calling handlers' concern, as with the single-leg computes.
     */
    public record WhatIfOutcome(OddsOutcome baseline, OddsOutcome whatIf) {}

    /**
     * Computes the opener-aware baseline/what-if pair with {@link #DEFAULT_ITERATIONS} and a
     * randomly drawn shared seed. Neither request is mutated.
     */
    public static WhatIfOutcome computeWhatIf(OddsRequest baseline, OddsRequest whatIf) {
        return computeWhatIf(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    /**
     * Seed-pinned pair behind {@link #computeWhatIf(OddsRequest, OddsRequest)}: each leg runs
     * {@link #compute(OddsRequest, int, RandomGenerator)} — same {@code [1, DEFAULT_ITERATIONS]}
     * clamp — with its own {@link SplittableRandom} built from the shared {@code seed}.
     * Package-private so tests can pin the common random numbers.
     */
    static WhatIfOutcome computeWhatIf(OddsRequest baseline, OddsRequest whatIf, int iterations, long seed) {
        return new WhatIfOutcome(
                compute(baseline, iterations, new SplittableRandom(seed)),
                compute(whatIf, iterations, new SplittableRandom(seed)));
    }

    /**
     * Combat-rounds-only variant of {@link #computeWhatIf(OddsRequest, OddsRequest)} for the
     * mid-combat surface: {@link #DEFAULT_ITERATIONS}, a randomly drawn shared seed, no opener
     * volleys on either leg.
     */
    public static WhatIfOutcome computeWhatIfCombatRoundsOnly(OddsRequest baseline, OddsRequest whatIf) {
        return computeWhatIfCombatRoundsOnly(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    /**
     * Seed-pinned pair behind {@link #computeWhatIfCombatRoundsOnly(OddsRequest, OddsRequest)},
     * running {@link #computeCombatRoundsOnly(OddsRequest, int, RandomGenerator)} per leg on the
     * shared {@code seed}. Package-private so tests can pin the common random numbers.
     */
    static WhatIfOutcome computeWhatIfCombatRoundsOnly(
            OddsRequest baseline, OddsRequest whatIf, int iterations, long seed) {
        return new WhatIfOutcome(
                computeCombatRoundsOnly(baseline, iterations, new SplittableRandom(seed)),
                computeCombatRoundsOnly(whatIf, iterations, new SplittableRandom(seed)));
    }

    // ------------------------------------------------------------------------------------------
    // Ground computes (milestone 8). Same guardrails as the space computes: the [1,
    // DEFAULT_ITERATIONS] clamp on every entry point, and MAX_UNITS_PER_SIDE as the per-side
    // ceiling surfaces clamp fleet edits against — applied PER SIDE PER LEG for a campaign (the
    // space attacker, space defender, landing party and garrison are four independently capped
    // sides), so a campaign costs at most two battles of the already-budgeted size per
    // iteration.
    // ------------------------------------------------------------------------------------------

    /**
     * Everything a renderer needs from one ground computation: the request, the mapped GROUND
     * battle spec (groups, invasion volleys, the {@code bombardmentBlock} disclosure), and the
     * ready-to-render figures — {@link OddsResultRenderer.GroundOddsFigures} carries the
     * {@link CombatSimResult} plus both sides' expected surviving ground forces, which equal the
     * result's survivor expectations because ground mappings emit no structure fodder (fodder
     * never reaches the histograms in any case; see {@link CombatSimResult}).
     */
    public record GroundOddsOutcome(
            GroundOddsRequest request,
            CombatSimStateMapper.SimBattleSpec spec,
            OddsResultRenderer.GroundOddsFigures figures) {

        /** The simulation tallies, unwrapped from {@link #figures}. */
        public CombatSimResult result() {
            return figures.result();
        }
    }

    /**
     * Computes rounds-only ground-combat odds with {@link #DEFAULT_ITERATIONS} and a fresh
     * {@link SplittableRandom}; see the parameterized overload.
     */
    public static GroundOddsOutcome computeGroundRoundsOnly(GroundOddsRequest request) {
        return computeGroundRoundsOnly(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    /**
     * Computes ground-combat odds without the invasion opener volleys, mapping through
     * {@link CombatSimStateMapper#mapGroundCombat}: ground combat rounds only, same {@code [1,
     * DEFAULT_ITERATIONS]} clamp as every compute. This is the ground-combat-start surface's
     * compute — when odds are requested from inside a live ground combat, Bombardment and Space
     * Cannon Defence have already resolved and their casualties are on the planet both sides are
     * read from, so simulating them again would double-count; the same exclusion covers the
     * start-of-ground-combat hits (Magen Ω, Ruthless — see the mapping's javadoc). The request's
     * invasion options are ignored: <i>Disable</i> and <i>Blitz</i> only exist during the
     * excluded opener steps.
     *
     * @param request the ground battle to evaluate; never mutated
     * @param iterations requested iteration count, clamped to {@code [1, DEFAULT_ITERATIONS]}
     * @param rng injected randomness — seeded in tests, fresh per request in production
     */
    public static GroundOddsOutcome computeGroundRoundsOnly(
            GroundOddsRequest request, int iterations, RandomGenerator rng) {
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapGroundCombat(
                request.game(), request.tile(), request.planet(), request.attacker(), request.defender());
        return groundOutcome(request, spec, iterations, rng);
    }

    /**
     * Computes invasion odds with {@link #DEFAULT_ITERATIONS} and a fresh
     * {@link SplittableRandom}; see the parameterized overload.
     */
    public static GroundOddsOutcome computeInvasion(GroundOddsRequest request) {
        return computeInvasion(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    /**
     * Computes odds for the full openered ground leg, mapping through
     * {@link CombatSimStateMapper#mapInvasion}: Bombardment, Space Cannon Defence, Harrow, and
     * the ground combat rounds, honoring the request's declared invasion options — the compute
     * behind the two in-flow ground surfaces (the landing preview) and the standalone-invasion
     * half of the planner. No space battle is chained; the campaign compute is
     * {@link #computeCampaign}.
     *
     * @param request the invasion to evaluate; never mutated
     * @param iterations requested iteration count, clamped to {@code [1, DEFAULT_ITERATIONS]}
     * @param rng injected randomness — seeded in tests, fresh per request in production
     */
    public static GroundOddsOutcome computeInvasion(GroundOddsRequest request, int iterations, RandomGenerator rng) {
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapInvasion(
                request.game(),
                request.tile(),
                request.planet(),
                request.attacker(),
                request.defender(),
                request.options());
        return groundOutcome(request, spec, iterations, rng);
    }

    private static GroundOddsOutcome groundOutcome(
            GroundOddsRequest request, CombatSimStateMapper.SimBattleSpec spec, int iterations, RandomGenerator rng) {
        int clampedIterations = Math.clamp(iterations, 1, DEFAULT_ITERATIONS);
        CombatSimResult result = CombatSimulator.simulate(
                spec.kind(),
                spec.attackerUnits(),
                spec.defenderUnits(),
                spec.volleys(),
                spec.attackerEffects(),
                spec.defenderEffects(),
                clampedIterations,
                rng);
        return new GroundOddsOutcome(
                request,
                spec,
                new OddsResultRenderer.GroundOddsFigures(
                        result, result.expectedAttackerSurvivors(), result.expectedDefenderSurvivors()));
    }

    /**
     * Everything the planner's integrated card needs from one campaign computation: the request,
     * the mapped campaign spec (both legs' groups/volleys, the cross-binding table, the
     * invasion spec's {@code bombardmentBlock} disclosure), and the joint tallies.
     */
    public record CampaignOddsOutcome(
            CampaignOddsRequest request, SimCampaignSpec spec, CombatSimCampaignResult result) {}

    /**
     * Computes campaign odds with {@link #DEFAULT_ITERATIONS} and a fresh
     * {@link SplittableRandom}; see the parameterized overload.
     */
    public static CampaignOddsOutcome computeCampaign(CampaignOddsRequest request) {
        return computeCampaign(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    /**
     * Computes the full space-then-ground campaign, mapping through
     * {@link CombatSimStateMapper#mapCampaign} and running
     * {@link CombatSimulator#simulateCampaign}: per iteration the space battle resolves first
     * and the invasion runs only when the gate opens (see the runner's javadoc), with the
     * invasion's bombardment-class shooters cross-bound to the space attacker's survivors — the
     * planet-taken number is the JOINT probability from one consistent sample. One {@code [1,
     * DEFAULT_ITERATIONS]} clamp covers both legs (each iteration runs at most two battles), so
     * a campaign costs at most twice a single compute.
     *
     * @param request the campaign to evaluate; never mutated
     * @param iterations requested iteration count, clamped to {@code [1, DEFAULT_ITERATIONS]}
     * @param rng injected randomness — seeded in tests, fresh per request in production
     */
    public static CampaignOddsOutcome computeCampaign(
            CampaignOddsRequest request, int iterations, RandomGenerator rng) {
        int clampedIterations = Math.clamp(iterations, 1, DEFAULT_ITERATIONS);
        SimCampaignSpec spec = CombatSimStateMapper.mapCampaign(
                request.game(),
                request.tile(),
                request.planet(),
                request.spaceAttacker(),
                request.spaceDefender(),
                request.groundAttacker(),
                request.groundDefender(),
                request.options());
        CombatSimCampaignResult result = CombatSimulator.simulateCampaign(spec, clampedIterations, rng);
        return new CampaignOddsOutcome(request, spec, result);
    }

    /**
     * A paired baseline/what-if ground computation on common random numbers — the M7 CRN
     * doctrine exactly: both legs share one seed, so a no-op what-if reproduces the baseline
     * bit for bit and divergence begins only at the first differing roll.
     */
    public record GroundWhatIfOutcome(GroundOddsOutcome baseline, GroundOddsOutcome whatIf) {}

    /**
     * Computes the rounds-only ground baseline/what-if pair with {@link #DEFAULT_ITERATIONS}
     * and a randomly drawn shared seed. Neither request is mutated.
     */
    public static GroundWhatIfOutcome computeWhatIfGroundRoundsOnly(
            GroundOddsRequest baseline, GroundOddsRequest whatIf) {
        return computeWhatIfGroundRoundsOnly(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    /**
     * Seed-pinned pair behind {@link #computeWhatIfGroundRoundsOnly(GroundOddsRequest,
     * GroundOddsRequest)}, running {@link #computeGroundRoundsOnly(GroundOddsRequest, int,
     * RandomGenerator)} per leg on the shared {@code seed}. Package-private so tests can pin the
     * common random numbers.
     */
    static GroundWhatIfOutcome computeWhatIfGroundRoundsOnly(
            GroundOddsRequest baseline, GroundOddsRequest whatIf, int iterations, long seed) {
        return new GroundWhatIfOutcome(
                computeGroundRoundsOnly(baseline, iterations, new SplittableRandom(seed)),
                computeGroundRoundsOnly(whatIf, iterations, new SplittableRandom(seed)));
    }

    /**
     * Computes the invasion baseline/what-if pair with {@link #DEFAULT_ITERATIONS} and a
     * randomly drawn shared seed. Neither request is mutated.
     */
    public static GroundWhatIfOutcome computeWhatIfInvasion(GroundOddsRequest baseline, GroundOddsRequest whatIf) {
        return computeWhatIfInvasion(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    /**
     * Seed-pinned pair behind {@link #computeWhatIfInvasion(GroundOddsRequest,
     * GroundOddsRequest)}, running {@link #computeInvasion(GroundOddsRequest, int,
     * RandomGenerator)} per leg on the shared {@code seed}. Package-private so tests can pin the
     * common random numbers.
     */
    static GroundWhatIfOutcome computeWhatIfInvasion(
            GroundOddsRequest baseline, GroundOddsRequest whatIf, int iterations, long seed) {
        return new GroundWhatIfOutcome(
                computeInvasion(baseline, iterations, new SplittableRandom(seed)),
                computeInvasion(whatIf, iterations, new SplittableRandom(seed)));
    }

    /**
     * A paired baseline/what-if campaign computation on common random numbers. The M7 CRN
     * doctrine applies per iteration across BOTH chained battles: identical requests reproduce
     * each other bit for bit, and a differing what-if diverges from the first differing roll on
     * — including, inherently, the gate itself (a space leg won on one side of the pair and lost
     * on the other consumes different invasion dice), which is the accepted M7 semantics.
     */
    public record CampaignWhatIfOutcome(CampaignOddsOutcome baseline, CampaignOddsOutcome whatIf) {}

    /**
     * Computes the campaign baseline/what-if pair with {@link #DEFAULT_ITERATIONS} and a
     * randomly drawn shared seed. Neither request is mutated.
     */
    public static CampaignWhatIfOutcome computeWhatIfCampaign(
            CampaignOddsRequest baseline, CampaignOddsRequest whatIf) {
        return computeWhatIfCampaign(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    /**
     * Seed-pinned pair behind {@link #computeWhatIfCampaign(CampaignOddsRequest,
     * CampaignOddsRequest)}, running {@link #computeCampaign(CampaignOddsRequest, int,
     * RandomGenerator)} per leg on the shared {@code seed}. Package-private so tests can pin the
     * common random numbers.
     */
    static CampaignWhatIfOutcome computeWhatIfCampaign(
            CampaignOddsRequest baseline, CampaignOddsRequest whatIf, int iterations, long seed) {
        return new CampaignWhatIfOutcome(
                computeCampaign(baseline, iterations, new SplittableRandom(seed)),
                computeCampaign(whatIf, iterations, new SplittableRandom(seed)));
    }
}
