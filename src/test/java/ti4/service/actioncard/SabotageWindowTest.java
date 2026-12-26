package ti4.service.actioncard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SabotageWindowTest {

    private static SabotageWindow window() {
        // The card was played by "sol"; the others respond in turn order: hacan, then jolnar, then xxcha.
        return new SabotageWindow("ac_card", "sol", List.of("hacan", "jolnar", "xxcha"));
    }

    @Test
    void waitsOnTheFirstPlayerWhoHasNotDecided() {
        SabotageWindow window = window();

        assertThat(window.next()).isEqualTo(new SabotageWindow.Waiting("hacan"));
    }

    @Test
    void laterQueuedCancelWaitsForEarlierPlayersToDecline() {
        SabotageWindow window = window();
        window.queue("jolnar", "ac");

        assertThat(window.next()).isEqualTo(new SabotageWindow.Waiting("hacan"));

        window.decline("hacan");

        assertThat(window.next()).isEqualTo(new SabotageWindow.Cancel("jolnar", "ac"));
    }

    @Test
    void earlierPlayerCancelsBeforeALaterPlayerWhoQueuedFirst() {
        // Request case 1: jolnar clicks first, but hacan is ahead in turn order and gets to cancel.
        SabotageWindow window = window();
        window.queue("jolnar", "ac");
        window.queue("hacan", "xxcha");

        assertThat(window.next()).isEqualTo(new SabotageWindow.Cancel("hacan", "xxcha"));
    }

    @Test
    void onlyDeclinesAheadOfTheUndecidedPlayerAreSettled() {
        // Request case 2: xxcha's early decline stays hidden while hacan has not decided.
        SabotageWindow window = window();
        window.decline("xxcha");

        assertThat(window.settledDeclines()).isEmpty();

        window.decline("hacan");

        assertThat(window.settledDeclines()).containsExactly("hacan");
        assertThat(window.revealNewlySettled()).containsExactly("hacan");
        assertThat(window.revealNewlySettled()).isEmpty();
    }

    @Test
    void everyoneDecliningClosesTheWindow() {
        SabotageWindow window = window();
        window.declineAll(List.of("hacan", "jolnar", "xxcha"));

        assertThat(window.next()).isInstanceOf(SabotageWindow.AllDeclined.class);
        assertThat(window.revealNewlySettled()).containsExactly("hacan", "jolnar", "xxcha");
    }

    @Test
    void aDeclineIsFinalForTheRound() {
        SabotageWindow window = window();
        window.decline("hacan");
        window.queue("hacan", "ac");

        assertThat(window.queuedMethod("hacan")).isNull();
        assertThat(window.next()).isEqualTo(new SabotageWindow.Waiting("jolnar"));
    }

    @Test
    void theCardPlayerHasNoTurn() {
        SabotageWindow window = window();
        window.queue("sol", "ac");

        assertThat(window.takesPart("sol")).isFalse();
        assertThat(window.queuedFactions()).isEmpty();
    }

    @Test
    void reopeningResetsDeclinesAndDropsTheSpentSabotage() {
        // hacan's Sabotage was itself canceled; everyone decides again, jolnar's queued cancel still stands.
        SabotageWindow window = window();
        window.decline("xxcha");
        window.queue("hacan", "ac");
        window.queue("jolnar", "ac");
        window.markPending("hacan", "ac");
        window.revealNewlySettled();

        window.reopen("hacan", List.of("xxcha"));

        assertThat(window.round()).isEqualTo(1);
        assertThat(window.isPending()).isFalse();
        assertThat(window.queuedMethod("hacan")).isNull();
        assertThat(window.queuedMethod("jolnar")).isEqualTo("ac");
        assertThat(window.hasDeclined("xxcha")).isTrue();
        assertThat(window.next()).isEqualTo(new SabotageWindow.Waiting("hacan"));
    }

    @Test
    void survivesARoundTripThroughStorage() {
        SabotageWindow window = window();
        window.linkParent("parent_card");
        window.decline("hacan");
        window.queue("jolnar", "empy");
        window.revealNewlySettled();
        window.markPending("jolnar", "empy");

        SabotageWindow restored = SabotageWindow.deserialize(window.serialize());

        assertThat(restored).isNotNull();
        assertThat(restored.serialize()).isEqualTo(window.serialize());
        assertThat(restored.acId()).isEqualTo("ac_card");
        assertThat(restored.cardPlayer()).isEqualTo("sol");
        assertThat(restored.parentAcId()).isEqualTo("parent_card");
        assertThat(restored.order()).containsExactly("hacan", "jolnar", "xxcha");
        assertThat(restored.pendingCanceller()).isEqualTo("jolnar");
        assertThat(restored.pendingMethod()).isEqualTo("empy");
        assertThat(restored.next()).isEqualTo(new SabotageWindow.Cancel("jolnar", "empy"));
    }

    @Test
    void unreadableStorageGivesNoWindow() {
        assertThat(SabotageWindow.deserialize("")).isNull();
        assertThat(SabotageWindow.deserialize("v0|x")).isNull();
    }
}
