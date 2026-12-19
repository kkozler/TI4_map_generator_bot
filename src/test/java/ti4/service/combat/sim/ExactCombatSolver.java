package ti4.service.combat.sim;

import java.util.List;

/**
 * TEST-ONLY exact solver for plain battles (dice + hit values + sustain, including pre-damaged
 * sustainers, no abilities) — the
 * independent oracle of testing layer 3 in docs/combat-odds/DESIGN.md. A different algorithm
 * with different failure modes than the Monte Carlo engine, used to validate the MC machinery.
 *
 * <p>Key observation: because hit assignment is deterministic and greedy (sustain on the
 * highest-cost sustainers first, then destroy the cheapest units first) and there is no repair,
 * a side's state is fully determined by the cumulative number of hits it has absorbed. The
 * battle is therefore a Markov chain over (attackerDamage, defenderDamage), and exact outcome
 * probabilities follow from dynamic programming over exact binomial-product hit distributions,
 * processing states in increasing total-damage order and renormalizing away the both-sides-miss
 * self-loop.
 *
 * <p><b>First-round thresholds:</b> when any rolling unit's {@link SimUnit#firstRoundHitsOn()}
 * differs from its steady threshold, the renormalized self-loop is invalid for round 1 (a
 * both-miss first round proceeds to a <i>different</i> hit profile, not back to the same one), so
 * the solve is layered: one un-renormalized round-1 transition from the initial state using the
 * first-round hit distributions — terminal states score directly, the both-miss residual stays at
 * the initial state — and the steady-state DP then runs seeded from the resulting mass. Mass
 * seeded into a state where neither side can hit at its steady threshold is scored as a stalemate
 * draw with both sides' survivors, mirroring the engine's guard. When no unit differs, the
 * original single-pass DP runs untouched.
 */
final class ExactCombatSolver {

    /** Exact battle outcome: probabilities and per-side survivor distributions (index = survivors). */
    record ExactResult(
            double attackerWinProbability,
            double defenderWinProbability,
            double drawProbability,
            double[] attackerSurvivorDistribution,
            double[] defenderSurvivorDistribution) {}

    private ExactCombatSolver() {}

    static ExactResult solve(List<SimUnit> attackerUnits, List<SimUnit> defenderUnits) {
        SolverSide attacker = new SolverSide(attackerUnits);
        SolverSide defender = new SolverSide(defenderUnits);
        return solve(attacker, defender, attacker.firstRoundDiffers || defender.firstRoundDiffers);
    }

    /**
     * Forces the layered first-round machinery even when every unit's first-round threshold
     * equals its steady one — mathematically identical to {@link #solve(List, List)} in that
     * case, used by tests to validate the layering against the single-pass DP.
     */
    static ExactResult solveForcedLayered(List<SimUnit> attackerUnits, List<SimUnit> defenderUnits) {
        return solve(new SolverSide(attackerUnits), new SolverSide(defenderUnits), true);
    }

    private static ExactResult solve(SolverSide attacker, SolverSide defender, boolean layered) {
        double[][] mass = new double[attacker.capacity + 1][defender.capacity + 1];
        if (layered && attacker.capacity > 0 && defender.capacity > 0) {
            // Un-renormalized round-1 transition from the (non-terminal) initial state: every
            // (hits, hits) pair moves its exact probability mass, including the both-miss pair,
            // which leaves its residual at the initial state for the steady DP to continue from.
            double[] attackerHitDist = attacker.firstRoundHitDistribution;
            double[] defenderHitDist = defender.firstRoundHitDistribution;
            for (int hitsByAttacker = 0; hitsByAttacker < attackerHitDist.length; hitsByAttacker++) {
                double pa = attackerHitDist[hitsByAttacker];
                if (pa <= 0) {
                    continue;
                }
                for (int hitsByDefender = 0; hitsByDefender < defenderHitDist.length; hitsByDefender++) {
                    double p = pa * defenderHitDist[hitsByDefender];
                    if (p <= 0) {
                        continue;
                    }
                    int nextA = Math.min(hitsByDefender, attacker.capacity);
                    int nextB = Math.min(hitsByAttacker, defender.capacity);
                    mass[nextA][nextB] += p;
                }
            }
        } else {
            // Either nothing distinguishes round 1, or a side is already empty (the initial
            // state is terminal and no combat round is ever rolled).
            mass[0][0] = 1.0;
        }
        return runSteadyDp(attacker, defender, mass, layered);
    }

