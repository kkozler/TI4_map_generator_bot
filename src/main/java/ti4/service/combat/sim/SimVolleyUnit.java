package ti4.service.combat.sim;

public record SimVolleyUnit(int diceCount, int hitsOn, int boundUnitIndex) {
    public SimVolleyUnit {
        if (diceCount < 0) {
            throw new IllegalArgumentException("diceCount must be >= 0, got " + diceCount);
        }
        if (hitsOn < 1 || hitsOn > 11) {
            throw new IllegalArgumentException("hitsOn must be within [1, 11], got " + hitsOn);
        }
        if (boundUnitIndex < -1) {
            throw new IllegalArgumentException("boundUnitIndex must be >= -1, got " + boundUnitIndex);
        }
    }
}
