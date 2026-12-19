package ti4.service.combat.sim;

public record CombatSimCampaignResult(
        int iterations,
        boolean spaceContested,
        int spaceAttackerWins,
        int spaceDefenderWins,
        int spaceDraws,
        int planetsTaken,
        int spaceNotWon,
        int groundLosses,
        int groundMutualAnnihilations,
        int[] spaceAttackerSurvivorCounts,
        int[] spaceDefenderSurvivorCounts,
        int[] groundAttackerSurvivorCounts,
        int[] groundDefenderSurvivorCounts) {
    public CombatSimCampaignResult {
        if (iterations <= 0) {
            throw new IllegalArgumentException("iterations must be > 0, got " + iterations);
        }
        if (spaceAttackerWins < 0
                || spaceDefenderWins < 0
                || spaceDraws < 0
                || planetsTaken < 0
                || spaceNotWon < 0
                || groundLosses < 0
                || groundMutualAnnihilations < 0) {
            throw new IllegalArgumentException("outcome counts must be >= 0");
        }
        if (planetsTaken + spaceNotWon + groundLosses + groundMutualAnnihilations != iterations) {
            throw new IllegalArgumentException("joint outcome counts must sum to iterations");
        }
        int spaceLegs = spaceAttackerWins + spaceDefenderWins + spaceDraws;
        if (spaceLegs != 0 && spaceLegs != iterations) {
            throw new IllegalArgumentException("space-leg counts must sum to iterations or all be 0");
        }
        if (!spaceContested && spaceNotWon != 0) {
            throw new IllegalArgumentException("spaceNotWon requires a contested space leg");
        }
        spaceAttackerSurvivorCounts = spaceAttackerSurvivorCounts.clone();
        spaceDefenderSurvivorCounts = spaceDefenderSurvivorCounts.clone();
        groundAttackerSurvivorCounts = groundAttackerSurvivorCounts.clone();
        groundDefenderSurvivorCounts = groundDefenderSurvivorCounts.clone();
        if (sum(spaceAttackerSurvivorCounts) != spaceLegs || sum(spaceDefenderSurvivorCounts) != spaceLegs) {
            throw new IllegalArgumentException("space survivor histograms must sum to the space legs simulated");
        }
        int invasionsRun = planetsTaken + groundLosses + groundMutualAnnihilations;
        if (sum(groundAttackerSurvivorCounts) != invasionsRun || sum(groundDefenderSurvivorCounts) != invasionsRun) {
            throw new IllegalArgumentException("ground survivor histograms must sum to the invasions run");
        }
    }

    @Override
    public int[] spaceAttackerSurvivorCounts() {
        return spaceAttackerSurvivorCounts.clone();
    }

    @Override
    public int[] spaceDefenderSurvivorCounts() {
        return spaceDefenderSurvivorCounts.clone();
    }

    @Override
    public int[] groundAttackerSurvivorCounts() {
        return groundAttackerSurvivorCounts.clone();
    }

    @Override
    public int[] groundDefenderSurvivorCounts() {
        return groundDefenderSurvivorCounts.clone();
    }

    public int invasionsRun() {
        return planetsTaken + groundLosses + groundMutualAnnihilations;
    }

    public double planetTakenProbability() {
        return (double) planetsTaken / iterations;
    }

    public double defendersHoldProbability() {
        return (double) (iterations - planetsTaken) / iterations;
    }

    public double spaceAttackerWinProbability() {
        return (double) spaceAttackerWins / iterations;
    }

    public double spaceDefenderWinProbability() {
        return (double) spaceDefenderWins / iterations;
    }

    public double spaceDrawProbability() {
        return (double) spaceDraws / iterations;
    }

    public double expectedSpaceAttackerSurvivors() {
        return expectedValue(spaceAttackerSurvivorCounts, spaceAttackerWins + spaceDefenderWins + spaceDraws);
    }

    public double expectedSpaceDefenderSurvivors() {
        return expectedValue(spaceDefenderSurvivorCounts, spaceAttackerWins + spaceDefenderWins + spaceDraws);
    }

    public double expectedGroundAttackerSurvivors() {
        return expectedValue(groundAttackerSurvivorCounts, invasionsRun());
    }

    public double expectedGroundDefenderSurvivors() {
        return expectedValue(groundDefenderSurvivorCounts, invasionsRun());
    }

    private static double expectedValue(int[] counts, int normalizer) {
        if (normalizer == 0) {
            return 0;
        }
        double total = 0;
        for (int survivors = 0; survivors < counts.length; survivors++) {
            total += (double) survivors * counts[survivors];
        }
        return total / normalizer;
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
