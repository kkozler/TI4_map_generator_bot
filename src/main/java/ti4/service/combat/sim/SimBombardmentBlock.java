package ti4.service.combat.sim;

public record SimBombardmentBlock(boolean planetaryShield, boolean conventionsOfWar) {
    public static final SimBombardmentBlock NONE = new SimBombardmentBlock(false, false);

    public boolean blocked() {
        return planetaryShield || conventionsOfWar;
    }
}
