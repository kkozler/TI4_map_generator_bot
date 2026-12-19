package ti4.service.combat.sim;

/**
 * Tallies from a Monte Carlo combat simulation over {@link #iterations} independent battles.
 *
 * <p>Counts are exact integers, so {@code attackerWins + defenderWins + draws == iterations}
 * always holds. Survivor counts index by number of surviving units: {@code
 * attackerSurvivorCounts()[k]} is the number of iterations in which exactly {@code k} attacker
 * units survived the battle (array length is initial unit count + 1).
 *
 * <p><b>Ground battles</b> ({@link SimCombatKind#GROUND}): the survivor histograms count only
 * non-{@link SimUnitTags#STRUCTURE_FODDER} survivors, on both sides — the engine excludes
 * fodder at scoring time, so a defeated side whose fodder physically remains records 0
 * survivors, and no consumer needs to post-filter fodder out of these histograms or the
 * expectations derived from them. Array lengths still use the full initial unit count (fodder
 * included), so the top entries of a fodder-carrying side are simply never hit. The win/draw
 * counters follow the same basis: a side whose remaining units are all fodder has lost, and a
 * draw is both sides' non-fodder units gone simultaneously (see the ground-mode contract on
 * {@link CombatSimulator}). SPACE histograms are unchanged and count every surviving unit.
 *
 * @param iterations number of simulated battles (> 0)
 * @param attackerWins iterations in which only the attacker had units left
 * @param defenderWins iterations in which only the defender had units left
 * @param draws iterations in which both sides were eliminated in the same round (or the rare
 *     stalemate where neither remaining side could ever hit)
 * @param attackerSurvivorCounts histogram of surviving attacker units per iteration
 * @param defenderSurvivorCounts histogram of surviving defender units per iteration
 */
public record CombatSimResult(
        int iterations,
        int attackerWins,
        int defenderWins,
        int draws,
        int[] attackerSurvivorCounts,
        int[] defenderSurvivorCounts) {

    public CombatSimResult {
        if (iterations <= 0) {
            throw new IllegalArgumentException("iterations must be > 0, got " + iterations);
        }
        if (attackerWins < 0 || defenderWins < 0 || draws < 0) {
            throw new IllegalArgumentException("outcome counts must be >= 0");
        }
        if (attackerWins + defenderWins + draws != iterations) {
            throw new IllegalArgumentException("outcome counts must sum to iterations");
        }
        attackerSurvivorCounts = attackerSurvivorCounts.clone();
        defenderSurvivorCounts = defenderSurvivorCounts.clone();
        if (sum(attackerSurvivorCounts) != iterations || sum(defenderSurvivorCounts) != iterations) {
            throw new IllegalArgumentException("survivor histograms must sum to iterations");
        }
    }

    @Override
    public int[] attackerSurvivorCounts() {
        return attackerSurvivorCounts.clone();
    }

    @Override
    public int[] defenderSurvivorCounts() {
        return defenderSurvivorCounts.clone();
    }

    public double attackerWinProbability() {
        return (double) attackerWins / iterations;
    }

    public double defenderWinProbability() {
        return (double) defenderWins / iterations;
    }

    public double drawProbability() {
        return (double) draws / iterations;
    }

    /** Probability distribution over the number of surviving attacker units (index = survivors). */
    public double[] attackerSurvivorDistribution() {
        return toDistribution(attackerSurvivorCounts);
    }

    /** Probability distribution over the number of surviving defender units (index = survivors). */
    public double[] defenderSurvivorDistribution() {
        return toDistribution(defenderSurvivorCounts);
    }

    public double expectedAttackerSurvivors() {
        return expectedValue(attackerSurvivorCounts);
    }

    public double expectedDefenderSurvivors() {
        return expectedValue(defenderSurvivorCounts);
    }

    private double[] toDistribution(int[] counts) {
        double[] distribution = new double[counts.length];
        for (int i = 0; i < counts.length; i++) {
            distribution[i] = (double) counts[i] / iterations;
        }
        return distribution;
    }

    private double expectedValue(int[] counts) {
        double total = 0;
        for (int survivors = 0; survivors < counts.length; survivors++) {
            total += (double) survivors * counts[survivors];
        }
        return total / iterations;
    }

    private static long sum(int[] counts) {
        long total = 0;
        for (int count : counts) {
            if (count < 0) {
                throw new IllegalArgumentException("survivor counts must be >= 0");
            }
            total += count;
        }
        return total;
    }
}