    /**
     * The steady-state DP over the seeded {@code mass} distribution. With {@code
     * scoreStalemates}, mass at a state where neither side can hit at its steady threshold is
     * scored as a draw with that state's survivors (reachable only via a round-1 layer, matching
     * the engine rolling its one first round and then declaring the stalemate); without it, such
     * a state is outside the solver's domain and throws — the original single-pass behavior.
     */
    private static ExactResult runSteadyDp(
            SolverSide attacker, SolverSide defender, double[][] mass, boolean scoreStalemates) {
        double attackerWin = 0;
        double defenderWin = 0;
        double draw = 0;
        double[] attackerSurvivors = new double[attacker.aliveCount[0] + 1];
        double[] defenderSurvivors = new double[defender.aliveCount[0] + 1];

        // Transitions strictly increase dA + dB, so increasing-total-damage order is topological.
        for (int total = 0; total <= attacker.capacity + defender.capacity; total++) {
            for (int dA = Math.max(0, total - defender.capacity); dA <= Math.min(total, attacker.capacity); dA++) {
                int dB = total - dA;
                double m = mass[dA][dB];
                if (m <= 0) {
                    continue;
                }
                boolean attackerDead = dA == attacker.capacity;
                boolean defenderDead = dB == defender.capacity;
                if (attackerDead || defenderDead) {
                    if (attackerDead && defenderDead) {
                        draw += m;
                    } else if (defenderDead) {
                        attackerWin += m;
                    } else {
                        defenderWin += m;
                    }
                    attackerSurvivors[attacker.aliveCount[dA]] += m;
                    defenderSurvivors[defender.aliveCount[dB]] += m;
                    continue;
                }

                double[] attackerHitDist = attacker.hitDistribution[dA];
                double[] defenderHitDist = defender.hitDistribution[dB];
                double selfLoop = attackerHitDist[0] * defenderHitDist[0];
                if (selfLoop >= 1.0 - 1e-12) {
                    if (scoreStalemates) {
                        draw += m;
                        attackerSurvivors[attacker.aliveCount[dA]] += m;
                        defenderSurvivors[defender.aliveCount[dB]] += m;
                        continue;
                    }
                    throw new IllegalStateException(
                            "Stalemate state (neither side can hit) is outside the solver's domain");
                }
                double renorm = 1.0 / (1.0 - selfLoop);
                for (int hitsByAttacker = 0; hitsByAttacker < attackerHitDist.length; hitsByAttacker++) {
                    double pa = attackerHitDist[hitsByAttacker];
                    if (pa <= 0) {
                        continue;
                    }
                    for (int hitsByDefender = 0; hitsByDefender < defenderHitDist.length; hitsByDefender++) {
                        if (hitsByAttacker == 0 && hitsByDefender == 0) {
                            continue;
                        }
                        double p = pa * defenderHitDist[hitsByDefender];
                        if (p <= 0) {
                            continue;
                        }
                        int nextA = Math.min(dA + hitsByDefender, attacker.capacity);
                        int nextB = Math.min(dB + hitsByAttacker, defender.capacity);
                        mass[nextA][nextB] += m * p * renorm;
                    }
                }
            }
        }

        return new ExactResult(attackerWin, defenderWin, draw, attackerSurvivors, defenderSurvivors);
    }

