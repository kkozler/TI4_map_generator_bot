package ti4.service.actioncard;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;
import org.apache.commons.lang3.StringUtils;

public final class SabotageWindow {

    private static final String VERSION = "v1";
    private static final String FIELD_SEPARATOR = "|";
    private static final String LIST_SEPARATOR = ",";
    private static final String PAIR_SEPARATOR = "=";
    private static final int FIELD_COUNT = 11;

    private final String acId;
    private final String cardPlayer;
    private final List<String> order;
    private final Set<String> declined = new LinkedHashSet<>();
    private final Map<String, String> queued = new LinkedHashMap<>();
    private final Set<String> revealed = new LinkedHashSet<>();
    private String parentAcId;
    private int round;
    private String pendingCanceller;
    private String pendingMethod;

    public sealed interface Step permits Waiting, Cancel, AllDeclined {}

    public record Waiting(String faction) implements Step {}

    public record Cancel(String faction, String method) implements Step {}

    public record AllDeclined() implements Step {}

    public SabotageWindow(String acId, String cardPlayer, List<String> order) {
        this.acId = acId;
        this.cardPlayer = cardPlayer;
        this.order = List.copyOf(order);
    }

    public String acId() {
        return acId;
    }

    public String cardPlayer() {
        return cardPlayer;
    }

    public List<String> order() {
        return order;
    }

    public int round() {
        return round;
    }

    @Nullable
    public String parentAcId() {
        return parentAcId;
    }

    public void linkParent(String parentAcId) {
        this.parentAcId = parentAcId;
    }

    public boolean isPending() {
        return pendingCanceller != null;
    }

    @Nullable
    public String pendingCanceller() {
        return pendingCanceller;
    }

    @Nullable
    public String pendingMethod() {
        return pendingMethod;
    }

    public void markPending(String canceller, String method) {
        pendingCanceller = canceller;
        pendingMethod = method;
    }

    public boolean takesPart(String faction) {
        return order.contains(faction);
    }

    public boolean hasDeclined(String faction) {
        return declined.contains(faction);
    }

    @Nullable
    public String queuedMethod(String faction) {
        return queued.get(faction);
    }

    public Set<String> queuedFactions() {
        return Set.copyOf(queued.keySet());
    }

    public void decline(String faction) {
        if (!takesPart(faction)) return;
        queued.remove(faction);
        declined.add(faction);
    }

    public void declineAll(Collection<String> factions) {
        factions.forEach(this::decline);
    }

    public void queue(String faction, String method) {
        if (!takesPart(faction) || declined.contains(faction)) return;
        queued.put(faction, method);
    }

    public Step next() {
        for (String faction : order) {
            if (declined.contains(faction)) continue;
            String method = queued.get(faction);
            if (method != null) return new Cancel(faction, method);
            return new Waiting(faction);
        }
        return new AllDeclined();
    }

    public boolean isNext(String faction) {
        return switch (next()) {
            case Waiting waiting -> waiting.faction().equals(faction);
            case Cancel cancel -> cancel.faction().equals(faction);
            case AllDeclined ignored -> false;
        };
    }

    public List<String> settledDeclines() {
        List<String> settled = new ArrayList<>();
        for (String faction : order) {
            if (!declined.contains(faction)) break;
            settled.add(faction);
        }
        return settled;
    }

    public List<String> revealNewlySettled() {
        List<String> newlySettled = new ArrayList<>();
        for (String faction : settledDeclines()) {
            if (revealed.add(faction)) newlySettled.add(faction);
        }
        return newlySettled;
    }

    public void reopen(String spentCanceller, Collection<String> unableToCancel) {
        round++;
        declined.clear();
        revealed.clear();
        queued.remove(spentCanceller);
        pendingCanceller = null;
        pendingMethod = null;
        declineAll(unableToCancel);
    }

    public String serialize() {
        return String.join(
                FIELD_SEPARATOR,
                VERSION,
                acId,
                cardPlayer,
                StringUtils.defaultString(parentAcId),
                Integer.toString(round),
                String.join(LIST_SEPARATOR, order),
                String.join(LIST_SEPARATOR, declined),
                serializeQueued(),
                String.join(LIST_SEPARATOR, revealed),
                StringUtils.defaultString(pendingCanceller),
                StringUtils.defaultString(pendingMethod));
    }

    @Nullable
    public static SabotageWindow deserialize(@Nullable String stored) {
        if (StringUtils.isBlank(stored)) return null;
        String[] fields = stored.split("\\" + FIELD_SEPARATOR, -1);
        if (fields.length != FIELD_COUNT || !VERSION.equals(fields[0])) return null;

        SabotageWindow window = new SabotageWindow(fields[1], fields[2], split(fields[5]));
        window.parentAcId = StringUtils.trimToNull(fields[3]);
        window.round = Integer.parseInt(fields[4]);
        window.declined.addAll(split(fields[6]));
        for (String pair : split(fields[7])) {
            String[] parts = pair.split(PAIR_SEPARATOR, 2);
            if (parts.length == 2) window.queued.put(parts[0], parts[1]);
        }
        window.revealed.addAll(split(fields[8]));
        window.pendingCanceller = StringUtils.trimToNull(fields[9]);
        window.pendingMethod = StringUtils.trimToNull(fields[10]);
        return window;
    }

    private String serializeQueued() {
        List<String> pairs = new ArrayList<>();
        queued.forEach((faction, method) -> pairs.add(faction + PAIR_SEPARATOR + method));
        return String.join(LIST_SEPARATOR, pairs);
    }

    private static List<String> split(String list) {
        if (list.isEmpty()) return List.of();
        return Arrays.stream(list.split(LIST_SEPARATOR))
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
