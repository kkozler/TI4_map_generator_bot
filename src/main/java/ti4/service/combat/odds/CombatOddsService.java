package ti4.service.combat.odds;

import java.util.SplittableRandom;
import java.util.random.RandomGenerator;
import ti4.service.combat.sim.CombatSimCampaignResult;
import ti4.service.combat.sim.CombatSimResult;
import ti4.service.combat.sim.CombatSimStateMapper;
import ti4.service.combat.sim.CombatSimulator;
import ti4.service.combat.sim.SimCampaignSpec;

public final class CombatOddsService {
    public static final int DEFAULT_ITERATIONS = 30_000;

    public static final int MAX_UNITS_PER_SIDE = 100;

    public static final int MAX_UNITS_PER_TYPE = 99;

    public record GroundOddsFigures(
            CombatSimResult result, double expectedAttackerGroundForces, double expectedDefenderGroundForces) {}

    private CombatOddsService() {}

    public record OddsOutcome(OddsRequest request, CombatSimStateMapper.SimBattleSpec spec, CombatSimResult result) {}

    public static OddsOutcome compute(OddsRequest request) {
        return compute(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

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

    public static OddsOutcome computeCombatRoundsOnly(OddsRequest request) {
        return computeCombatRoundsOnly(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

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

    public record WhatIfOutcome(OddsOutcome baseline, OddsOutcome whatIf) {}

    public static WhatIfOutcome computeWhatIf(OddsRequest baseline, OddsRequest whatIf) {
        return computeWhatIf(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    static WhatIfOutcome computeWhatIf(OddsRequest baseline, OddsRequest whatIf, int iterations, long seed) {
        return new WhatIfOutcome(
                compute(baseline, iterations, new SplittableRandom(seed)),
                compute(whatIf, iterations, new SplittableRandom(seed)));
    }

    public static WhatIfOutcome computeWhatIfCombatRoundsOnly(OddsRequest baseline, OddsRequest whatIf) {
        return computeWhatIfCombatRoundsOnly(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    static WhatIfOutcome computeWhatIfCombatRoundsOnly(
            OddsRequest baseline, OddsRequest whatIf, int iterations, long seed) {
        return new WhatIfOutcome(
                computeCombatRoundsOnly(baseline, iterations, new SplittableRandom(seed)),
                computeCombatRoundsOnly(whatIf, iterations, new SplittableRandom(seed)));
    }

    public record GroundOddsOutcome(
            GroundOddsRequest request, CombatSimStateMapper.SimBattleSpec spec, GroundOddsFigures figures) {
        public CombatSimResult result() {
            return figures.result();
        }
    }

    public static GroundOddsOutcome computeGroundRoundsOnly(GroundOddsRequest request) {
        return computeGroundRoundsOnly(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

    public static GroundOddsOutcome computeGroundRoundsOnly(
            GroundOddsRequest request, int iterations, RandomGenerator rng) {
        CombatSimStateMapper.SimBattleSpec spec = CombatSimStateMapper.mapGroundCombat(
                request.game(), request.tile(), request.planet(), request.attacker(), request.defender());
        return groundOutcome(request, spec, iterations, rng);
    }

    public static GroundOddsOutcome computeInvasion(GroundOddsRequest request) {
        return computeInvasion(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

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
                new GroundOddsFigures(result, result.expectedAttackerSurvivors(), result.expectedDefenderSurvivors()));
    }

    public record CampaignOddsOutcome(
            CampaignOddsRequest request, SimCampaignSpec spec, CombatSimCampaignResult result) {}

    public static CampaignOddsOutcome computeCampaign(CampaignOddsRequest request) {
        return computeCampaign(request, DEFAULT_ITERATIONS, new SplittableRandom());
    }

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

    public record GroundWhatIfOutcome(GroundOddsOutcome baseline, GroundOddsOutcome whatIf) {}

    public static GroundWhatIfOutcome computeWhatIfGroundRoundsOnly(
            GroundOddsRequest baseline, GroundOddsRequest whatIf) {
        return computeWhatIfGroundRoundsOnly(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    static GroundWhatIfOutcome computeWhatIfGroundRoundsOnly(
            GroundOddsRequest baseline, GroundOddsRequest whatIf, int iterations, long seed) {
        return new GroundWhatIfOutcome(
                computeGroundRoundsOnly(baseline, iterations, new SplittableRandom(seed)),
                computeGroundRoundsOnly(whatIf, iterations, new SplittableRandom(seed)));
    }

    public static GroundWhatIfOutcome computeWhatIfInvasion(GroundOddsRequest baseline, GroundOddsRequest whatIf) {
        return computeWhatIfInvasion(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    static GroundWhatIfOutcome computeWhatIfInvasion(
            GroundOddsRequest baseline, GroundOddsRequest whatIf, int iterations, long seed) {
        return new GroundWhatIfOutcome(
                computeInvasion(baseline, iterations, new SplittableRandom(seed)),
                computeInvasion(whatIf, iterations, new SplittableRandom(seed)));
    }

    public record CampaignWhatIfOutcome(CampaignOddsOutcome baseline, CampaignOddsOutcome whatIf) {}

    public static CampaignWhatIfOutcome computeWhatIfCampaign(
            CampaignOddsRequest baseline, CampaignOddsRequest whatIf) {
        return computeWhatIfCampaign(baseline, whatIf, DEFAULT_ITERATIONS, new SplittableRandom().nextLong());
    }

    static CampaignWhatIfOutcome computeWhatIfCampaign(
            CampaignOddsRequest baseline, CampaignOddsRequest whatIf, int iterations, long seed) {
        return new CampaignWhatIfOutcome(
                computeCampaign(baseline, iterations, new SplittableRandom(seed)),
                computeCampaign(whatIf, iterations, new SplittableRandom(seed)));
    }
}
