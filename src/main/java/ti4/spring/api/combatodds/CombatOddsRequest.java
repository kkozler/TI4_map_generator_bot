package ti4.spring.api.combatodds;

import java.util.List;
import java.util.Map;

public record CombatOddsRequest(
        String position,
        String planet,
        CombatOddsScope scope,
        Side attacker,
        Side defender,
        List<String> toggles,
        List<String> assumptions) {

    public CombatOddsRequest {
        toggles = toggles == null ? List.of() : List.copyOf(toggles);
        assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
    }

    public record Side(String faction, Map<String, Integer> units, Map<String, Integer> damaged) {

        public Side {
            units = units == null ? Map.of() : Map.copyOf(units);
            damaged = damaged == null ? Map.of() : Map.copyOf(damaged);
        }
    }
}
