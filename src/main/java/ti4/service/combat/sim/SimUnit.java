package ti4.service.combat.sim;

public record SimUnit(
        int diceCount,
        int hitsOn,
        int firstRoundHitsOn,
        boolean sustainDamage,
        boolean startsDamaged,
        boolean fighter,
        boolean ship,
        double cost,
        int tags) {
    public SimUnit {
        if (diceCount < 0) {
            throw new IllegalArgumentException("diceCount must be >= 0, got " + diceCount);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (firstRoundHitsOn < 1 || firstRoundHitsOn > 11) {
            throw new IllegalArgumentException("firstRoundHitsOn must be within [1, 11], got " + firstRoundHitsOn);
        }
        if (!Double.isFinite(cost)) {
            throw new IllegalArgumentException("cost must be finite, got " + cost);
        }
        if (startsDamaged && !sustainDamage) {
            throw new IllegalArgumentException("startsDamaged requires sustainDamage");
        }
        if (fighter && !ship) {
            throw new IllegalArgumentException("fighter requires ship");
        }
    }

    public SimUnit(
            int diceCount,
            int hitsOn,
            int firstRoundHitsOn,
            boolean sustainDamage,
            boolean startsDamaged,
            boolean fighter,
            boolean ship,
            double cost) {
        this(diceCount, hitsOn, firstRoundHitsOn, sustainDamage, startsDamaged, fighter, ship, cost, 0);
    }

    public SimUnit(
            int diceCount,
            int hitsOn,
            boolean sustainDamage,
            boolean startsDamaged,
            boolean fighter,
            boolean ship,
            double cost) {
        this(diceCount, hitsOn, hitsOn, sustainDamage, startsDamaged, fighter, ship, cost);
    }

    public SimUnit(int diceCount, int hitsOn, boolean sustainDamage, boolean startsDamaged, double cost) {
        this(diceCount, hitsOn, sustainDamage, startsDamaged, false, true, cost);
    }

    public SimUnit(int diceCount, int hitsOn, boolean sustainDamage, double cost) {
        this(diceCount, hitsOn, sustainDamage, false, cost);
    }

    public double hitProbability() {
        return (11 - hitsOn) / 10.0;
    }

    public double firstRoundHitProbability() {
        return (11 - firstRoundHitsOn) / 10.0;
    }

    public boolean canEverHit() {
        return diceCount > 0 && hitsOn <= 10;
    }

    public boolean canHitOnFirstRound() {
        return diceCount > 0 && firstRoundHitsOn <= 10;
    }
}
