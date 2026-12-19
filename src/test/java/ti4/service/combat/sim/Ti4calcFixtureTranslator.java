package ti4.service.combat.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ti4.model.Mapper;
import ti4.model.UnitModel;

/**
 * Translates a {@link Ti4calcFixture}'s ti4calc battle spec into an equivalent
 * {@link CombatSimulator} request — engine vocabulary only: {@link SimUnit}s, {@link SimVolley}s,
 * {@link SimSideEffects} and a {@link SustainPolicy}. Nothing here touches {@code Game},
 * {@code Player} or {@link CombatSimStateMapper}: the oracle's job is to pin the <i>engine</i>
 * against an independent implementation of the same rules, so anything the bot's mapper decides
 * is deliberately out of the loop.
 *
 * <p>Unit statistics come from the bot's own data ({@link Mapper#getUnit}), not from constants
 * transcribed out of ti4calc. That is the point: if the two data sets ever disagree, the
 * agreement test must fail. {@code Ti4calcFixtureDataPinTest} pins the exact values this
 * translator relies on so that a data regression fails there first, by name, instead of surfacing
 * as an unexplained statistical deviation.
 *
 * <p><b>Two places, four seams.</b> {@link #translate} dispatches on the fixture's place and every
 * per-place decision lives in one of four methods: {@link #modelIdFor} is the unit table,
 * {@link #buildUnits} the composition rule, {@link #buildVolleys} the opener set, and
 * {@link #buildEffects} the effect table. The guards, the galvanize rule and the damaged-entry
 * rule are place-independent and are shared.
 *
 * <p><b>A flagship's stat line is a faction's, not a unit type's.</b> Every other unit resolves to
 * one bot model id regardless of who is flying it; the flagship resolves through
 * {@link #FACTION_FLAGSHIP_MODEL_IDS} on the side's declared faction, because that is how both
 * engines store it — ti4calc as a {@code type: 'faction'} {@code transformUnit} over a stat-less
 * base unit, the bot as one {@code UnitModel} per faction. The faction is otherwise deliberately
 * inert in this corpus: it reaches nothing but this lookup, which is only safe because every
 * fixture's faction was checked entry by entry against
 * {@code getParticipantBattleEffects}' unconditional push of {@code type: 'faction'} effects
 * (see the faction-tier constraints in {@code scripts/ti4calc-fixtures/matrix.ts}).
 *
 * <p><b>A ground battle is ground forces plus shooters.</b> Only infantry and mechs become
 * {@link SimUnit}s: bombarding ships and defending PDS never fight, are never targeted and never
 * die in either engine, so they enter solely as unbound {@link SimVolley} shooters — the same
 * treatment space gives a PDS. That asymmetry is invisible in the win rates and very visible in
 * ti4calc's survivor strings, which list every unit a side still holds regardless of place; see
 * {@link Ti4calcFixture#comparableSurvivorCount}.
 *
 * <p><b>Everything unmapped throws.</b> A fixture shape this translator does not understand must
 * fail loudly rather than quietly translate to something plausible — a silently wrong translation
 * makes the oracle agree with the bot about the wrong battle, which is worse than no oracle.
 */
public final class Ti4calcFixtureTranslator {

    private Ti4calcFixtureTranslator() {}

    // ---------------------------------------------------------------------------------------
    // Table A — unit models
    // ---------------------------------------------------------------------------------------

    /**
     * ti4calc space unit types this translator maps, in the order units are laid out on a side.
     * The order is ti4calc's {@code diePriority} ascending (most valuable first), which is also
     * the reverse of the bot's cost-ascending kill order, so the two engines walk the same list
     * from opposite ends and destroy the same unit — see {@code DIVERGENCES.md} §A on kill order.
     * Within a type, units that enter damaged come first (mirroring {@link SimUnitGroup#expand()}
     * and ti4calc's {@code damageUnits}, which both mark the first N of the type).
     *
     * <p>The flagship sits second, between the war sun and the dreadnought, and the two orders
     * still coincide there: ti4calc gives it {@code diePriority} 20 against the war sun's 10 and
     * the dreadnought's 40 ({@code core/unit.ts:188, 202, 172}), and every bot flagship in Table C
     * costs 8 against the war sun's 12 and the dreadnought's 4. Only the <i>sustain</i> order
     * inverts (ti4calc spends the dreadnought's charge first, the bot the flagship's), which is
     * count-neutral in a plain fight and is why {@link #guardSpaceComparability} still refuses two
     * sustainer types whenever Direct Hit, Duranium Armor or Emergency Repairs is in play.
     */
    private static final List<String> SPACE_UNIT_ORDER =
            List.of("warsun", "flagship", "dreadnought", "carrier", "cruiser", "destroyer", "fighter");

    /**
     * ti4calc ground unit types that become {@link SimUnit}s, in the same {@code diePriority}
     * ascending order as {@link #SPACE_UNIT_ORDER} (mech 50 at {@code core/unit.ts:237}, infantry
     * 80 at {@code :220}). Ground membership requires {@code isGroundForce}
     * ({@code core/unitGet.ts:301-309}), and mech and infantry are the only two units that have
     * it — so this list is exhaustive, not a selection.
     */
    private static final List<String> GROUND_UNIT_ORDER = List.of("mech", "infantry");

    /**
     * ti4calc unit types that shoot the attacker's Bombardment volley in a ground fixture, again
     * in {@code diePriority} ascending order. They are shooters and never {@link SimUnit}s: a
     * ship cannot fight, be targeted or die on the ground in either engine.
     */
    private static final List<String> GROUND_BOMBARDMENT_ORDER = List.of("warsun", "dreadnought");

    /**
     * Every ti4calc unit type a ground fixture's <b>attacker</b> may field: the ground forces it
     * lands plus the ships that bombard for them. A PDS is not among them — ti4calc gates the
     * attacker's Space Cannon behind {@code battle.place === 'space'} ({@code core/battle.ts:196}),
     * so an attacking PDS on the ground would be silently inert, which is exactly the kind of
     * quiet mistranslation this class exists to prevent.
     */
    private static final List<String> GROUND_ATTACKER_TYPES = List.of("warsun", "dreadnought", "mech", "infantry");

    /**
     * Every ti4calc unit type a ground fixture's <b>defender</b> may field: its ground forces plus
     * the PDS, whose Space Cannon is the only defensive opener a ground battle has. Defending
     * ships are excluded because they would do nothing but pad the survivor string.
     */
    private static final List<String> GROUND_DEFENDER_TYPES = List.of("mech", "infantry", "pds");

    /**
     * ti4calc unit type to bot {@code UnitModel} id, base and upgraded.
     *
     * <p>{@code flagship} has deliberately <b>no entry</b>: its statistics are a property of the
     * faction, not of the unit type. ti4calc's base flagship carries no combat roll at all
     * ({@code core/unit.ts:192-204} — "flagship has minimal data, the factions modify it") and
     * every stat line comes from that faction's {@code type: 'faction'} {@code transformUnit}.
     * The bot models the same thing as one {@code UnitModel} per faction, so the lookup is
     * {@link #FACTION_FLAGSHIP_MODEL_IDS} keyed by the side's declared faction, resolved ahead of
     * this table in {@link #modelIdFor}. The factionless {@code flagship} model in
     * {@code baseUnits.json} is <i>not</i> used: every fixture names a real faction, and silently
     * falling back to a generic stat line is exactly the kind of plausible mistranslation this
     * class exists to prevent.
     */
    private static final Map<String, String> BASE_MODEL_IDS = Map.of(
            "warsun", "warsun",
            "dreadnought", "dreadnought",
            "carrier", "carrier",
            "cruiser", "cruiser",
            "destroyer", "destroyer",
            "fighter", "fighter",
            "mech", "mech",
            "infantry", "infantry",
            "pds", "pds");

