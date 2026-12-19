package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;
import ti4.model.NamedCombatModifierModel;

public record SimHypotheticals(
        List<NamedCombatModifierModel> mods,
        List<SimEffect> effects,
        SustainPolicy sustainPolicy,
        boolean gravitonDeclared) {
    public static final SimHypotheticals NONE =
            new SimHypotheticals(List.of(), List.of(), SustainPolicy.RISK_DIRECT_HIT, false);

    public SimHypotheticals {
        Objects.requireNonNull(sustainPolicy, "sustainPolicy");
        mods = List.copyOf(mods);
        effects = List.copyOf(effects);
    }

    public SimHypotheticals(List<NamedCombatModifierModel> mods, boolean gravitonDeclared) {
        this(mods, List.of(), SustainPolicy.RISK_DIRECT_HIT, gravitonDeclared);
    }
}
