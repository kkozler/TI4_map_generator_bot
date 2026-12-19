package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.List;

public record SimUnitGroup(
        String unitId,
        String asyncId,
        int quantity,
        int dicePerUnit,
        int extraDice,
        int hitsOn,
        int firstRoundHitsOn,
        boolean sustainDamage,
        int startsDamagedCount,
        boolean fighter,
        boolean ship,
        double cost,
        int tags) {
    public SimUnitGroup {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be > 0, got " + quantity);
        }
        if (dicePerUnit < 0) {
            throw new IllegalArgumentException("dicePerUnit must be >= 0, got " + dicePerUnit);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (firstRoundHitsOn < 1 || firstRoundHitsOn > 11) {
            throw new IllegalArgumentException("firstRoundHitsOn must be within [1, 11], got " + firstRoundHitsOn);
        }
        if (startsDamagedCount < 0 || startsDamagedCount > quantity) {
            throw new IllegalArgumentException(
                    "startsDamagedCount must be within [0, quantity], got " + startsDamagedCount);
        }
        if (startsDamagedCount > 0 && !sustainDamage) {
            throw new IllegalArgumentException("startsDamagedCount requires sustainDamage");
        }
        if (fighter && !ship) {
            throw new IllegalArgumentException("fighter requires ship");
        }
    }

    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            int firstRoundHitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            boolean fighter,
            boolean ship,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                firstRoundHitsOn,
                sustainDamage,
                startsDamagedCount,
                fighter,
                ship,
                cost,
                0);
    }

    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            boolean fighter,
            boolean ship,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                hitsOn,
                sustainDamage,
                startsDamagedCount,
                fighter,
                ship,
                cost);
    }

    public SimUnitGroup(
            String unitId,
            String asyncId,
            int quantity,
            int dicePerUnit,
            int extraDice,
            int hitsOn,
            boolean sustainDamage,
            int startsDamagedCount,
            double cost) {
        this(
                unitId,
                asyncId,
                quantity,
                dicePerUnit,
                extraDice,
                hitsOn,
                sustainDamage,
                startsDamagedCount,
                false,
                true,
                cost);
    }

    public int totalDice() {
        return Math.max(0, quantity * dicePerUnit + extraDice);
    }

    public List<SimUnit> expand() {
        List<SimUnit> units = new ArrayList<>(quantity);
        int[] dice = distributeDice(quantity, dicePerUnit, extraDice);
        for (int i = 0; i < quantity; i++) {
            units.add(new SimUnit(
                    dice[i],
                    hitsOn,
                    firstRoundHitsOn,
                    sustainDamage,
                    i < startsDamagedCount,
                    fighter,
                    ship,
                    cost,
                    tags));
        }
        return units;
    }

    static int[] distributeDice(int quantity, int dicePerUnit, int extraDice) {
        int[] dice = new int[quantity];
        java.util.Arrays.fill(dice, dicePerUnit);
        int remaining = extraDice;
        for (int i = quantity - 1; i >= 0 && remaining != 0; i--) {
            if (remaining > 0) {
                dice[i] += remaining;
                remaining = 0;
            } else {
                int reduction = Math.min(dice[i], -remaining);
                dice[i] -= reduction;
                remaining += reduction;
            }
        }
        return dice;
    }
}
