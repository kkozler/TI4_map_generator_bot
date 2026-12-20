package ti4.service.combat.sim;

import java.util.List;
import ti4.game.Planet;
import ti4.model.AttachmentModel;
import ti4.model.Mapper;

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
    COMBAT_MODIFIER(Shape.SWITCH_ONLY),
    UNLOCK_LEADER(Shape.BOARD_CHANGE),
    ATTACH(Shape.BOARD_CHANGE),
    CHANGE_UNITS(Shape.UNIT_CHANGE);

    private enum Shape {
        SIM_EFFECT,
        BOARD_FLAG,
        SWITCH_ONLY,
        BOARD_CHANGE,
        UNIT_CHANGE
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

    public boolean changesBoard() {
        return shape == Shape.BOARD_CHANGE;
    }

    public boolean changesUnits() {
        return shape == Shape.UNIT_CHANGE;
    }

    boolean appliesIn(SimEffectEntry.Spec spec, SimEffectContext context) {
        if (this != ATTACH) return true;
        Planet planet = context.tile() == null ? null : context.tile().getUnitHolderFromPlanet(spec.getPlanet());
        AttachmentModel attachment = Mapper.getAttachmentInfo(spec.getAttachment());
        return planet != null
                && attachment != null
                && context.player().getPlanets().contains(spec.getPlanet())
                && !planet.getTokenList().contains(attachment.getImagePath());
    }

    boolean requiredParametersPresent(SimEffectEntry.Spec spec) {
        return switch (this) {
            case START_OF_COMBAT_HITS -> spec.getOrigin() != null;
            case HIT_MULTIPLIER -> spec.getAmount() != null && !spec.getScopes().isEmpty();
            case VOLLEY_HIT_CANCEL -> spec.getPhase() != null;
            case COMBAT_MODIFIER -> spec.getModifier() != null;
            case ATTACH -> spec.getPlanet() != null && spec.getAttachment() != null;
            case CHANGE_UNITS -> spec.getUnits().isEmpty() == (spec.getUnitsFrom() != null);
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
            case AMBUSH,
                    REROLL_VOLLEY_MISSES,
                    GRAVITON,
                    AVOID_DIRECT_HIT,
                    BLITZ,
                    DISABLE,
                    COMBAT_MODIFIER,
                    UNLOCK_LEADER,
                    ATTACH,
                    CHANGE_UNITS -> throw new IllegalStateException(this + " does not build a simulator effect");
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
