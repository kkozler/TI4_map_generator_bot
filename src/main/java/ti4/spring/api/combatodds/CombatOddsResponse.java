package ti4.spring.api.combatodds;

import java.util.List;

public record CombatOddsResponse(
        Result result, Result baseline, PerSide<List<String>> dropped, PerSide<List<String>> modelled) {

    public record Result(
            double attackerWins,
            double defenderWins,
            double draws,
            double expectedAttackerSurvivors,
            double expectedDefenderSurvivors,
            Double planetTaken,
            int iterations) {}
}
