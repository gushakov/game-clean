package com.github.gameclean.infrastructure.terminal.conversation;

import com.github.gameclean.infrastructure.terminal.AffordanceKind;
import com.github.gameclean.infrastructure.terminal.SelectionAffordance;
import com.github.gameclean.infrastructure.terminal.command.SelectCommand;
import com.github.gameclean.infrastructure.terminal.command.UnknownCommand;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit test for the Template-Method seam in {@link AbstractSelectionConversation}: the base casts the answer
 * command to a {@link SelectCommand}, extracts its ordinal, and delegates to {@code resumeWith} with the
 * affordance's tokens. The {@code getBean}+call in each real concrete is exercised by integration tests (like
 * every prototype-pull site), so this pins only the shared cast — no {@code ApplicationContext} needed. The
 * inherited default {@code continuedBy} (a bare number continues a selection) is pinned here too.
 */
class AbstractSelectionConversationTest {

    @Test
    void resume_casts_the_command_to_an_ordinal_and_delegates_with_the_offered_tokens() {
        RecordingConversation conversation = new RecordingConversation();
        List<String> offer = List.of("itmA", "itmB", "itmC");

        conversation.resume(new SelectCommand(3), new SelectionAffordance(AffordanceKind.EXAMINE, offer));

        assertThat(conversation.lastOrdinal).isEqualTo(3);
        assertThat(conversation.lastOffer).isEqualTo(offer);
        assertThat(conversation.lastQuantity).isEqualTo(1);
    }

    @Test
    void resume_relays_the_quantity_typed_with_the_designation_the_menu_continues() {
        RecordingConversation conversation = new RecordingConversation();

        conversation.resume(new SelectCommand(1),
                new SelectionAffordance(AffordanceKind.TAKE, List.of("kind:itm3", "kind:itm15"), 2));

        assertThat(conversation.lastQuantity).isEqualTo(2);
    }

    @Test
    void resume_relays_the_destination_typed_with_a_two_fragment_designation() {
        RecordingDestinationConversation conversation = new RecordingDestinationConversation();

        conversation.resume(new SelectCommand(2),
                new SelectionAffordance(AffordanceKind.PUT_INTO, List.of("kind:itm3", "itmAAA"), 3, "chest"));

        assertThat(conversation.lastOrdinal).isEqualTo(2);
        assertThat(conversation.lastQuantity).isEqualTo(3);
        assertThat(conversation.lastDestination).isEqualTo("chest");
    }

    @Test
    void a_single_fragment_designation_relays_no_destination_and_the_base_default_defers_to_the_three_argument_hook() {
        // The recording concrete overrides only the three-argument hook: reaching it through the base's
        // resume is the pin that the four-argument default defers, dropping the (null) destination.
        RecordingConversation conversation = new RecordingConversation();

        conversation.resume(new SelectCommand(1),
                new SelectionAffordance(AffordanceKind.DROP, List.of("itmAAA")));

        assertThat(conversation.lastOffer).containsExactly("itmAAA");
    }

    @Test
    void a_selection_conversation_is_continued_by_a_bare_number_and_nothing_else() {
        RecordingConversation conversation = new RecordingConversation();

        assertThat(conversation.continuedBy(new SelectCommand(2))).isTrue();
        assertThat(conversation.continuedBy(new UnknownCommand("north"))).isFalse();
    }

    /** A minimal concrete recording the three-argument hook; the ApplicationContext is unused by the base. */
    private static final class RecordingConversation extends AbstractSelectionConversation {

        private int lastOrdinal;
        private List<String> lastOffer;
        private int lastQuantity;

        RecordingConversation() {
            super(null);
        }

        @Override
        public AffordanceKind kind() {
            return AffordanceKind.EXAMINE;
        }

        @Override
        protected void resumeWith(int ordinal, List<String> offer, int quantity) {
            this.lastOrdinal = ordinal;
            this.lastOffer = offer;
            this.lastQuantity = quantity;
        }
    }

    /** A concrete taking the four-argument hook — the {@code put … into …} shape: it records the destination too. */
    private static final class RecordingDestinationConversation extends AbstractSelectionConversation {

        private int lastOrdinal;
        private int lastQuantity;
        private String lastDestination;

        RecordingDestinationConversation() {
            super(null);
        }

        @Override
        public AffordanceKind kind() {
            return AffordanceKind.PUT_INTO;
        }

        @Override
        protected void resumeWith(int ordinal, List<String> offer, int quantity) {
            throw new IllegalStateException("a put-into resume always carries its destination fragment");
        }

        @Override
        protected void resumeWith(int ordinal, List<String> offer, int quantity, String destination) {
            this.lastOrdinal = ordinal;
            this.lastQuantity = quantity;
            this.lastDestination = destination;
        }
    }
}
