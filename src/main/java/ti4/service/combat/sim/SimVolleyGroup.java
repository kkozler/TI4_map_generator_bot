package ti4.service.combat.sim;

import java.util.Objects;

public record SimVolleyGroup(
        String unitId,
        String asyncId,
        String ownerName,
        int quantity,
        int dicePerUnit,
        int extraDice,
        int hitsOn,
        boolean boundToCombatUnits) {
    public SimVolleyGroup {
        Objects.requireNonNull(unitId, "unitId");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be > 0, got " + quantity);
        }
        if (dicePerUnit < 0) {
            throw new IllegalArgumentException("dicePerUnit must be >= 0, got " + dicePerUnit);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
    }

    public int totalDice() {
        return Math.max(0, quantity * dicePerUnit + extraDice);
    }
}
