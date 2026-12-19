package ti4.service.combat.sim;

import java.util.HashMap;
import java.util.Map;
import ti4.game.Planet;
import ti4.game.Player;
import ti4.game.Tile;
import ti4.game.UnitHolder;
import ti4.helpers.Constants;
import ti4.model.UnitModel;
import ti4.service.combat.CombatUnitSelectionHelper;

/**
 * One side's units entering a simulated combat: who is fighting, with how many of each
 * unit, and how many of each are already damaged. This is the pluggable selection stage of the
 * state mapping — {@link #fromTile} and {@link #fromPlanet} read a real tile through the same
 * participant-selection rules the dice roller uses (space and ground combat respectively), while
 * {@link #hypothetical} and {@link #hypotheticalGround} accept an arbitrary composition (the
 * battle planner's "what if I moved these ships there?"). All feed the identical downstream
 * profile/modifier composition in {@link CombatSimStateMapper}, so a hypothetical input equal to
 * the real selection yields identical sim units by construction.
 *
 * @param player the owning player (used for unit upgrades, techs, leaders, and modifiers)
 * @param unitCounts participating units by model; must contain no null keys and positive counts
 * @param damagedCounts units per model entering with Sustain Damage already spent; missing keys
 *     mean zero
 * @param hypotheticals what-if state simulated as if declared ({@link SimHypotheticals#NONE}
 *     for every plain mapping)
 * @param staged provenance flag: {@code true} for a staged hypothetical composition
 *     ({@link #hypothetical}, {@link #hypotheticalGround}), {@code false} for a board reading
 *     ({@link #fromTile}, {@link #fromPlanet}). The campaign mapper keys its bombardment-shooter
 *     source on this (milestone-8 decision 4: staged bombard-capable ships bombard) — a staged
 *     space attacker contributes shooters from its own composition, a board-read one keeps the
 *     real tile scan. Provenance is explicit because it is undecidable from data: a staged fleet
 *     equal to the real board must still bombard from the staged composition, not the board.
 */
