package ti4.service.combat.odds;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Canonical text codec for the battle planner's attacker-fleet anchor line — the planner's
 * message-as-state store. A planner card carries the attacker composition inside its own Discord
 * message as one line, e.g. {@code **Attacker fleet:** 2 dn, 3 ff, 1 cv}: what the player sees
 * is exactly what is stored, and component custom_ids stay small no matter how large the fleet
 * or how long the homebrew asyncIds (the 100-char custom_id cap can never overflow on fleet
 * contents).
 *
 * <p>Round-trip contract: {@code parse(render(m)).equals(m)} for any map whose values are all
 * positive. {@link #render} is deterministic — asyncIds sorted lexicographically, zero/negative
 * counts omitted — so equal fleets always produce byte-identical anchor lines.
 *
 * <p>Only the canonical format is supported on the way back in: {@code "N asyncId"} tokens,
 * comma-separated, lenient about extra whitespace, plus {@link #EMPTY_FLEET} for an empty map.
 * {@link #parse} throws {@link IllegalArgumentException} on anything else; callers treat that
 * like a missing anchor line and re-seed a default fleet (the format-drift fallback in
 * docs/combat-odds/DESIGN.md's edge cases).
 */
public final class FleetLineCodec {

    /** Prefix of the anchor line inside a planner card message; the line ends at the newline. */
    public static final String ANCHOR_PREFIX = "**Attacker fleet:** ";

    /** Canonical rendering of an empty fleet. */
    public static final String EMPTY_FLEET = "(none)";

    private FleetLineCodec() {}

    /**
     * Renders counts by async unit id to the canonical fleet text, e.g. {@code "1 cv, 2 dn,
     * 3 ff"}: asyncIds sorted lexicographically, zero/negative/null counts omitted, an
     * effectively empty map rendered as {@link #EMPTY_FLEET}.
     */
    public static String render(Map<String, Integer> countsByAsyncId) {
        Map<String, Integer> sorted = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : countsByAsyncId.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                sorted.put(entry.getKey(), entry.getValue());
            }
        }
        if (sorted.isEmpty()) {
            return EMPTY_FLEET;
        }
        return sorted.entrySet().stream()
                .map(entry -> entry.getValue() + " " + entry.getKey())
                .collect(Collectors.joining(", "));
    }

    /**
     * Extracts the fleet text from a message containing the anchor line: everything after the
     * first {@link #ANCHOR_PREFIX} up to the end of that line, stripped. Returns {@code null}
     * when the message contains no anchor (callers re-seed).
     */
    public static String extract(String messageContent) {
        if (messageContent == null) {
            return null;
        }
        int anchorStart = messageContent.indexOf(ANCHOR_PREFIX);
        if (anchorStart < 0) {
            return null;
        }
        int fleetStart = anchorStart + ANCHOR_PREFIX.length();
        int lineEnd = messageContent.indexOf('\n', fleetStart);
        String fleetText =
                lineEnd < 0 ? messageContent.substring(fleetStart) : messageContent.substring(fleetStart, lineEnd);
        return fleetText.strip();
    }

    /**
     * Parses canonical fleet text back to counts by async unit id. {@link #EMPTY_FLEET} yields
     * an empty map; otherwise every comma-separated token must be {@code "N asyncId"} with
     * {@code N > 0} (whitespace-lenient; duplicate asyncIds merge additively, though
     * {@link #render} never emits them). The returned map is mutable, in fleet-text order.
     *
     * @throws IllegalArgumentException on any other input — blank text, malformed tokens,
     *     non-positive counts; callers re-seed a default fleet on failure
     */
    public static Map<String, Integer> parse(String fleetText) {
        if (fleetText == null) {
            throw new IllegalArgumentException("fleet text is null");
        }
        String stripped = fleetText.strip();
        if (stripped.isEmpty()) {
            throw new IllegalArgumentException("fleet text is blank");
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (EMPTY_FLEET.equals(stripped)) {
            return counts;
        }
        for (String token : stripped.split(",")) {
            String[] parts = token.strip().split("\\s+");
            if (parts.length != 2) {
                throw new IllegalArgumentException("invalid fleet token: \"" + token.strip() + "\"");
            }
            int count;
            try {
                count = Integer.parseInt(parts[0]);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("invalid count in fleet token: \"" + token.strip() + "\"", e);
            }
            if (count <= 0) {
                throw new IllegalArgumentException("fleet counts must be positive: \"" + token.strip() + "\"");
            }
            counts.merge(parts[1], count, Integer::sum);
        }
        return counts;
    }
}
