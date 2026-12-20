package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import ti4.model.ModelInterface;

@Data
public class SimEffectEntry implements ModelInterface {

    public enum Mode {
        AUTO,
        SWITCH
    }

    public enum Combat {
        SPACE,
        GROUND,
        ANY;

        boolean covers(boolean ground) {
            return this == ANY || (this == GROUND) == ground;
        }
    }

    public enum Role {
        ATTACKER,
        DEFENDER,
        EITHER;

        boolean allows(boolean attacking) {
            return this == EITHER || (this == ATTACKER) == attacking;
        }
    }

    public enum GrantType {
        TECH(true),
        TECH_READY(false),
        ABILITY(true),
        UNIT(true),
        LEADER_UNLOCKED(true),
        LEADER_LOCKED(true),
        LEADER_READY(false),
        ACTION_CARD(false),
        PROMISSORY(false);

        private final boolean readableFromBoard;

        GrantType(boolean readableFromBoard) {
            this.readableFromBoard = readableFromBoard;
        }

        public boolean readableFromBoard() {
            return readableFromBoard;
        }
    }

    @Data
    public static class Grant {
        private GrantType type;
        private String alias;
    }

    @Data
    public static class Spec {
        private SimEffectType type;
        private Integer amount;
        private SimEffectAmount amountFrom;
        private Integer maxUses;
        private List<String> triggerTags = new ArrayList<>();
        private boolean groundVolleys;
        private boolean nonFighterFirst;
        private SimEffect.StartOfCombatHits.Origin origin;
        private SimPhase phase;
        private List<String> scopes = new ArrayList<>();
        private String modifier;
        private Map<String, Integer> units = new LinkedHashMap<>();
        private SimUnitSource unitsFrom;
        private String planet;
        private String attachment;
    }

    @Data
    public static class Toggle {
        private String token;
        private String fallbackName;
        private boolean showCopies;
        private String description;
        private String groundDescription;
        private String descriptionForOne;

        public String descriptionFor(boolean ground, int amount) {
            String text = description;
            if (ground && groundDescription != null) {
                text = groundDescription;
            }
            if (amount == 1 && descriptionForOne != null) {
                text = descriptionForOne;
            }
            return text.replace("{amount}", Integer.toString(amount));
        }
    }

    private String alias;
    private Mode mode;
    private Combat combat;
    private boolean openersOnly;
    private Role role = Role.EITHER;
    private List<Grant> grantedBy = new ArrayList<>();
    private List<SimEffectCondition> conditions = new ArrayList<>();
    private Spec effect;
    private Toggle toggle;

    public boolean isValid() {
        if (StringUtils.isBlank(alias) || mode == null || combat == null || role == null) return false;
        if (effect == null || effect.getType() == null) return false;
        if (grantedBy.stream().anyMatch(grant -> grant.getType() == null || StringUtils.isBlank(grant.getAlias()))) {
            return false;
        }
        if (!effect.getType().requiredParametersPresent(effect)) return false;
        if (effect.getType() == SimEffectType.UNLOCK_LEADER && !grantsOnlyLockedLeaders()) return false;
        return mode == Mode.AUTO ? validAuto() : validSwitch();
    }

    private boolean grantsOnlyLockedLeaders() {
        return !grantedBy.isEmpty() && grantedBy.stream().allMatch(grant -> grant.getType() == GrantType.LEADER_LOCKED);
    }

    private boolean validAuto() {
        return toggle == null
                && role == Role.EITHER
                && !effect.getType().changesBoard()
                && effect.getAmountFrom() != SimEffectAmount.HELD_COPIES
                && grantedBy.stream().allMatch(grant -> grant.getType().readableFromBoard());
    }

    private boolean validSwitch() {
        return toggle != null
                && effect.getType().switchable()
                && StringUtils.isNotBlank(toggle.getToken())
                && StringUtils.isNotBlank(toggle.getFallbackName())
                && StringUtils.isNotBlank(toggle.getDescription());
    }
}
