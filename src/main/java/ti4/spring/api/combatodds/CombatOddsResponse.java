package ti4.spring.api.combatodds;

import java.util.List;

public record CombatOddsResponse(
        Result result,
        Result baseline,
        List<Toggle> toggles,
        List<Toggle> assumptions,
        List<String> dropped,
        Modelled modelled) {

    public record Result(
            double attackerWins,
            double defenderWins,
            double draws,
            double expectedAttackerSurvivors,
            double expectedDefenderSurvivors,
            Double planetTaken,
            int iterations) {}

    public record Toggle(String token, String label, String description, boolean on) {}

    public record Modelled(List<String> attacker, List<String> defender) {}
}
