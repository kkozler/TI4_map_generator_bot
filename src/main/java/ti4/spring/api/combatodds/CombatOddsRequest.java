package ti4.spring.api.combatodds;

import java.util.List;
import java.util.Map;

public record CombatOddsRequest(String position, String planet, CombatOddsScope scope, Side attacker, Side defender) {

    public record Side(
            String faction,
            Map<String, Integer> units,
            Map<String, Integer> damaged,
            List<String> techs,
            Integer pds,
            List<String> switches) {

        public Side {
            units = units == null ? Map.of() : Map.copyOf(units);
            damaged = damaged == null ? Map.of() : Map.copyOf(damaged);
            techs = techs == null ? null : List.copyOf(techs);
            switches = switches == null ? List.of() : List.copyOf(switches);
        }
    }
}
