package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * TEST-ONLY exact solver for battles with opener volleys (Space Cannon Offense, Anti-Fighter
 * Barrage) — the Milestone 3 extension of testing layer 3 in docs/combat-odds/DESIGN.md. Like
 * {@link ExactCombatSolver} it is an independent oracle: the opener phases are resolved by exact
 * enumeration with a from-scratch reimplementation of the assignment policies (it never calls the
 * engine's {@code SideState}), and every resulting fleet pair is handed to
 * {@link ExactCombatSolver#solve}, with outcome probabilities and survivor histograms mixed by
 * branch weight.
 *
 * <p>Phase resolution mirrors the engine's contract exactly: all of a phase's volleys roll from
 * the phase's entry state — every Space Cannon shooter fires (nothing can be dead before the
 * openers), while an AFB shooter bound to a unit killed by Space Cannon rolls nothing (on the
 * milestone-8 invasion phases: a Space Cannon Defence shooter bound to a defender unit killed by
 * Bombardment rolls nothing) — and each volley's hits are then assigned sequentially in volley
 * input order. Each volley's hit total is an exact Bernoulli convolution over its live shooters'
 * dice; branches with identical hit-point states are merged after every volley. Units that
 * sustained a volley hit enter the combat rounds as {@code startsDamaged} units.
 *
 * <p><b>Ground volleys</b> (milestone 8): {@link SimAssignmentPolicy#GROUND_ALL} volleys
 * (Bombardment, Space Cannon Defence) assign by the engine's ground contract — Sustain Damage on
 * ANY sustainer (mechs included; the ship gate is a Space Cannon concept), highest cost first,
 * then kills in the ground tiers: everything else (the infantry class) first, then committed
 * fighters, then {@link SimUnitTags#STRUCTURE_FODDER} units, then {@link SimUnitTags#MECH} units
 * — cheapest first (input-order ties) within each tier, multi-tag resolving mech before fodder
 * before fighter. The combat rounds after the volleys are still {@link ExactCombatSolver}'s
 * plain cheapest-first battle, so this solver is an exact GROUND oracle only for compositions
 * where the ground tier order coincides with cost order — no fodder and no committed fighters,
 * with every infantry-class unit cheaper than every mech (real infantry/mech costs) — which is
 * the domain the milestone-8 agreement grids stay inside. {@link SimPhase#END_OF_GROUND_ROUND}
 * volleys (Harrow) are NOT openers — the engine re-rolls them at every round's end — and are
 * rejected here; the Harrow oracle is a separate closed-form Markov test.
 */
final class ExactOpenerSolver {

    private ExactOpenerSolver() {}

    static ExactCombatSolver.ExactResult solve(
            List<SimUnit> attackerUnits, List<SimUnit> defenderUnits, List<SimVolley> volleys) {
        for (SimVolley volley : volleys) {
            if (volley.phase() == SimPhase.END_OF_GROUND_ROUND) {
                throw new UnsupportedOperationException(
                        "END_OF_GROUND_ROUND volleys recur at every round's end and are not openers; "
                                + "ExactOpenerSolver cannot model Harrow");
            }
        }
        Map<BranchState, Double> branches = new LinkedHashMap<>();
        branches.put(BranchState.initial(attackerUnits, defenderUnits), 1.0);

        for (SimPhase phase : SimPhase.values()) {
            List<SimVolley> phaseVolleys =
                    volleys.stream().filter(volley -> volley.phase() == phase).toList();
            if (phaseVolleys.isEmpty()) {
                continue;
            }
            Map<BranchState, Double> next = new LinkedHashMap<>();
            for (Map.Entry<BranchState, Double> branch : branches.entrySet()) {
                // Every volley's dice are fixed by the phase's ENTRY state: all of a phase's
                // volleys roll before any of that phase's hits are assigned.
                List<double[]> hitDistributions = new ArrayList<>(phaseVolleys.size());
                for (SimVolley volley : phaseVolleys) {
                    hitDistributions.add(hitDistribution(volley, branch.getKey()));
                }
                Map<BranchState, Double> local = new LinkedHashMap<>();
                local.put(branch.getKey(), branch.getValue());
                for (int v = 0; v < phaseVolleys.size(); v++) {
                    SimVolley volley = phaseVolleys.get(v);
                    double[] dist = hitDistributions.get(v);
                    Map<BranchState, Double> applied = new LinkedHashMap<>();
                    for (Map.Entry<BranchState, Double> state : local.entrySet()) {
                        for (int hits = 0; hits < dist.length; hits++) {
                            if (dist[hits] <= 0) {
                                continue;
                            }
                            BranchState landed =
                                    state.getKey().withVolleyHits(volley, hits, attackerUnits, defenderUnits);
                            applied.merge(landed, state.getValue() * dist[hits], Double::sum);
                        }
                    }
                    local = applied;
                }
                for (Map.Entry<BranchState, Double> state : local.entrySet()) {
                    next.merge(state.getKey(), state.getValue(), Double::sum);
                }
            }
            branches = next;
        }

        double attackerWin = 0;
        double defenderWin = 0;
        double draw = 0;
        double[] attackerSurvivors = new double[attackerUnits.size() + 1];
        double[] defenderSurvivors = new double[defenderUnits.size() + 1];
        for (Map.Entry<BranchState, Double> branch : branches.entrySet()) {
            double weight = branch.getValue();
            List<SimUnit> branchAttacker = survivors(branch.getKey().attackerHp(), attackerUnits);
            List<SimUnit> branchDefender = survivors(branch.getKey().defenderHp(), defenderUnits);
            if (!branchAttacker.isEmpty()
                    && !branchDefender.isEmpty()
                    && branchAttacker.stream().noneMatch(SimUnit::canEverHit)
                    && branchDefender.stream().noneMatch(SimUnit::canEverHit)
                    && branchAttacker.stream().noneMatch(SimUnit::canHitOnFirstRound)
                    && branchDefender.stream().noneMatch(SimUnit::canHitOnFirstRound)) {
                // Stalemate guard mirroring the engine: neither side can ever hit — in round 1 or
                // after — so the combat rounds never end anything: a draw with both sides'
                // survivors intact. A fleet capable only in round 1 is NOT short-circuited here;
                // ExactCombatSolver's layered path rolls its one round and stalemates after.
                draw += weight;
                attackerSurvivors[branchAttacker.size()] += weight;
                defenderSurvivors[branchDefender.size()] += weight;
                continue;
            }
            ExactCombatSolver.ExactResult sub = ExactCombatSolver.solve(branchAttacker, branchDefender);
            attackerWin += weight * sub.attackerWinProbability();
            defenderWin += weight * sub.defenderWinProbability();
            draw += weight * sub.drawProbability();
            // The sub-battle's histogram indexes survivors just like the padded original one.
            double[] subAttackerSurvivors = sub.attackerSurvivorDistribution();
            for (int k = 0; k < subAttackerSurvivors.length; k++) {
                attackerSurvivors[k] += weight * subAttackerSurvivors[k];
            }
            double[] subDefenderSurvivors = sub.defenderSurvivorDistribution();
            for (int k = 0; k < subDefenderSurvivors.length; k++) {
                defenderSurvivors[k] += weight * subDefenderSurvivors[k];
            }
        }
        return new ExactCombatSolver.ExactResult(attackerWin, defenderWin, draw, attackerSurvivors, defenderSurvivors);
    }

    /**
     * Exact distribution of the volley's hit total from the given state: a Bernoulli convolution
     * over the dice of every shooter that fires (a shooter bound to a dead unit rolls nothing;
     * unbound shooters always fire).
     */
    private static double[] hitDistribution(SimVolley volley, BranchState state) {
        List<Integer> shooterHp = volley.targetsAttacker() ? state.defenderHp() : state.attackerHp();
        double[] dist = {1.0};
        for (SimVolleyUnit shooter : volley.shooters()) {
            if (shooter.boundUnitIndex() >= 0 && shooterHp.get(shooter.boundUnitIndex()) <= 0) {
                continue; // the unit carrying this shooter's ability died in an earlier phase
            }
            double pHit = (11 - shooter.hitsOn()) / 10.0;
            for (int die = 0; die < shooter.diceCount(); die++) {
                dist = convolveBernoulli(dist, pHit);
            }
        }
        return dist;
    }

    private static double[] convolveBernoulli(double[] dist, double pHit) {
        double[] next = new double[dist.length + 1];
        for (int k = 0; k < dist.length; k++) {
            next[k] += dist[k] * (1.0 - pHit);
            next[k + 1] += dist[k] * pHit;
        }
        return next;
    }

    /**
     * Applies {@code hits} one at a time under {@code policy} — an independent per-hit greedy
     * reimplementation of the engine's batch assignment (provably equivalent: sustains are always
     * exhausted before any kill). AFB hits kill fighters cheapest-first with no sustain; Space
     * Cannon hits spend the highest-cost undamaged ship sustainer's sustain first (mechs never
     * sustain vs Space Cannon), then kill the cheapest ship — fighters last under the Graviton
     * policy. GROUND_ALL hits (Bombardment / Space Cannon Defence) spend the highest-cost
     * undamaged sustainer regardless of class — a mech's Sustain Damage works against both — and
     * then kill in the ground tiers (see the class javadoc). Ties break by input order; hits
     * with no legal target are discarded.
     */
    private static void applyHits(int hits, int[] hp, List<SimUnit> units, SimAssignmentPolicy policy) {
        for (int hit = 0; hit < hits; hit++) {
            if (policy != SimAssignmentPolicy.AFB_FIGHTERS_ONLY) {
                int sustainer = -1;
                for (int i = 0; i < hp.length; i++) {
                    SimUnit unit = units.get(i);
                    if (hp[i] == 2
                            && unit.sustainDamage()
                            && (unit.ship() || policy == SimAssignmentPolicy.GROUND_ALL)
                            && (sustainer < 0
                                    || unit.cost() > units.get(sustainer).cost())) {
                        sustainer = i;
                    }
                }
                if (sustainer >= 0) {
                    hp[sustainer] = 1;
                    continue;
                }
            }
            int target = killTarget(hp, units, policy);
            if (target < 0) {
                return; // no legal target left: the remaining hits are discarded
            }
            hp[target] = 0;
        }
    }

    private static int killTarget(int[] hp, List<SimUnit> units, SimAssignmentPolicy policy) {
        return switch (policy) {
            case AFB_FIGHTERS_ONLY -> cheapestSurvivor(hp, units, SimUnit::fighter);
            case SPACE_CANNON_SHIPS -> cheapestSurvivor(hp, units, SimUnit::ship);
            case SPACE_CANNON_SHIPS_FIGHTERS_LAST -> {
                int nonFighterShip = cheapestSurvivor(hp, units, unit -> unit.ship() && !unit.fighter());
                yield nonFighterShip >= 0 ? nonFighterShip : cheapestSurvivor(hp, units, SimUnit::fighter);
            }
            // The engine's ground kill tiers: infantry class, committed fighters, structure
            // fodder, mechs — cheapest first within each tier (input-order ties), multi-tag
            // resolving mech before fodder before fighter. Independent reimplementation of
            // SideState's groundKillOrder for the milestone-8 invasion oracle.
            case GROUND_ALL -> {
                int target = -1;
                for (int i = 0; i < hp.length; i++) {
                    if (hp[i] <= 0) {
                        continue;
                    }
                    if (target < 0 || groundTierBeats(units.get(i), units.get(target))) {
                        target = i;
                    }
                }
                yield target;
            }
            // COMBAT_ALL volleys are start-of-combat hook content; this oracle never sees them.
            case COMBAT_ALL ->
                throw new UnsupportedOperationException(
                        "COMBAT_ALL volleys are hook content; ExactOpenerSolver models opener phases only");
        };
    }

    /** Whether {@code candidate} dies before {@code incumbent} under the ground kill tiers. */
    private static boolean groundTierBeats(SimUnit candidate, SimUnit incumbent) {
        int candidateTier = groundKillTier(candidate);
        int incumbentTier = groundKillTier(incumbent);
        if (candidateTier != incumbentTier) {
            return candidateTier < incumbentTier;
        }
        return candidate.cost() < incumbent.cost();
    }

    /** 1 = infantry class, 2 = committed fighters, 3 = structure fodder, 4 = mechs (die last). */
    private static int groundKillTier(SimUnit unit) {
        if ((unit.tags() & SimUnitTags.MECH) != 0) {
            return 4;
        }
        if ((unit.tags() & SimUnitTags.STRUCTURE_FODDER) != 0) {
            return 3;
        }
        return unit.fighter() ? 2 : 1;
    }

    /** Cheapest surviving unit matching {@code eligible} (earliest on cost ties), or -1. */
    private static int cheapestSurvivor(int[] hp, List<SimUnit> units, Predicate<SimUnit> eligible) {
        int target = -1;
        for (int i = 0; i < hp.length; i++) {
            if (hp[i] > 0
                    && eligible.test(units.get(i))
                    && (target < 0 || units.get(i).cost() < units.get(target).cost())) {
                target = i;
            }
        }
        return target;
    }

    /**
     * The units still alive at {@code hp}, in input order; a sustainer standing at 1 hp carries
     * its spent sustain into the combat rounds as a {@code startsDamaged} unit, keeping its
     * first-round threshold (the openers precede combat round 1, so a first-round-only modifier
     * still applies to the sub-battle's opening round).
     */
    private static List<SimUnit> survivors(List<Integer> hp, List<SimUnit> units) {
        List<SimUnit> alive = new ArrayList<>();
        for (int i = 0; i < units.size(); i++) {
            if (hp.get(i) <= 0) {
                continue;
            }
            SimUnit unit = units.get(i);
            boolean damaged = unit.sustainDamage() && hp.get(i) == 1;
            alive.add(
                    damaged == unit.startsDamaged()
                            ? unit
                            : new SimUnit(
                                    unit.diceCount(),
                                    unit.hitsOn(),
                                    unit.firstRoundHitsOn(),
                                    unit.sustainDamage(),
                                    damaged,
                                    unit.fighter(),
                                    unit.ship(),
                                    unit.cost()));
        }
        return alive;
    }

    /**
     * One enumeration branch: both sides' per-unit hit points in input order (2 = undamaged
     * sustainer, 1 = alive, 0 = dead). Boxed lists so record equality merges identical states.
     */
    private record BranchState(List<Integer> attackerHp, List<Integer> defenderHp) {

        static BranchState initial(List<SimUnit> attackerUnits, List<SimUnit> defenderUnits) {
            return new BranchState(initialHp(attackerUnits), initialHp(defenderUnits));
        }

        private static List<Integer> initialHp(List<SimUnit> units) {
            return units.stream()
                    .map(unit -> unit.sustainDamage() && !unit.startsDamaged() ? 2 : 1)
                    .toList();
        }

        /** The state after assigning {@code hits} of {@code volley} to its target side. */
        BranchState withVolleyHits(
                SimVolley volley, int hits, List<SimUnit> attackerUnits, List<SimUnit> defenderUnits) {
            if (hits == 0) {
                return this;
            }
            List<Integer> targetHp = volley.targetsAttacker() ? attackerHp : defenderHp;
            int[] hp = new int[targetHp.size()];
            for (int i = 0; i < hp.length; i++) {
                hp[i] = targetHp.get(i);
            }
            applyHits(hits, hp, volley.targetsAttacker() ? attackerUnits : defenderUnits, volley.policy());
            List<Integer> boxed = new ArrayList<>(hp.length);
            for (int value : hp) {
                boxed.add(value);
            }
            List<Integer> immutable = List.copyOf(boxed);
            return volley.targetsAttacker()
                    ? new BranchState(immutable, defenderHp)
                    : new BranchState(attackerHp, immutable);
        }
    }
}
