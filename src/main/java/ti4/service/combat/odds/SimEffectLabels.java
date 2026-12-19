package ti4.service.combat.odds;

import java.util.LinkedHashSet;
import java.util.List;
import ti4.service.combat.sim.SimEffect;

public final class SimEffectLabels {

    private SimEffectLabels() {}

    public static List<String> sideLabels(
            List<SimEffect> autoEffects, boolean startOfCombatVolley, boolean volleyMissRerolls) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        for (SimEffect effect : autoEffects) {
            labels.add(displayName(effect));
        }
        if (startOfCombatVolley) {
            labels.add("Mentak Ambush");
        }
        if (volleyMissRerolls) {
            labels.add("Ta-Zern rerolls");
        }
        return List.copyOf(labels);
    }

    private static String displayName(SimEffect effect) {
        return switch (effect) {
            case SimEffect.DuraniumArmor ignored -> "Duranium Armor";
            case SimEffect.NonEuclidean ignored -> "Non-Euclidean Shielding";
            case SimEffect.AssaultCannon ignored -> "Assault Cannon";
            case SimEffect.StartOfCombatHits hits ->
                switch (hits.origin()) {
                    case SPLICER -> "Dimensional Splicer";
                    case MAGEN_OMEGA -> "Magen Defense Grid Ω";
                    case RUTHLESS -> "Ruthless";
                };
            case SimEffect.DirectHit hit -> "Direct Hit ×" + hit.count();
            case SimEffect.ShieldsHolding holding -> "Shields Holding ×" + holding.count();
            case SimEffect.EmergencyRepairs ignored -> "Emergency Repairs";
            case SimEffect.SustainRetaliation retaliation ->
                retaliation.triggersOnGroundVolleys() ? "Valkyrie Exoskeleton" : "Reflective Shielding";
            case SimEffect.HitReprisal ignored -> "Valkyrie Particle Weave";
            case SimEffect.CourageousToTheEnd ignored -> "Courageous to the End";
            case SimEffect.ImpulseCore ignored -> "Impulse Core";
            case SimEffect.Devotion ignored -> "Devotion";
            case SimEffect.SelfReroll ignored -> "Munitions Reserves";
            case SimEffect.HitCancel ignored -> "hit cancellation";
            case SimEffect.WarFunding ignored -> "War Funding";
            case SimEffect.HitMultiplier ignored -> "X-89 Bacterial Weapon ΩΩ";
            case SimEffect.VolleyHitCancel ignored -> "volley hit cancellation";
        };
    }
}