    /**
     * Per-side precomputation: for every cumulative damage level d, which units are still alive
     * (via an independent reimplementation of the assignment heuristic, applied one hit at a
     * time) and the exact distribution of hits those units roll in a steady-state round. The
     * first-round hit distribution is only precomputed at damage 0 — the initial state is the
     * only state a round-1 transition can start from.
     */
    private static final class SolverSide {
        final int capacity; // total hits the side can absorb = units + sustainers
        final int[] aliveCount; // by damage level
        final double[][] hitDistribution; // by damage level; [k] = P(k hits) at steady thresholds
        final double[] firstRoundHitDistribution; // at damage 0; [k] = P(k hits) at first-round thresholds
        final boolean firstRoundDiffers; // any rolling unit with firstRoundHitsOn != hitsOn

        SolverSide(List<SimUnit> units) {
            // A pre-damaged sustainer has already spent its sustain, so it absorbs 1 hit, not 2.
            int spareSustains = (int) units.stream()
                    .filter(unit -> unit.sustainDamage() && !unit.startsDamaged())
                    .count();
            capacity = units.size() + spareSustains;
            aliveCount = new int[capacity + 1];
            hitDistribution = new double[capacity + 1][];
            for (int damage = 0; damage <= capacity; damage++) {
                int[] hp = applyDamage(units, damage);
                int alive = 0;
                double[] dist = new double[] {1.0};
                for (int i = 0; i < units.size(); i++) {
                    if (hp[i] <= 0) {
                        continue;
                    }
                    alive++;
                    SimUnit unit = units.get(i);
                    for (int die = 0; die < unit.diceCount(); die++) {
                        dist = convolveBernoulli(dist, unit.hitProbability());
                    }
                }
                aliveCount[damage] = alive;
                hitDistribution[damage] = dist;
            }

            double[] firstRoundDist = new double[] {1.0};
            for (SimUnit unit : units) {
                for (int die = 0; die < unit.diceCount(); die++) {
                    firstRoundDist = convolveBernoulli(firstRoundDist, unit.firstRoundHitProbability());
                }
            }
            firstRoundHitDistribution = firstRoundDist;
            firstRoundDiffers =
                    units.stream().anyMatch(unit -> unit.diceCount() > 0 && unit.firstRoundHitsOn() != unit.hitsOn());
        }

        /** Applies {@code damage} hits one at a time with the assignment heuristic; returns hp per unit. */
        private static int[] applyDamage(List<SimUnit> units, int damage) {
            int[] hp = new int[units.size()];
            for (int i = 0; i < units.size(); i++) {
                SimUnit unit = units.get(i);
                hp[i] = unit.sustainDamage() && !unit.startsDamaged() ? 2 : 1;
            }
            for (int hit = 0; hit < damage; hit++) {
                // Prefer an unused sustain on the highest-cost sustainer (earliest on ties).
                int target = -1;
                for (int i = 0; i < hp.length; i++) {
                    if (hp[i] == 2
                            && (target < 0
                                    || units.get(i).cost() > units.get(target).cost())) {
                        target = i;
                    }
                }
                if (target >= 0) {
                    hp[target] = 1;
                    continue;
                }
                // Otherwise destroy the cheapest surviving unit (earliest on ties).
                for (int i = 0; i < hp.length; i++) {
                    if (hp[i] > 0
                            && (target < 0
                                    || units.get(i).cost() < units.get(target).cost())) {
                        target = i;
                    }
                }
                if (target < 0) {
                    throw new IllegalArgumentException("damage exceeds side capacity");
                }
                hp[target] = 0;
            }
            return hp;
        }

        private static double[] convolveBernoulli(double[] dist, double pHit) {
            double[] next = new double[dist.length + 1];
            for (int k = 0; k < dist.length; k++) {
                next[k] += dist[k] * (1.0 - pHit);
                next[k + 1] += dist[k] * pHit;
            }
            return next;
        }
    }
}
