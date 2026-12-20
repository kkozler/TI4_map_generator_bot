package ti4.spring.api.combatodds;

import java.util.List;
import ti4.service.combat.odds.whatif.WhatIfToggles;

public record CombatOddsOptions(PerSide<SideOptions> sides) {

    public record SideOptions(List<Unit> units, List<Tech> techs, List<Switch> switches) {}

    public record Unit(String asyncId, String name, boolean sustains) {}

    public record Tech(String id, String name, boolean researched, boolean unitUpgrade) {}

    public record Switch(String token, String label, WhatIfToggles.ToggleKind kind, String description) {}
}