    /**
     * Upgraded model ids. War sun and mech have no entry: ti4calc's {@code getAllUnitUpgrades()}
     * ({@code core/battleeffect/unitUpgrades.ts:138-146}) lists destroyer, cruiser, carrier,
     * dreadnought, fighter, infantry and PDS and nothing else, so a fixture declaring either is a
     * fixture this translator cannot honour.
     */
    private static final Map<String, String> UPGRADE_MODEL_IDS = Map.of(
            "dreadnought", "dreadnought2",
            "carrier", "carrier2",
            "cruiser", "cruiser2",
            "destroyer", "destroyer2",
            "fighter", "fighter2",
            "infantry", "infantry2",
            "pds", "pds2");

    // ---------------------------------------------------------------------------------------
    // Table C — faction flagships
    // ---------------------------------------------------------------------------------------

    /**
     * ti4calc {@code Faction} name ({@code core/factions/faction.ts:4-36}, exact union members —
     * case, spacing and apostrophe all significant) to the bot {@code UnitModel} id of that
     * faction's flagship. Every id was read out of {@code src/main/resources/data/units/} rather
     * than derived from the faction name, because the bot's faction keys are not the ti4calc
     * names: Vuil'Raith is {@code cabal}, Last Bastion is {@code bastion}, Clan of Saar is
     * {@code saar}, Crimson Rebellion is {@code crimson} and Ral Nel Consortium is
     * {@code ralnel}.
     *
     * <p>A faction absent from this table cannot appear in a fixture that declares a flagship;
     * {@link #modelIdFor} throws rather than guessing an id. That is the whole safety property —
     * an id that resolves to the wrong model would produce a battle both engines agree about and
     * neither fixture describes.
     */
    private static final Map<String, String> FACTION_FLAGSHIP_MODEL_IDS = Map.of(
            "Clan of Saar", "saar_flagship",
            "Crimson Rebellion", "crimson_flagship",
            "Deepwrought", "deepwrought_flagship",
            "Firmament", "firmament_flagship",
            "Last Bastion", "bastion_flagship",
            "Muaat", "muaat_flagship",
            "Obsidian", "obsidian_flagship",
            "Ral Nel Consortium", "ralnel_flagship",
            "Vuil'Raith", "cabal_flagship",
            "Yssaril", "yssaril_flagship");

    // ---------------------------------------------------------------------------------------
    // Table B — effect names
    // ---------------------------------------------------------------------------------------

    private static final String MORALE_BOOST = "Morale Boost";
    private static final String FIGHTER_PROTOTYPE = "Fighter Prototype";
    private static final String DIRECT_HIT = "Direct Hit";
    private static final String SHIELDS_HOLDING = "Shields Holding";
    private static final String DURANIUM_ARMOR = "Duranium Armor";
    private static final String EMERGENCY_REPAIRS = "Emergency Repairs";
    private static final String ASSAULT_CANNON = "Assault Cannon";
    private static final String ANTIMASS_DEFLECTORS = "Antimass Deflectors";
    private static final String PLASMA_SCORING = "Plasma Scoring";
    private static final String GRAVITON_LASER_SYSTEM = "Graviton Laser System";
    private static final String COURAGEOUS_TO_THE_END = "Courageous to the End";
    private static final String REFLECTIVE_SHIELDING = "Reflective Shielding";

    private static final String X89_BACTERIAL_WEAPON = "X-89 Bacterial Weapon";
    private static final String BUNKER = "Bunker";
    private static final String DISABLE = "Disable";
    private static final String MAGEN_DEFENSE_GRID = "Magen Defense Grid";
    private static final String FIRE_TEAM = "Fire Team";

    private static final Set<String> KNOWN_SPACE_EFFECTS = Set.of(
            MORALE_BOOST,
            FIGHTER_PROTOTYPE,
            DIRECT_HIT,
            SHIELDS_HOLDING,
            DURANIUM_ARMOR,
            EMERGENCY_REPAIRS,
            ASSAULT_CANNON,
            ANTIMASS_DEFLECTORS,
            PLASMA_SCORING,
            GRAVITON_LASER_SYSTEM,
            COURAGEOUS_TO_THE_END,
            REFLECTIVE_SHIELDING);

    private static final Set<String> KNOWN_GROUND_EFFECTS =
            Set.of(X89_BACTERIAL_WEAPON, BUNKER, DISABLE, MAGEN_DEFENSE_GRID, FIRE_TEAM);

    /** Bunker's penalty to every bombardment roll aimed at the planet it defends. */
    private static final int BUNKER_BOMBARDMENT_PENALTY = 4;

    /**
     * Effects whose outcome depends on <i>which</i> unit is damaged, and which therefore expose
     * the sustain-order divergence catalogued at {@code DIVERGENCES.md#sustain-order} the moment a
     * side holds more than one kind of sustainer.
     */
    private static final Set<String> SUSTAIN_ORDER_SENSITIVE = Set.of(DIRECT_HIT, DURANIUM_ARMOR, EMERGENCY_REPAIRS);

    /** ti4calc's Assault Cannon gate: three or more non-fighter ships on the <b>owning</b> side. */
    private static final int ASSAULT_CANNON_NON_FIGHTER_SHIPS = 3;

    // ---------------------------------------------------------------------------------------
    // Output
    // ---------------------------------------------------------------------------------------

