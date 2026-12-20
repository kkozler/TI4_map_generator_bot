package ti4.service.combat.sim;

import java.util.List;

public enum SimEffectType {
    DIRECT_HIT(Shape.SIM_EFFECT),
    SHIELDS_HOLDING(Shape.SIM_EFFECT),
    HIT_CANCEL(Shape.SIM_EFFECT),
    NON_EUCLIDEAN(Shape.SIM_EFFECT),
    DURANIUM_ARMOR(Shape.SIM_EFFECT),
    EMERGENCY_REPAIRS(Shape.SIM_EFFECT),
    SUSTAIN_RETALIATION(Shape.SIM_EFFECT),
    HIT_REPRISAL(Shape.SIM_EFFECT),
    COURAGEOUS_TO_THE_END(Shape.SIM_EFFECT),
    ASSAULT_CANNON(Shape.SIM_EFFECT),
    START_OF_COMBAT_HITS(Shape.SIM_EFFECT),
    IMPULSE_CORE(Shape.SIM_EFFECT),
    DEVOTION(Shape.SIM_EFFECT),
    SELF_REROLL(Shape.SIM_EFFECT),
    WAR_FUNDING(Shape.SIM_EFFECT),
    HIT_MULTIPLIER(Shape.SIM_EFFECT),
    VOLLEY_HIT_CANCEL(Shape.SIM_EFFECT),
    AMBUSH(Shape.BOARD_FLAG),
    REROLL_VOLLEY_MISSES(Shape.BOARD_FLAG),
    GRAVITON(Shape.SWITCH_ONLY),
    AVOID_DIRECT_HIT(Shape.SWITCH_ONLY),
    BLITZ(Shape.SWITCH_ONLY),
    DISABLE(Shape.SWITCH_ONLY),
    COMBAT_MODIFIER(Shape.SWITCH_ONLY);

    private enum Shape {
        SIM_EFFECT,
        BOARD_FLAG,
        SWITCH_ONLY
    }

    private final Shape shape;

    SimEffectType(Shape shape) {
        this.shape = shape;
    }

    public boolean buildsSimEffect() {
        return shape == Shape.SIM_EFFECT;
    }

    public boolean switchable() {
        return shape != Shape.BOARD_FLAG;
    }

    boolean requiredParametersPresent(SimEffectEntry.Spec spec) {
        return switch (this) {
            case START_OF_COMBAT_HITS -> spec.getOrigin() != null;
            case HIT_MULTIPLIER -> spec.getAmount() != null && !spec.getScopes().isEmpty();
            case VOLLEY_HIT_CANCEL -> spec.getPhase() != null;
            case COMBAT_MODIFIER -> spec.getModifier() != null;
            default -> true;
        };
    }

    public SimEffect build(SimEffectEntry.Spec spec, int amount) {
        return switch (this) {
            case DIRECT_HIT -> new SimEffect.DirectHit(amount);
            case SHIELDS_HOLDING -> new SimEffect.ShieldsHolding(amount);
            case HIT_CANCEL -> new SimEffect.HitCancel(amount);
            case NON_EUCLIDEAN -> new SimEffect.NonEuclidean();
            case DURANIUM_ARMOR -> new SimEffect.DuraniumArmor();
            case EMERGENCY_REPAIRS -> new SimEffect.EmergencyRepairs();
            case SUSTAIN_RETALIATION ->
                new SimEffect.SustainRetaliation(
                        amount,
                        spec.getMaxUses() == null ? Integer.MAX_VALUE : spec.getMaxUses(),
                        unitTagMask(spec.getTriggerTags()),
                        spec.isGroundVolleys());
            case HIT_REPRISAL -> new SimEffect.HitReprisal(amount);
            case COURAGEOUS_TO_THE_END -> new SimEffect.CourageousToTheEnd();
            case ASSAULT_CANNON -> new SimEffect.AssaultCannon();
            case START_OF_COMBAT_HITS ->
                new SimEffect.StartOfCombatHits(amount, spec.isNonFighterFirst(), spec.getOrigin());
            case IMPULSE_CORE -> new SimEffect.ImpulseCore();
            case DEVOTION -> new SimEffect.Devotion();
            case SELF_REROLL -> new SimEffect.SelfReroll(amount);
            case WAR_FUNDING -> new SimEffect.WarFunding();
            case HIT_MULTIPLIER -> new SimEffect.HitMultiplier(amount, hitMultiplierScopeMask(spec.getScopes()));
            case VOLLEY_HIT_CANCEL -> new SimEffect.VolleyHitCancel(amount, spec.getPhase());
            case AMBUSH, REROLL_VOLLEY_MISSES, GRAVITON, AVOID_DIRECT_HIT, BLITZ, DISABLE, COMBAT_MODIFIER ->
                throw new IllegalStateException(this + " does not build a simulator effect");
        };
    }

    private static int unitTagMask(List<String> tags) {
        int mask = 0;
        for (String tag : tags) {
            mask |= switch (tag) {
                case "DIRECT_HIT_IMMUNE" -> SimUnitTags.DIRECT_HIT_IMMUNE;
                case "DEVOTION_FODDER" -> SimUnitTags.DEVOTION_FODDER;
                case "WIPES_SIDES_ON_DEATH" -> SimUnitTags.WIPES_SIDES_ON_DEATH;
                case "MECH" -> SimUnitTags.MECH;
                case "STRUCTURE_FODDER" -> SimUnitTags.STRUCTURE_FODDER;
                default -> throw new IllegalArgumentException("Unknown unit tag " + tag);
            };
        }
        return mask;
    }

    private static int hitMultiplierScopeMask(List<String> scopes) {
        int mask = 0;
        for (String scope : scopes) {
            mask |= switch (scope) {
                case "GROUND_COMBAT_ROUNDS" -> SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS;
                case "BOMBARDMENT" -> SimEffect.HitMultiplier.BOMBARDMENT;
                default -> throw new IllegalArgumentException("Unknown hit multiplier scope " + scope);
            };
        }
        return mask;
    }
}
