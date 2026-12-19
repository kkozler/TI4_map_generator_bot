package ti4.service.combat.sim;

import java.util.List;
import java.util.Objects;
import ti4.model.NamedCombatModifierModel;

/**
 * One side's what-if state for a simulated combat (milestones 6-7 of docs/combat-odds/DESIGN.md):
 * combat options the player holds but has <b>not</b> declared, injected into the state mapping as
 * if they had been. {@code mods} join the side's declared temporary modifiers in
 * {@code CombatSimStateMapper} — same opponent-targeting and roll-type filters, same ONE_ROUND
 * first-round partition, same dedup — so a hypothetical modifier maps exactly like declaring it
 * would, without touching {@code Player} state. {@code effects} are hypothetical
 * {@link SimEffect}s, merged after the side's auto-detected effects into the mapped
 * {@code SimSideEffects} (exact duplicates of an auto-detected effect collapse — see
 * {@code CombatSimStateMapper}); {@code sustainPolicy} is threaded through as the side's engine
 * sustain policy. {@code gravitonDeclared} marks a hypothetical Graviton Laser System
 * declaration: Space Cannon volleys against this side's opponents get the fighters-last
 * assignment policy, without the {@code <faction>graviton} stored value the real declaration
 * writes. Graviton stays a named field rather than a {@link SimEffect} because it is mapper-level
 * volley assignment policy, not an engine effect.
 *
 * @param mods hypothetical flat hit modifiers, in declaration order (defensively copied)
 * @param effects hypothetical sim effects, in declaration order (defensively copied)
 * @param sustainPolicy the side's Sustain Damage policy under opposing Direct Hit charges
 *     ({@link SustainPolicy#RISK_DIRECT_HIT} is the no-what-if default)
 * @param gravitonDeclared whether Graviton Laser System is hypothetically declared
 */
public record SimHypotheticals(
        List<NamedCombatModifierModel> mods,
        List<SimEffect> effects,
        SustainPolicy sustainPolicy,
        boolean gravitonDeclared) {

    /** The no-what-ifs state every plain mapping runs with. */
    public static final SimHypotheticals NONE =
            new SimHypotheticals(List.of(), List.of(), SustainPolicy.RISK_DIRECT_HIT, false);

    public SimHypotheticals {
        Objects.requireNonNull(sustainPolicy, "sustainPolicy");
        mods = List.copyOf(mods);
        effects = List.copyOf(effects);
    }

    /**
     * Modifier-and-graviton-only what-ifs (no hypothetical effects, default sustain policy) —
     * the milestone-6 shape; see the canonical constructor.
     */
    public SimHypotheticals(List<NamedCombatModifierModel> mods, boolean gravitonDeclared) {
        this(mods, List.of(), SustainPolicy.RISK_DIRECT_HIT, gravitonDeclared);
    }
}
