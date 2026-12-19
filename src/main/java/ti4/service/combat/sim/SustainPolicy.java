package ti4.service.combat.sim;

/**
 * How a side spends Sustain Damage while the opposing side holds unspent
 * {@link SimEffect.DirectHit} charges. The policy is conditional on those charges: with none
 * remaining (including none declared at all), both policies sustain identically — a flat
 * never-sustain would be a pure handicap in a Direct-Hit-free battle.
 */
public enum SustainPolicy {
    /**
     * Default, mirroring today's behavior: sustain whenever possible. While opposing Direct Hit
     * charges remain, Direct-Hit-immune sustainers are spent before vulnerable ones (the real
     * auto-assign's dn2-first block).
     */
    RISK_DIRECT_HIT,
    /**
     * While opposing Direct Hit charges remain, Direct-Hit-vulnerable units do not sustain at all
     * — their hits fall through to kills; immune units always sustain. Once the charges are
     * exhausted, sustaining resumes in full.
     */
    AVOID_DIRECT_HIT
}