    /**
     * A fixture rendered as a {@link CombatSimulator#simulate} call's arguments.
     *
     * @param kind the arena — {@link SimCombatKind#SPACE} or {@link SimCombatKind#GROUND}, which
     *     is what switches the engine to the ground kill tiers and the ground-scoped hit
     *     multiplier
     * @param attackerUnits the attacker's combat participants, in engine order
     * @param defenderUnits the defender's combat participants, in engine order
     * @param openerVolleys the fixture's opener volleys; the engine resolves them in
     *     {@link SimPhase} declaration order regardless of list order
     * @param attackerEffects the attacker's sim effects and sustain policy
     * @param defenderEffects the defender's sim effects and sustain policy
     */
    public record TranslatedBattle(
            SimCombatKind kind,
            List<SimUnit> attackerUnits,
            List<SimUnit> defenderUnits,
            List<SimVolley> openerVolleys,
            SimSideEffects attackerEffects,
            SimSideEffects defenderEffects) {

        public TranslatedBattle {
            attackerUnits = List.copyOf(attackerUnits);
            defenderUnits = List.copyOf(defenderUnits);
            openerVolleys = List.copyOf(openerVolleys);
        }

        /** Runs the battle on the engine. */
        public CombatSimResult simulate(int iterations, java.util.random.RandomGenerator rng) {
            return CombatSimulator.simulate(
                    kind,
                    attackerUnits,
                    defenderUnits,
                    openerVolleys,
                    attackerEffects,
                    defenderEffects,
                    iterations,
                    rng);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Translation
    // ---------------------------------------------------------------------------------------

    /** Translates a fixture; throws on anything unmapped or on a comparability-guard breach. */
    public static TranslatedBattle translate(Ti4calcFixture fixture) {
        SimCombatKind kind;
        if (fixture.isSpace()) {
            kind = SimCombatKind.SPACE;
            guardSpaceComparability(fixture);
        } else if (fixture.isGround()) {
            kind = SimCombatKind.GROUND;
            guardGroundComparability(fixture);
        } else {
            throw new IllegalArgumentException(fail(
                    fixture,
                    "place is '" + fixture.place() + "'; ti4calc has exactly two (" + Ti4calcFixture.PLACE_SPACE + ", "
                            + Ti4calcFixture.PLACE_GROUND + ")"));
        }
        guardSharedComparability(fixture);

        SideLayout attacker = buildUnits(fixture, true);
        SideLayout defender = buildUnits(fixture, false);
        List<SimVolley> volleys = buildVolleys(fixture, attacker, defender);
        return new TranslatedBattle(
                kind,
                attacker.units(),
                defender.units(),
                volleys,
                buildEffects(fixture, true),
                buildEffects(fixture, false));
    }

    // ---------------------------------------------------------------------------------------
    // Guards
    // ---------------------------------------------------------------------------------------

    /** Guards that hold in both places. */
    private static void guardSharedComparability(Ti4calcFixture fixture) {
        for (boolean attacking : new boolean[] {true, false}) {
            Ti4calcFixture.Side side = fixture.side(attacking);
            String sideName = attacking ? "attacker" : "defender";

            if (!side.riskDirectHit()) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        sideName + " sets riskDirectHit=false. ti4calc's"
                                + " false branch is unconditional — a non-immune unit declines to sustain whether or not the"
                                + " opponent holds any Direct Hit at all — while the bot's SustainPolicy.AVOID_DIRECT_HIT is"
                                + " charge-conditional, so the two are not the same setting (DIVERGENCES.md"
                                + "#risk-direct-hit-semantics). The corpus fixes riskDirectHit=true for exactly that reason."
                                + " Note ti4calc ignores the flag altogether on the ground (core/battle.ts:541), so a ground"
                                + " fixture setting it false would be doubly misleading"));
            }
            for (Map.Entry<String, Boolean> entry : side.unitUpgrades().entrySet()) {
                if (Boolean.TRUE.equals(entry.getValue()) && !UPGRADE_MODEL_IDS.containsKey(entry.getKey())) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " declares an upgrade for '"
                                    + entry.getKey() + "', which has no mapped upgraded model. Upgradeable types are "
                                    + new java.util.TreeSet<>(UPGRADE_MODEL_IDS.keySet())));
                }
            }
        }
    }

    private static void guardSpaceComparability(Ti4calcFixture fixture) {
        boolean sustainOrderSensitive = false;
        for (boolean attacking : new boolean[] {true, false}) {
            Ti4calcFixture.Side side = fixture.side(attacking);
            String sideName = attacking ? "attacker" : "defender";

            if (side.unitCount("mech") > 0) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        sideName + " puts a mech in a space battle. The two"
                                + " engines invert the mech/carrier kill order there (DIVERGENCES.md#kill-order-mech-vs-carrier),"
                                + " so the shape is deliberately unfixtured"));
            }
            for (String unitType : side.units().keySet()) {
                if (!"pds".equals(unitType) && !SPACE_UNIT_ORDER.contains(unitType)) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " declares unit type '" + unitType
                                    + "', which this translator does not map. Mapped space types are "
                                    + SPACE_UNIT_ORDER + " plus pds (volley shooter only)"));
                }
            }
            for (Map.Entry<String, Integer> entry : side.battleEffects().entrySet()) {
                String effect = entry.getKey();
                if (!KNOWN_SPACE_EFFECTS.contains(effect)) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " declares battle effect '" + effect
                                    + "', which this translator does not map. Mapped effects are "
                                    + new java.util.TreeSet<>(KNOWN_SPACE_EFFECTS)));
                }
                if (entry.getValue() > 1 && (MORALE_BOOST.equals(effect) || SHIELDS_HOLDING.equals(effect))) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " holds " + entry.getValue()
                                    + " copies of '" + effect
                                    + "'. The engines diverge at count >= 2, in opposite directions"
                                    + " (DIVERGENCES.md#morale-boost-and-shields-holding-stacking), so the corpus caps both"
                                    + " at 1"));
                }
                if (SUSTAIN_ORDER_SENSITIVE.contains(effect)) {
                    sustainOrderSensitive = true;
                }
            }
        }
        guardCourageousComparability(fixture);
        guardReflectiveComparability(fixture);
        if (!sustainOrderSensitive) {
            return;
        }
        for (boolean attacking : new boolean[] {true, false}) {
            Ti4calcFixture.Side side = fixture.side(attacking);
            Set<String> sustainerTypes = new LinkedHashSet<>();
            for (Map.Entry<String, Integer> entry : side.units().entrySet()) {
                if (entry.getValue() > 0 && sustains(modelFor(fixture, side, entry.getKey()))) {
                    sustainerTypes.add(entry.getKey());
                }
            }
            if (sustainerTypes.size() > 1) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        (attacking ? "attacker" : "defender")
                                + " holds more than one sustainer type " + sustainerTypes
                                + " while Direct Hit, Duranium Armor"
                                + " or Emergency Repairs is in play. The engines pick different sustainers"
                                + " (DIVERGENCES.md#sustain-order) and those three effects care which unit is damaged, so the"
                                + " combination is deliberately unfixtured"));
            }
        }
    }

    /**
     * Courageous to the End's two comparability conditions. The card itself translates exactly —
     * both engines roll 2 dice at the dead ship's own combat threshold and force-destroy the
     * opponent's cheapest ship per hit, ignoring Sustain Damage — but the two engines pick
     * <i>which</i> dead ship and <i>which</i> victim by different rules, and each rule is
     * invisible only under one composition:
     *
     * <ul>
     *   <li><b>One unit type on the holder.</b> ti4calc reduces the whole death batch to the unit
     *       with the worst combat value ({@code core/battleeffect/actioncard.ts:77-79}); the bot
     *       records the first own ship the round's assignment killed
     *       ({@code CombatSimulator.java:2373-2376}). Identical when every candidate has the same
     *       threshold.
     *   <li><b>No sustainer facing it.</b> ti4calc's {@code getLowestWorthUnit} breaks a
     *       same-type tie by damage state ({@code core/unitGet.ts:132-134}), the bot's force-kill
     *       walks a positional cost order ({@code CombatSimulator.java:2222-2231}). Identical
     *       when no unit on that side can be damaged in the first place.
     * </ul>
     */
    private static void guardCourageousComparability(Ti4calcFixture fixture) {
        for (boolean attacking : new boolean[] {true, false}) {
            Ti4calcFixture.Side holder = fixture.side(attacking);
            if (holder.effectCount(COURAGEOUS_TO_THE_END) == 0) {
                continue;
            }
            String sideName = attacking ? "attacker" : "defender";
            if (nonEmptyUnitTypes(holder) > 1) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        sideName + " holds Courageous to the End with more than one unit type."
                                + " ti4calc rolls at the WORST-combat unit of the death batch and the bot at the first"
                                + " ship the assignment killed; the two agree only when every candidate shares a"
                                + " threshold"));
            }
            Ti4calcFixture.Side target = fixture.side(!attacking);
            for (String unitType : target.units().keySet()) {
                if (target.unitCount(unitType) > 0 && sustains(modelFor(fixture, target, unitType))) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            "the side facing Courageous to the End holds a sustainer ('" + unitType
                                    + "'). Both engines' force-kills bypass Sustain Damage, but ti4calc picks the"
                                    + " victim with a damage-state tiebreak the bot's positional order does not have,"
                                    + " so the two diverge as soon as a damaged unit exists to prefer"));
                }
            }
        }
    }

    /**
     * Reflective Shielding's one comparability condition: the side that eats the two hits must
     * hold no sustainer. ti4calc injects them into the opponent's {@code hitsToAssign} mid-cascade
     * ({@code core/battleeffect/actioncard.ts:341-360}), so they are assigned inside the same
     * timing window as the round's combat hits and a unit that already spent its sustain there is
     * barred from sustaining again by {@code usedSustainThisTimingWindow}
     * ({@code core/unitGet.ts:229-231}); the bot drains them as a separate post-assignment pass
     * with no such flag. With nothing on that side able to sustain at all, the two are the same
     * kills in the same order.
     */
    private static void guardReflectiveComparability(Ti4calcFixture fixture) {
        for (boolean attacking : new boolean[] {true, false}) {
            if (fixture.side(attacking).effectCount(REFLECTIVE_SHIELDING) == 0) {
                continue;
            }
            Ti4calcFixture.Side target = fixture.side(!attacking);
            for (String unitType : target.units().keySet()) {
                if (target.unitCount(unitType) > 0 && sustains(modelFor(fixture, target, unitType))) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            "the side facing Reflective Shielding holds a sustainer ('" + unitType
                                    + "'). ti4calc resolves the retaliation hits inside the triggering timing window,"
                                    + " where a unit that has already sustained cannot sustain again, and the bot"
                                    + " resolves them in a fresh assignment pass — the two coincide only when that"
                                    + " side has no sustainer"));
                }
            }
        }
    }

    /** How many unit types a side actually fields; the Courageous guard's composition test. */
    private static int nonEmptyUnitTypes(Ti4calcFixture.Side side) {
        int types = 0;
        for (Map.Entry<String, Integer> entry : side.units().entrySet()) {
            if (entry.getValue() > 0) {
                types++;
            }
        }
        return types;
    }

    private static void guardGroundComparability(Ti4calcFixture fixture) {
        for (boolean attacking : new boolean[] {true, false}) {
            Ti4calcFixture.Side side = fixture.side(attacking);
            String sideName = attacking ? "attacker" : "defender";
            List<String> allowed = attacking ? GROUND_ATTACKER_TYPES : GROUND_DEFENDER_TYPES;

            if (side.unitCount("flagship") > 0) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        sideName + " puts a flagship in a ground battle. ti4calc's flagship is"
                                + " isGroundForce: false (core/unit.ts:192-204), so it is dropped from the rolls, the"
                                + " kill order AND the liveness check there — the same shape as a committed fighter."
                                + " Vuil'Raith's flagship carries a Bombardment value, but a flagship still cannot"
                                + " bombard here: GROUND_BOMBARDMENT_ORDER is ships that fight in space and survive to"
                                + " the ground step, and ti4calc would have filtered the flagship out before any of"
                                + " it. Faction flagships are a space-tier shape only"));
            }
            if (side.unitCount("fighter") > 0) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        sideName + " puts a fighter in a ground battle. ti4calc cannot represent"
                                + " one at all — ground membership requires isGroundForce, which a fighter does not have, so it is"
                                + " dropped from the rolls, the kill order AND the liveness check while the bot fights committed"
                                + " fighters as real units (DIVERGENCES.md#kill-order-ground). Naalu ground shapes are"
                                + " unfixturable against this oracle"));
            }
            for (String unitType : side.units().keySet()) {
                if (!allowed.contains(unitType)) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " declares unit type '" + unitType
                                    + "', which this translator does not map on the ground. Mapped " + sideName
                                    + " types are " + allowed + " — of which only " + GROUND_UNIT_ORDER
                                    + " become units; the rest are volley shooters"));
                }
            }
            for (Map.Entry<String, Integer> entry : side.battleEffects().entrySet()) {
                String effect = entry.getKey();
                if (!KNOWN_GROUND_EFFECTS.contains(effect)) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            sideName + " declares battle effect '" + effect
                                    + "', which this translator does not map on the ground. Mapped effects are "
                                    + new java.util.TreeSet<>(KNOWN_GROUND_EFFECTS)));
                }
                if (entry.getValue() > 1) {
                    throw new IllegalArgumentException(
                            fail(
                                    fixture,
                                    sideName + " holds " + entry.getValue() + " copies of '" + effect
                                            + "'. ti4calc registers each named effect exactly once no matter how many copies a"
                                            + " participant declares (core/battleSetup.ts:89-102 pushes one handler per name), so a"
                                            + " count above 1 changes nothing on the oracle side while it would compose on ours"));
                }
            }
        }
        // Magen Defense Grid: ti4calc routes its free hit through hitsAssignedByEnemy, which
        // destroys the target's most valuable NON-sustainer and only falls back to sustaining
        // when every unit sustains (core/battle.ts:447-468). The bot's StartOfCombatHits sustains
        // first, like any other hit. The two rules coincide exactly when the target side holds no
        // sustainer at all, which is the only shape this tier fixtures.
        for (boolean attacking : new boolean[] {true, false}) {
            if (fixture.side(attacking).effectCount(MAGEN_DEFENSE_GRID) == 0) {
                continue;
            }
            Ti4calcFixture.Side target = fixture.side(!attacking);
            for (String unitType : GROUND_UNIT_ORDER) {
                if (target.unitCount(unitType) > 0 && sustains(modelFor(fixture, target, unitType))) {
                    throw new IllegalArgumentException(fail(
                            fixture,
                            "the side facing Magen Defense Grid holds a sustainer ('" + unitType
                                    + "'). ti4calc's enemy-assigned hit destroys the most valuable non-sustainer and sustains"
                                    + " only when it has no other option, while the bot's injected hit sustains first — the two"
                                    + " agree only when the target side has no sustainer"));
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Units
    // ---------------------------------------------------------------------------------------

    /**
     * One side's combat participants plus the per-slot bookkeeping the volley builder needs.
     *
     * @param units the engine units, in {@link #SPACE_UNIT_ORDER} or {@link #GROUND_UNIT_ORDER}
     * @param typeBySlot the ti4calc unit type occupying each index of {@code units}
     * @param galvanizedBySlot whether the unit at each index of {@code units} is galvanized
     */
    private record SideLayout(List<SimUnit> units, List<String> typeBySlot, List<Boolean> galvanizedBySlot) {}

    /**
     * The per-place composition rule. The unit table is the only thing that differs: a space side
     * is its ships, a ground side its ground forces, and everything else on either side — PDS in
     * space, PDS and bombarding ships on the ground — is a volley shooter handled by
     * {@link #buildVolleys}. The damaged-entry prefix, the galvanize marking and the Direct-Hit
     * immunity derivation are shared.
     */
    private static SideLayout buildUnits(Ti4calcFixture fixture, boolean attacking) {
        Ti4calcFixture.Side side = fixture.side(attacking);
        boolean space = fixture.isSpace();
        // Both first-round bonuses are space-tier cards; the ground effect table holds no
        // hit-threshold change at all, so a ground unit's first round is its every round.
        int firstRoundBonus = space ? side.effectCount(MORALE_BOOST) : 0;
        int fighterFirstRoundBonus = firstRoundBonus + 2 * side.effectCount(FIGHTER_PROTOTYPE);

        List<SimUnit> units = new ArrayList<>();
        List<String> typeBySlot = new ArrayList<>();
        List<Boolean> galvanizedBySlot = new ArrayList<>();
        for (String unitType : space ? SPACE_UNIT_ORDER : GROUND_UNIT_ORDER) {
            int quantity = side.unitCount(unitType);
            if (quantity == 0) {
                continue;
            }
            UnitModel model = modelFor(fixture, side, unitType);
            boolean sustains = sustains(model);
            int damaged = side.damagedCount(unitType);
            if (damaged > quantity) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        (attacking ? "attacker" : "defender") + " declares " + damaged + " damaged " + unitType
                                + " but only " + quantity + " of them"));
            }
            if (damaged > 0 && !sustains) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        (attacking ? "attacker" : "defender") + " declares a" + " damaged " + unitType
                                + ", which has no Sustain Damage to have spent"));
            }
            int galvanized = Math.min(side.galvanizedCount(unitType), quantity);
            if (galvanized > 0 && sustains) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        (attacking ? "attacker" : "defender") + " galvanizes a sustainer ('" + unitType
                                + "'). The two engines protect a galvanized unit in opposite ways and the translator"
                                + " cannot honour both at once: ti4calc's kill order sacrifices the NON-galvanized unit"
                                + " first (core/unitGet.ts:136-138) while its sustain order spends the GALVANIZED"
                                + " unit's charge first (:76-78), and the bot has no galvanize concept at all — its"
                                + " kill and sustain orders both break cost ties by input position, which is one knob"
                                + " for two opposite requirements. This layout satisfies the kill order (see below);"
                                + " a galvanized sustainer would need it to satisfy the sustain order too"));
            }
            boolean fighter = "fighter".equals(unitType);
            int hitsOn = model.getCombatHitsOn();
            int bonus = fighter ? fighterFirstRoundBonus : firstRoundBonus;
            int firstRoundHitsOn = Math.clamp(hitsOn - (long) bonus, 1, 11);
            // DIRECT_HIT_IMMUNE mirrors CombatSimStateMapper.unitTags, inverted default and all
            // (DIVERGENCES.md, §B "Direct-hit-immunity defaults are inverted"): the factionless
            // mech omits canBeDirectHit and is therefore immune here and vulnerable in ti4calc.
            // Inert in this corpus — the tag is only read by SimEffect.DirectHit and by
            // SustainPolicy.AVOID_DIRECT_HIT, and no ground fixture has either — but mirroring
            // the mapper is the honest translation, and it is the space arm's rule unchanged.
            // MECH is what puts a mech in the engine's fourth ground kill tier; the space guard
            // rejects mechs outright, so the bit is only ever set on the ground.
            int tags = (sustains && !model.getCanBeDirectHit() ? SimUnitTags.DIRECT_HIT_IMMUNE : 0)
                    | ("mech".equals(unitType) ? SimUnitTags.MECH : 0);
            // ti4calc marks the first N units of a type damaged (damageUnits,
            // core/battleSetup.ts:59) and the first M galvanized (galvanizeUnits, :62-63) — both
            // walk the same array from the front, so the two prefixes overlap. The MARKING is
            // mirrored exactly; the EMISSION ORDER is not, and deliberately so.
            //
            // ti4calc's array order carries no meaning: getLowestWorthUnit picks by diePriority
            // and then by explicit tiebreaks, one of which is `a.galvanized ? b : a`
            // (core/unitGet.ts:136-138) — the NON-galvanized unit of a type dies first, so the
            // extra die stays on the board as long as possible. The bot has no galvanize concept;
            // its kill order is a stable cost-ascending sort, so a cost tie breaks by input
            // position. Emitting the galvanized units LAST within their type run is therefore
            // what makes the two engines destroy the same unit, exactly as SPACE_UNIT_ORDER does
            // between types. Emitting them first (the obvious mirror of ti4calc's marking) makes
            // the bot throw away its own bonus dice first: measured on galv-03-ground at 100k,
            // that was a 10.4-point win-rate gap against the oracle.
            //
            // The permutation preserves every unit's (damaged, galvanized) pair, so the marking
            // rule above still holds unit for unit.
            int[] emissionOrder = new int[quantity];
            int next = 0;
            for (int i = galvanized; i < quantity; i++) {
                emissionOrder[next++] = i;
            }
            for (int i = 0; i < galvanized; i++) {
                emissionOrder[next++] = i;
            }
            for (int i : emissionOrder) {
                boolean isDamaged = i < damaged;
                boolean isGalvanized = i < galvanized;
                units.add(new SimUnit(
                        model.getCombatDieCount() + (isGalvanized ? 1 : 0),
                        hitsOn,
                        firstRoundHitsOn,
                        sustains,
                        isDamaged,
                        fighter,
                        model.getIsShip(),
                        model.getCost(),
                        tags));
                typeBySlot.add(unitType);
                galvanizedBySlot.add(isGalvanized);
            }
        }
        return new SideLayout(units, typeBySlot, galvanizedBySlot);
    }

    // ---------------------------------------------------------------------------------------
    // Openers
    // ---------------------------------------------------------------------------------------

    /**
     * Space Cannon Offense volleys first, then Anti-Fighter Barrage — the engine resolves phases
     * in {@link SimPhase} declaration order regardless of input order, and ti4calc resolves the
     * same two in the same order ({@code doSpaceCannon} then {@code doAfb},
     * {@code core/battle.ts:28-62}), so the shared ordering is structural, not incidental.
     */
    private static List<SimVolley> buildVolleys(Ti4calcFixture fixture, SideLayout attacker, SideLayout defender) {
        List<SimVolley> volleys = new ArrayList<>();
        if (!fixture.isSpace()) {
            addBombardmentVolley(volleys, fixture);
            addSpaceCannonDefenseVolley(volleys, fixture);
            return volleys;
        }
        addSpaceCannonVolley(volleys, fixture, true);
        addSpaceCannonVolley(volleys, fixture, false);
        addBarrageVolley(volleys, fixture, attacker, true);
        addBarrageVolley(volleys, fixture, defender, false);
        return volleys;
    }

    /**
     * The attacker's Bombardment volley. Shooters are the attacker's bombarding ships, unbound:
     * ti4calc resolves bombardment before anything can kill them ({@code core/battle.ts:44}) and
     * they cannot be targeted on the ground at all, so there is no combat unit to bind to.
     *
     * <p>Emitted only when Planetary Shield does not suppress the step — ti4calc skips
     * bombardment <i>entirely</i> if any defending unit still has {@code planetaryShield}
     * ({@code core/battle.ts:169-171}), an all-or-nothing check rather than a per-shooter one, so
     * suppression is the absence of the volley rather than a modifier on it.
     */
    private static void addBombardmentVolley(List<SimVolley> volleys, Ti4calcFixture fixture) {
        Ti4calcFixture.Side attacker = fixture.attacker();
        Ti4calcFixture.Side defender = fixture.defender();
        if (bombardmentSuppressed(fixture)) {
            return;
        }
        // Bunker worsens every bombardment roll by 4. ti4calc models it as a permanent hitBonus
        // of -4 on each enemy bombarding unit (core/battleeffect/actioncard.ts:45-58) and reads
        // the threshold as hit - hitBonus (core/roll.ts:17), so the penalty raises the number the
        // die must beat. 11 is the engine's "cannot hit" threshold on a d10.
        int hitPenalty = BUNKER_BOMBARDMENT_PENALTY * defender.effectCount(BUNKER);
        List<SimVolleyUnit> shooters = new ArrayList<>();
        for (String unitType : GROUND_BOMBARDMENT_ORDER) {
            int quantity = attacker.unitCount(unitType);
            if (quantity == 0) {
                continue;
            }
            UnitModel model = modelFor(fixture, attacker, unitType);
            int dice = model.getBombardDieCount();
            if (dice == 0) {
                continue;
            }
            int hitsOn = Math.clamp(model.getBombardHitsOn() + (long) hitPenalty, 1, 11);
            int galvanized = Math.min(attacker.galvanizedCount(unitType), quantity);
            for (int i = 0; i < quantity; i++) {
                shooters.add(new SimVolleyUnit(dice + (i < galvanized ? 1 : 0), hitsOn, -1));
            }
        }
        if (shooters.isEmpty()) {
            return;
        }
        volleys.add(new SimVolley(SimPhase.BOMBARDMENT, false, SimAssignmentPolicy.GROUND_ALL, shooters));
    }

    /**
     * Whether Planetary Shield suppresses the whole bombardment step. Two things strip the shield
     * before ti4calc's check runs, both at setup rather than at bombardment time:
     *
     * <ul>
     *   <li>a war sun, whose own unit-level battle effect rewrites <i>every</i> enemy unit's
     *       {@code planetaryShield} to false ({@code core/unit.ts:280-292}, applied through
     *       {@code fixUnitBattleEffects} at {@code core/battleSetup.ts:56, 194});
     *   <li>Disable, which rewrites the enemy's <b>PDS</b> only
     *       ({@code core/battleeffect/actioncard.ts:135-153}).
     * </ul>
     *
     * Disable's narrower reach is not modelled separately here because the PDS is the only unit
     * in {@link #GROUND_DEFENDER_TYPES} that carries a shield at all — the guard makes any other
     * shielded defender unmappable before this runs.
     */
    private static boolean bombardmentSuppressed(Ti4calcFixture fixture) {
        Ti4calcFixture.Side attacker = fixture.attacker();
        Ti4calcFixture.Side defender = fixture.defender();
        boolean shielded = false;
        for (String unitType : GROUND_DEFENDER_TYPES) {
            if (defender.unitCount(unitType) > 0
                    && modelFor(fixture, defender, unitType).getPlanetaryShield()) {
                shielded = true;
            }
        }
        if (!shielded) {
            return false;
        }
        if (attacker.effectCount(DISABLE) > 0) {
            return false;
        }
        for (String unitType : GROUND_ATTACKER_TYPES) {
            if (attacker.unitCount(unitType) > 0
                    && modelFor(fixture, attacker, unitType).getDisablesPlanetaryShield()) {
                return false;
            }
        }
        return true;
    }

    /**
     * The defender's Space Cannon Defense volley. In a ground battle ti4calc fires <b>only</b> the
     * defender's space cannon — the attacker's is gated behind {@code battle.place === 'space'}
     * ({@code core/battle.ts:196}) while the defender's runs unconditionally ({@code :203-207}).
     * Shooters are unbound for the same reason as in space: a PDS is not a combat participant in
     * either engine, so nothing can kill one first.
     */
    private static void addSpaceCannonDefenseVolley(List<SimVolley> volleys, Ti4calcFixture fixture) {
        Ti4calcFixture.Side defender = fixture.defender();
        int quantity = defender.unitCount("pds");
        if (quantity == 0) {
            return;
        }
        // Disable takes the PDS's Space Cannon as well as its Planetary Shield, so the whole
        // defensive opener disappears rather than being weakened.
        if (fixture.attacker().effectCount(DISABLE) > 0) {
            return;
        }
        UnitModel model = modelFor(fixture, defender, "pds");
        int hitsOn = model.getSpaceCannonHitsOn();
        int galvanized = Math.min(defender.galvanizedCount("pds"), quantity);
        List<SimVolleyUnit> shooters = new ArrayList<>(quantity);
        for (int i = 0; i < quantity; i++) {
            shooters.add(new SimVolleyUnit(model.getSpaceCannonDieCount() + (i < galvanized ? 1 : 0), hitsOn, -1));
        }
        volleys.add(new SimVolley(SimPhase.SPACE_CANNON_DEFENSE, true, SimAssignmentPolicy.GROUND_ALL, shooters));
    }

    /**
     * The Space Cannon Offense volley shot by {@code shooterIsAttacker}'s side. PDS are shooters
     * and never {@link SimUnit}s: ti4calc excludes them from space combat via {@code isShip}
     * ({@code core/unitGet.ts:301-309}) and the bot never puts them in a space unit list at all,
     * so neither engine can kill one — the shooters are unbound.
     */
    private static void addSpaceCannonVolley(
            List<SimVolley> volleys, Ti4calcFixture fixture, boolean shooterIsAttacker) {
        Ti4calcFixture.Side shooter = fixture.side(shooterIsAttacker);
        Ti4calcFixture.Side target = fixture.side(!shooterIsAttacker);
        int quantity = shooter.unitCount("pds");
        if (quantity == 0) {
            return;
        }
        UnitModel model = modelFor(fixture, shooter, "pds");
        // Antimass Deflectors is held by the TARGET and worsens the shooter's dice by one
        // (transformEnemyUnit, core/battleeffect/tech.ts:136-149: spaceCannon hitBonus -= 1, and
        // the threshold is hit - hitBonus).
        int hitsOn = Math.clamp(model.getSpaceCannonHitsOn() + (long) target.effectCount(ANTIMASS_DEFLECTORS), 1, 11);
        int galvanized = Math.min(shooter.galvanizedCount("pds"), quantity);
        // Plasma Scoring gives one bonus die to the shooter with the best hit value
        // (getHighestHitUnit, core/battleeffect/tech.ts:21-39). Every PDS on a side is identical
        // here, so "the best" is the first, and since every shooter is unbound and shares a
        // threshold the placement cannot affect the outcome.
        int plasmaScoringDice = shooter.effectCount(PLASMA_SCORING) > 0 ? 1 : 0;
        List<SimVolleyUnit> shooters = new ArrayList<>(quantity);
        for (int i = 0; i < quantity; i++) {
            int dice = model.getSpaceCannonDieCount() + (i < galvanized ? 1 : 0) + (i == 0 ? plasmaScoringDice : 0);
            shooters.add(new SimVolleyUnit(dice, hitsOn, -1));
        }
        // Graviton Laser System is held by the SHOOTER and forces its space-cannon hits onto
        // non-fighter ships (core/battleeffect/tech.ts:152-167).
        SimAssignmentPolicy policy = shooter.effectCount(GRAVITON_LASER_SYSTEM) > 0
                ? SimAssignmentPolicy.SPACE_CANNON_SHIPS_FIGHTERS_LAST
                : SimAssignmentPolicy.SPACE_CANNON_SHIPS;
        volleys.add(new SimVolley(SimPhase.SPACE_CANNON_OFFENSE, !shooterIsAttacker, policy, shooters));
    }

    /**
     * The Anti-Fighter Barrage volley shot by {@code shooterIsAttacker}'s side. Every shooter is
     * <b>bound to its own combat unit</b>: ti4calc removes space-cannon casualties before
     * {@code doAfb} runs ({@code core/battle.ts:420-421, 488-490}), so a destroyer killed in the
     * Space Cannon step rolls no barrage dice, which is exactly what
     * {@link SimVolleyUnit#boundUnitIndex()} models.
     */
    private static void addBarrageVolley(
            List<SimVolley> volleys, Ti4calcFixture fixture, SideLayout shooterLayout, boolean shooterIsAttacker) {
        Ti4calcFixture.Side shooter = fixture.side(shooterIsAttacker);
        List<SimVolleyUnit> shooters = new ArrayList<>();
        for (int slot = 0; slot < shooterLayout.typeBySlot().size(); slot++) {
            String unitType = shooterLayout.typeBySlot().get(slot);
            UnitModel model = modelFor(fixture, shooter, unitType);
            int dice = model.getAfbDieCount();
            if (dice == 0) {
                continue;
            }
            int galvanizeBonus = shooterLayout.galvanizedBySlot().get(slot) ? 1 : 0;
            shooters.add(new SimVolleyUnit(dice + galvanizeBonus, model.getAfbHitsOn(), slot));
        }
        if (shooters.isEmpty()) {
            return;
        }
        volleys.add(new SimVolley(
                SimPhase.ANTI_FIGHTER_BARRAGE, !shooterIsAttacker, SimAssignmentPolicy.AFB_FIGHTERS_ONLY, shooters));
    }

    // ---------------------------------------------------------------------------------------
    // Effects
    // ---------------------------------------------------------------------------------------

    private static SimSideEffects buildEffects(Ti4calcFixture fixture, boolean attacking) {
        return fixture.isSpace() ? buildSpaceEffects(fixture, attacking) : buildGroundEffects(fixture, attacking);
    }

    /**
     * Table B's ground arm. Two of the four ground cards are not engine effect vocabulary at all —
     * Bunker is a bombardment threshold and Disable is the deletion of a volley, both folded in by
     * {@link #buildVolleys} — and the guard has already rejected any count above 1, so each
     * surviving case emits exactly one effect.
     */
    private static SimSideEffects buildGroundEffects(Ti4calcFixture fixture, boolean attacking) {
        Ti4calcFixture.Side side = fixture.side(attacking);
        List<SimEffect> effects = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : sortedEffects(side).entrySet()) {
            String name = entry.getKey();
            if (entry.getValue() <= 0) {
                continue;
            }
            switch (name) {
                // Bunker changes the bombardment volley's hit threshold and Disable removes the
                // Space Cannon Defense volley outright; both are handled in buildVolleys.
                case BUNKER, DISABLE -> {}
                case FIRE_TEAM -> {
                    // ti4calc adds +1 to rerollBonusTmp on every infantry's and mech's COMBAT roll
                    // at setup (core/battleeffect/actioncard.ts:228-241 via getUnitWithImproved,
                    // core/unit.ts:330-356). getHits spends it inline — each missed die is rerolled
                    // once, `while (!result && reroll >= 0)` — and then zeroes rerollBonusTmp
                    // (core/roll.ts:22-37), so the card is round-1-only and per-die-once. That is
                    // SelfReroll(1): the bot rerolls one die per miss of its round-1 pool at the
                    // round's active thresholds. Infantry and mech are the only ground units in
                    // either engine, so ti4calc's unit-type gate selects the whole side, and the
                    // 'combat' gate keeps it off bombardment and space cannon — as does the bot,
                    // whose volley rerolls are a separate per-volley flag this translator never
                    // sets.
                    effects.add(new SimEffect.SelfReroll(1));
                }
                case X89_BACTERIAL_WEAPON -> {
                    // ti4calc doubles each ROLL's hits, separately for bombardment
                    // (onBombardmentHit) and ground combat (onHit) — core/battleeffect/tech.ts:106-134.
                    // The bot post-multiplies the realized TOTAL of each scope. Doubling every
                    // summand and doubling the sum are the same number, so the two are equivalent
                    // rather than merely close; the corpus shows it directly, since ti4calc's
                    // defender survivor bins under this card are all even. Note ti4calc's card is
                    // named for the base tech but implements the ΩΩ text (both scopes doubled),
                    // which is precisely the bot's documented (2, GROUND|BOMBARDMENT) shape.
                    effects.add(new SimEffect.HitMultiplier(
                            2, SimEffect.HitMultiplier.GROUND_COMBAT_ROUNDS | SimEffect.HitMultiplier.BOMBARDMENT));
                }
                case MAGEN_DEFENSE_GRID ->
                    // One hit produced against the opponent at the start of ground combat
                    // (core/battleeffect/tech.ts:41-55). The bot's equivalent is an injected
                    // start-of-combat hit; a defender-held one is assigned to the attacker on both
                    // sides (ti4calc's onStart writes otherParticipant.hitsToAssign,
                    // CombatSimulator.resolveStartOfCombat feeds defender effects to the attacker).
                    // MAGEN_OMEGA rather than a base-Magen origin because the behaviour ti4calc
                    // implements under the plain name IS the Omega text — the base card only grants
                    // Planetary Shield — and Origin is display-only to the engine in any case.
                    effects.add(
                            new SimEffect.StartOfCombatHits(1, false, SimEffect.StartOfCombatHits.Origin.MAGEN_OMEGA));
                default ->
                    throw new IllegalArgumentException(fail(
                            fixture,
                            (attacking ? "attacker" : "defender") + " declares unmapped ground battle effect '" + name
                                    + "'"));
            }
        }
        return new SimSideEffects(effects, SustainPolicy.RISK_DIRECT_HIT);
    }

    private static SimSideEffects buildSpaceEffects(Ti4calcFixture fixture, boolean attacking) {
        Ti4calcFixture.Side side = fixture.side(attacking);
        List<SimEffect> effects = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : sortedEffects(side).entrySet()) {
            String name = entry.getKey();
            int count = entry.getValue();
            if (count <= 0) {
                continue;
            }
            switch (name) {
                // Morale Boost and Fighter Prototype are hit-threshold changes, folded into
                // the units' firstRoundHitsOn by buildUnits; Antimass Deflectors, Plasma
                // Scoring and Graviton Laser System are volley changes, folded in by
                // buildVolleys. None of them is engine effect vocabulary.
                case MORALE_BOOST, FIGHTER_PROTOTYPE, ANTIMASS_DEFLECTORS, PLASMA_SCORING, GRAVITON_LASER_SYSTEM -> {}
                case COURAGEOUS_TO_THE_END -> {
                    // ti4calc: onDeath over the side's OWN dead, timesPerFight 1, rolls 2 dice at
                    // the dead unit's own combat.hit and force-destroys getLowestWorthUnit per hit
                    // (core/battleeffect/actioncard.ts:60-107). The bot's CourageousToTheEnd is
                    // the same shape — first own ship death in a combat round, once per battle,
                    // exactly 2 dice at the dead ship's steady threshold, each hit force-killing
                    // the opponent's cheapest alive ship with no sustain and no cancellation.
                    // Both resolve after the round's assignment (ti4calc in removeDeadUnits, which
                    // runs after both sides' hits are assigned) and both fire even when the owner
                    // itself has just been wiped. The two shapes the guard refuses are the two
                    // places they part company: a multi-type holder (ti4calc picks the WORST-combat
                    // unit of the death batch, the bot the first one killed) and a sustainer on the
                    // target side (ti4calc's kill tiebreak prefers the undamaged unit,
                    // core/unitGet.ts:132-134, while the bot's is positional).
                    effects.add(new SimEffect.CourageousToTheEnd());
                }
                case REFLECTIVE_SHIELDING -> {
                    // ti4calc: onSustain over the side's own sustains, +2 hits straight into the
                    // opponent's hitsToAssign, timesPerFight 1
                    // (core/battleeffect/actioncard.ts:341-360). The bot's SustainRetaliation
                    // (2 hits, 1 use, no tag filter, no ground-volley trigger) is that exactly for
                    // a combat-round sustain. ti4calc resolves the hits inside the same
                    // hit-resolution cascade and the bot in the post-assignment drain, which is
                    // the same round either way — the round's dice were rolled before either — and
                    // the guard keeps the target side sustainer-free so ti4calc's
                    // usedSustainThisTimingWindow bookkeeping cannot separate them.
                    effects.add(new SimEffect.SustainRetaliation(2, 1, 0, false));
                }
                case DIRECT_HIT -> effects.add(new SimEffect.DirectHit(count));
                case SHIELDS_HOLDING -> effects.add(new SimEffect.ShieldsHolding(count));
                case DURANIUM_ARMOR -> effects.add(new SimEffect.DuraniumArmor());
                case EMERGENCY_REPAIRS -> effects.add(new SimEffect.EmergencyRepairs());
                case ASSAULT_CANNON -> {
                    // The gate is ti4calc's and lives here because the ENGINE does not self-gate:
                    // CombatSimulator.resolveStartOfCombat (:986-991) applies every declared
                    // AssaultCannon unconditionally, and the bot's own gate is in the mapper
                    // (SimEffectDetector.assaultCannonCompositionGate). ti4calc counts non-fighter
                    // SHIPS on the OWNING side (core/battleeffect/tech.ts:85-104,
                    // getNonFighterShips) and evaluates the count at combat start; this counts the
                    // entry composition, which is the same thing for every corpus fixture because
                    // none pairs Assault Cannon with an opener that could thin the owner's fleet
                    // first. A fixture that did would need this made dynamic — which the engine
                    // cannot express, so it would be a divergence, not a translator change.
                    if (nonFighterShips(fixture, side) >= ASSAULT_CANNON_NON_FIGHTER_SHIPS) {
                        for (int i = 0; i < count; i++) {
                            effects.add(new SimEffect.AssaultCannon());
                        }
                    }
                }
                default ->
                    throw new IllegalArgumentException(fail(
                            fixture,
                            (attacking ? "attacker" : "defender") + " declares unmapped space battle effect '" + name
                                    + "'"));
            }
        }
        return new SimSideEffects(effects, SustainPolicy.RISK_DIRECT_HIT);
    }

    /** Effects in a stable order, so a translated battle is reproducible run to run. */
    private static Map<String, Integer> sortedEffects(Ti4calcFixture.Side side) {
        Map<String, Integer> sorted = new LinkedHashMap<>();
        new java.util.TreeMap<>(side.battleEffects()).forEach(sorted::put);
        return sorted;
    }

    private static int nonFighterShips(Ti4calcFixture fixture, Ti4calcFixture.Side side) {
        int count = 0;
        for (Map.Entry<String, Integer> entry : side.units().entrySet()) {
            if ("fighter".equals(entry.getKey()) || !SPACE_UNIT_ORDER.contains(entry.getKey())) {
                continue;
            }
            if (modelFor(fixture, side, entry.getKey()).getIsShip()) {
                count += entry.getValue();
            }
        }
        return count;
    }

    // ---------------------------------------------------------------------------------------
    // Unit data
    // ---------------------------------------------------------------------------------------

    /** The bot {@code UnitModel} for a ti4calc unit type on a side, honouring that side's upgrades. */
    public static UnitModel modelFor(Ti4calcFixture fixture, Ti4calcFixture.Side side, String unitType) {
        String modelId = modelIdFor(fixture, side, unitType);
        UnitModel model = Mapper.getUnit(modelId);
        if (model == null) {
            throw new IllegalStateException(fail(
                    fixture,
                    "bot unit model '" + modelId + "' (for ti4calc type '" + unitType
                            + "') does not exist. The unit data moved out from under the oracle"));
        }
        return model;
    }

    /** Table A's id lookup, with Table C's faction detour for the flagship. */
    private static String modelIdFor(Ti4calcFixture fixture, Ti4calcFixture.Side side, String unitType) {
        if ("flagship".equals(unitType)) {
            String flagshipId = FACTION_FLAGSHIP_MODEL_IDS.get(side.faction());
            if (flagshipId == null) {
                throw new IllegalArgumentException(fail(
                        fixture,
                        "declares a flagship for faction '" + side.faction()
                                + "', which Table C does not map. ti4calc reads a flagship's entire stat line off that"
                                + " faction's type:'faction' transformUnit (core/factions/<name>.ts) and the bot off a"
                                + " per-faction UnitModel, so there is no factionless flagship to fall back to. Mapped"
                                + " factions are " + new java.util.TreeSet<>(FACTION_FLAGSHIP_MODEL_IDS.keySet())));
            }
            return flagshipId;
        }
        String baseId = BASE_MODEL_IDS.get(unitType);
        if (baseId == null) {
            throw new IllegalArgumentException(
                    fail(fixture, "ti4calc unit type '" + unitType + "' has no mapped bot unit model"));
        }
        if (!side.hasUpgrade(unitType)) {
            return baseId;
        }
        String upgradedId = UPGRADE_MODEL_IDS.get(unitType);
        if (upgradedId == null) {
            throw new IllegalArgumentException(
                    fail(fixture, "ti4calc unit type '" + unitType + "' has no mapped upgraded bot unit model"));
        }
        return upgradedId;
    }

    private static boolean sustains(UnitModel model) {
        return model.getSustainDamage();
    }

    private static String fail(Ti4calcFixture fixture, String problem) {
        return "ti4calc fixture " + fixture.id() + " (" + fixture.sourceFile() + "): " + problem;
    }
}