public record SimSideInput(
        Player player,
        Map<UnitModel, Integer> unitCounts,
        Map<UnitModel, Integer> damagedCounts,
        SimHypotheticals hypotheticals,
        boolean staged) {

    /** A board-read side (staged = false); the pre-milestone-8 four-component shape. */
    public SimSideInput(
            Player player,
            Map<UnitModel, Integer> unitCounts,
            Map<UnitModel, Integer> damagedCounts,
            SimHypotheticals hypotheticals) {
        this(player, unitCounts, damagedCounts, hypotheticals, false);
    }

    /** A side without what-ifs — the shape every pre-milestone-6 construction site uses. */
    public SimSideInput(Player player, Map<UnitModel, Integer> unitCounts, Map<UnitModel, Integer> damagedCounts) {
        this(player, unitCounts, damagedCounts, SimHypotheticals.NONE);
    }

    /** Copy of this side carrying {@code hypotheticals} instead of its current what-if state. */
    public SimSideInput withHypotheticals(SimHypotheticals hypotheticals) {
        return new SimSideInput(player, unitCounts, damagedCounts, hypotheticals, staged);
    }

    /**
     * Selects the player's real space-combat participants on {@code tile} — via
     * {@link CombatUnitSelectionHelper#collectCombatRoundUnits}, the same rules the dice roller
     * applies (ships, plus e.g. Nekro-flagship ground forces) — and seeds damaged counts from the
     * tile's unit-state tracking. Damage is summed across all unit holders in the tile because
     * the participation rules that pull units from planets (Nekro flagship, Z-Grav Eidolon)
     * always pull all of them; counts are capped at the participating quantity.
     */
    public static SimSideInput fromTile(Tile tile, Player player) {
        UnitHolder space = tile.getUnitHolders().get(Constants.SPACE);
        Map<UnitModel, Integer> units = CombatUnitSelectionHelper.collectCombatRoundUnits(tile, space, player);
        Map<UnitModel, Integer> damaged = new HashMap<>();
        String colorID = player.getColorID();
        for (Map.Entry<UnitModel, Integer> entry : units.entrySet()) {
            UnitModel unit = entry.getKey();
            if (!unit.getSustainDamage()) continue;
            int damagedCount = 0;
            for (UnitHolder holder : tile.getUnitHolders().values()) {
                damagedCount += holder.getDamagedUnitCount(unit.getUnitType(), colorID);
            }
            damagedCount = Math.min(damagedCount, entry.getValue());
            if (damagedCount > 0) {
                damaged.put(unit, damagedCount);
            }
        }
        return new SimSideInput(player, units, damaged);
    }

    /**
     * Selects the player's real ground-combat participants on {@code planet} — via
     * {@link CombatUnitSelectionHelper#collectCombatRoundUnits} with the planet holder, whose
     * ground filter is {@code getIsGroundForce() || getIsShip()}: infantry, mechs, homebrew
     * ground-force types, ground-force structures (the Hel Titan family), and committed fighters
     * (Naalu-flagship-class abilities put real fighter units on the planet holder, so they flow
     * through the ship half of the filter with no special-casing) — and seeds damaged counts
     * <b>holder-locally</b>, from this planet's own damage state only. This deliberately
     * contrasts with {@link #fromTile}'s tile-wide damage sum: the space rules that justify
     * summing (Nekro flagship / Z-Grav Eidolon pull units from every holder in the system) have
     * no ground analog — a ground combat only ever involves the units standing on its planet.
     */
    public static SimSideInput fromPlanet(Tile tile, Planet planet, Player player) {
        Map<UnitModel, Integer> units = CombatUnitSelectionHelper.collectCombatRoundUnits(tile, planet, player);
        Map<UnitModel, Integer> damaged = new HashMap<>();
        String colorID = player.getColorID();
        for (Map.Entry<UnitModel, Integer> entry : units.entrySet()) {
            UnitModel unit = entry.getKey();
            if (!unit.getSustainDamage()) continue;
            int damagedCount = Math.min(planet.getDamagedUnitCount(unit.getUnitType(), colorID), entry.getValue());
            if (damagedCount > 0) {
                damaged.put(unit, damagedCount);
            }
        }
        return new SimSideInput(player, units, damaged);
    }

    /**
     * Builds a hypothetical composition from async unit ids (e.g. {@code "dd" -> 3}), resolving
     * each id to the player's current unit upgrade via {@code getPriorityUnitByAsyncID} and
     * keeping only ships — the standard space-combat participation filter. Hypothetical fleets
     * enter undamaged.
     */
    public static SimSideInput hypothetical(Player player, Map<String, Integer> countsByAsyncId) {
        Map<UnitModel, Integer> units = new HashMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (unit == null || !unit.getIsShip()) continue;
            units.merge(unit, entry.getValue(), Integer::sum);
        }
        return new SimSideInput(player, units, Map.of(), SimHypotheticals.NONE, true);
    }

    /**
     * Ground twin of {@link #hypothetical}: resolves async unit ids the same way and keeps only
     * ground forces ({@code getIsGroundForce()}) — infantry, mechs, homebrew ground-force types,
     * and the Hel Titan family (whose unit models are ground forces). A hypothetical ground
     * party enters undamaged.
     */
    public static SimSideInput hypotheticalGround(Player player, Map<String, Integer> countsByAsyncId) {
        Map<UnitModel, Integer> units = new HashMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() == null || entry.getValue() <= 0) continue;
            UnitModel unit = player.getPriorityUnitByAsyncID(entry.getKey(), null);
            if (unit == null || !unit.getIsGroundForce()) continue;
            units.merge(unit, entry.getValue(), Integer::sum);
        }
        return new SimSideInput(player, units, Map.of(), SimHypotheticals.NONE, true);
    }
}
