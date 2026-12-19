package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

/**
 * The sim-effect hooks one side of a battle carries into the engine: its {@link SimEffect}s plus
 * its {@link SustainPolicy}. {@link #NONE} declares no hook content at all — with it on both
 * sides (and no hook content elsewhere in the request), {@code CombatSimulator} runs the
 * untouched legacy loop (see its dispatch guarantee).
 *
 * @param effects this side's effects, in declaration order (defensively copied); order matters
 *     only among hit-cancellation plays, which are spent in list order
 * @param sustainPolicy how this side spends Sustain Damage under opposing Direct Hit charges
 */
public record SimSideEffects(List<SimEffect> effects, SustainPolicy sustainPolicy) {

    /** No effects, default sustain policy: exactly the pre-Milestone-7 engine behavior. */
    public static final SimSideEffects NONE = new SimSideEffects(List.of(), SustainPolicy.RISK_DIRECT_HIT);

    public SimSideEffects {
        Objects.requireNonNull(effects, "effects");
        Objects.requireNonNull(sustainPolicy, "sustainPolicy");
        effects = List.copyOf(effects);
    }
}
