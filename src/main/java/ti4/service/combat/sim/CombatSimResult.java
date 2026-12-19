package ti4.service.combat.sim;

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

    public double[] attackerSurvivorDistribution() {
        return toDistribution(attackerSurvivorCounts);
    }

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
