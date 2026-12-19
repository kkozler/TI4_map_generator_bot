package ti4.service.combat.sim;

/**
 * Tallies from a Monte Carlo campaign simulation ({@code CombatSimulator.simulateCampaign}) over
 * {@link #iterations} independent space-then-ground runs.
 *
 * <p><b>Joint classification.</b> Every iteration lands in exactly one of the four joint
 * buckets, so {@code planetsTaken + spaceNotWon + groundLosses + groundMutualAnnihilations ==
 * iterations} always holds:
 *
 * <ul>
 *   <li>{@link #planetsTaken}: the invasion gate opened AND the ground battle was an attacker
 *       win — the only bucket in which the planet changes hands.
 *   <li>{@link #spaceNotWon}: a contested space leg was not won (loss, mutual annihilation, or
 *       stalemate draw) — no invasion ran and no invasion dice were consumed. Always 0 when
 *       {@link #spaceContested} is false.
 *   <li>{@link #groundLosses}: the invasion ran and the defenders' ground forces prevailed.
 *   <li>{@link #groundMutualAnnihilations}: the invasion ran and the ground battle was a draw —
 *       mutual annihilation, or the rare repair-cap/never-hit stalemate — which leaves the
 *       planet with the defender (LRR control: a player retains control until an opponent gains
 *       it).
 * </ul>
 *
 * <p><b>Space-leg counters</b> tally the space leg like a standalone battle. When the campaign
 * had no space leg all three are 0; otherwise they sum to {@link #iterations} (an uncontested
 * gauntlet leg still tallies — trivially attacker wins unless its volleys wiped the fleet).
 *
 * <p><b>Survivor histograms</b> index by number of surviving units, ground legs counting
 * non-{@link SimUnitTags#STRUCTURE_FODDER} units only (the engine's ground scoring basis, so
 * ground expectations are fodder-free by construction). The space histograms sum to the space
 * legs simulated ({@code iterations}, or 0 without a space leg); the ground histograms sum to
 * {@link #invasionsRun()} — they cover ONLY iterations whose invasion actually ran, so the
 * ground expectations are conditional on reaching the ground ("given you get to land, this is
 * what survives"). Renderers wanting unconditional numbers combine them with
 * {@link #spaceNotWon} explicitly.
 *
 * @param iterations number of simulated campaign runs (> 0)
 * @param spaceContested whether a contested space battle gated the invasion (see
 *     {@link SimCampaignSpec#spaceContested()})
 * @param spaceAttackerWins space legs only the attacker survived
 * @param spaceDefenderWins space legs only the defender survived
 * @param spaceDraws space legs both sides lost (or the stalemate fold)
 * @param planetsTaken iterations in which the planet was taken (gate opened, ground won)
 * @param spaceNotWon iterations whose contested space leg was not won (no invasion ran)
 * @param groundLosses iterations whose invasion ran and lost on the ground
 * @param groundMutualAnnihilations iterations whose invasion ran and drew on the ground
 * @param spaceAttackerSurvivorCounts histogram of surviving space attacker units per space leg
 * @param spaceDefenderSurvivorCounts histogram of surviving space defender units per space leg
 * @param groundAttackerSurvivorCounts histogram of surviving (non-fodder) attacker ground
 *     forces per invasion run
 * @param groundDefenderSurvivorCounts histogram of surviving (non-fodder) defender ground
 *     forces per invasion run
 */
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

    /** Iterations whose invasion actually ran — the ground histograms' normalizer. */
    public int invasionsRun() {
        return planetsTaken + groundLosses + groundMutualAnnihilations;
    }

    /** The headline joint number: P(planet taken) over all iterations. */
    public double planetTakenProbability() {
        return (double) planetsTaken / iterations;
    }

    /**
     * P(the defender keeps the planet) — the complement of {@link #planetTakenProbability()}:
     * every not-taken bucket leaves the planet in the defender's hands under LRR control.
     */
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

    /** Expected surviving space attacker units per space leg (0 without a space leg). */
    public double expectedSpaceAttackerSurvivors() {
        return expectedValue(spaceAttackerSurvivorCounts, spaceAttackerWins + spaceDefenderWins + spaceDraws);
    }

    /** Expected surviving space defender units per space leg (0 without a space leg). */
    public double expectedSpaceDefenderSurvivors() {
        return expectedValue(spaceDefenderSurvivorCounts, spaceAttackerWins + spaceDefenderWins + spaceDraws);
    }

    /**
     * Expected surviving (non-fodder) attacker ground forces, conditional on the invasion
     * running (0 when it never ran).
     */
    public double expectedGroundAttackerSurvivors() {
        return expectedValue(groundAttackerSurvivorCounts, invasionsRun());
    }

    /**
     * Expected surviving (non-fodder) defender ground forces, conditional on the invasion
     * running (0 when it never ran).
     */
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
