package ti4.testUtils;

/**
 * Shared Monte Carlo agreement tolerances for the combat-odds suites — the Bernstein-inequality
 * bounds the odds tests compare estimates against, in one place so a new suite does not have to
 * re-derive them.
 *
 * <p><b>Derivation (no hand tuning).</b> A Monte Carlo estimate of an outcome probability is a
 * binomial proportion: {@code n} independent trials, each a Bernoulli({@code p}), so the estimate
 * {@code p_hat} has standard error {@code sqrt(p(1-p)/n)}. Bernstein's inequality bounds the
 * deviation of a sum of bounded independent variables by both its variance and its range; solving
 * its exponent for {@code c = k^2/2} gives, with probability at least {@code 1 - 2e^-c},
 *
 * <pre>{@code |p_hat - p| <= k*sqrt(p(1-p)/n) + k^2/(3n)}</pre>
 *
 * <p>At the 5-sigma exponent {@code c = 5^2/2 = 12.5} the failure probability is
 * {@code 2e^-12.5 ~ 7.5e-6} and the bound is {@code 5*sqrt(p(1-p)/n) + 25/(3n)}. The additive
 * {@code 25/(3n)} term is Bernstein's exact small-{@code p} correction: it keeps the bound valid
 * in the tails, where the normal approximation underestimates the deviation because a proportion
 * near 0 or 1 has almost no variance but still moves in whole-trial steps. Seeds are fixed in
 * every consuming suite, so this is a deterministic threshold, not a flake budget — there are no
 * retry loops anywhere and there must not be.
 *
 * <p><b>Two independent estimates.</b> When both sides of a comparison are sampled — the ti4calc
 * fixture oracle compares a frozen ti4calc run at {@code n1} trials against a bot run at
 * {@code n2} — the difference of two independent binomial proportions has variance
 * {@code p(1-p)(1/n1 + 1/n2)}, and the range term adds per sample. Substituting into the same
 * inversion gives
 *
 * <pre>{@code |p_hat1 - p_hat2| <= 5*sqrt(p(1-p)*(1/n1 + 1/n2)) + (25/3)*(1/n1 + 1/n2)}</pre>
 *
 * <p>which degenerates to the one-sample bound as {@code n1 -> infinity} (an exact oracle). Using
 * the one-sample form against a sampled oracle would be wrong in the strict direction: it would
 * ignore the oracle's own noise and fail spuriously.
 *
 * <p><b>Plugging in {@code p}.</b> The true {@code p} is unknown; callers pass the better-resolved
 * estimate (the exact solver's value, or the higher-trial-count sample). The bound is not
 * sensitive to that choice at these trial counts — {@code p(1-p)} is flat near its maximum — and
 * substituting an estimate is standard for a 5-sigma screen.
 *
 * <p><b>Existing inline copies are deliberately not retrofitted.</b> Ten suites under
 * {@code ti4.service.combat.sim} carry their own private {@code fiveSigmaTolerance(double)} —
 * {@code CombatSimulatorExactAgreementTest}, {@code CombatSimulatorOpenerAgreementTest},
 * {@code CombatSimulatorGroundAgreementTest}, {@code CombatSimulatorEffectOracleTest},
 * {@code CombatSimulatorGroundEffectOracleTest}, {@code CombatSimulatorHarrowOracleTest},
 * {@code CombatSimulatorRerollOracleTest}, {@code CombatSimulatorRoundFlowOracleTest},
 * {@code ExactCombatSolverTest} and {@code CombatSimulatorPropertyTest}. They are frozen,
 * passing, and each one's seeds and thresholds are a published part of that suite's contract;
 * rewriting ten green suites to share a constant buys nothing and risks a silent behavior change
 * in a safety net. <b>New</b> odds code uses this class.
 */
public final class MonteCarloTolerance {

    private MonteCarloTolerance() {}

    /**
     * Bernstein bound at the 5-sigma exponent for a single Monte Carlo estimate compared against
     * an exactly known probability: {@code 5*sqrt(p(1-p)/n) + 25/(3n)} (see the class doc).
     *
     * @param p the reference probability, in [0, 1]
     * @param n the number of trials behind the estimate (&gt; 0)
     */
    public static double oneSampleFiveSigma(double p, long n) {
        requireProbability(p);
        requirePositive("n", n);
        return 5.0 * Math.sqrt(p * (1.0 - p) / n) + 25.0 / (3.0 * n);
    }

    /**
     * Bernstein bound at the 5-sigma exponent for the difference of two <i>independent</i> Monte
     * Carlo estimates of the same probability:
     * {@code 5*sqrt(p(1-p)*(1/n1 + 1/n2)) + (25/3)*(1/n1 + 1/n2)} (see the class doc).
     *
     * @param p the reference probability, in [0, 1] — pass the better-resolved of the two
     *     estimates
     * @param n1 trials behind the first estimate (&gt; 0)
     * @param n2 trials behind the second estimate (&gt; 0)
     */
    public static double twoSampleFiveSigma(double p, long n1, long n2) {
        requireProbability(p);
        requirePositive("n1", n1);
        requirePositive("n2", n2);
        double inverseTrials = 1.0 / n1 + 1.0 / n2;
        return 5.0 * Math.sqrt(p * (1.0 - p) * inverseTrials) + (25.0 / 3.0) * inverseTrials;
    }

    private static void requireProbability(double p) {
        if (p < 0.0 || p > 1.0) {
            throw new IllegalArgumentException("p must be within [0, 1], got " + p);
        }
    }

    private static void requirePositive(String name, long trials) {
        if (trials <= 0) {
            throw new IllegalArgumentException(name + " must be > 0, got " + trials);
        }
    }
}
