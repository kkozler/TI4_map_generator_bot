package ti4.service.combat.sim;

public enum SimEffectAmount {
    HELD_COPIES,
    HALF_TRADE_GOODS,
    GALVANIZED_ON_PLANET;

    int resolve(SimEffectContext context, int copies) {
        return switch (this) {
            case HELD_COPIES -> copies;
            case HALF_TRADE_GOODS -> context.player().getTg() / 2;
            case GALVANIZED_ON_PLANET ->
                context.planet() == null
                        ? 0
                        : context.planet()
                                .getGalvanizedUnitCount(context.player().getColorID());
        };
    }
}
