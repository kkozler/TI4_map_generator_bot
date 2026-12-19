package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;

public record SimSideEffects(List<SimEffect> effects, SustainPolicy sustainPolicy) {
    public static final SimSideEffects NONE = new SimSideEffects(List.of(), SustainPolicy.RISK_DIRECT_HIT);

    public SimSideEffects {
        Objects.requireNonNull(effects, "effects");
        Objects.requireNonNull(sustainPolicy, "sustainPolicy");
        effects = List.copyOf(effects);
    }
}
