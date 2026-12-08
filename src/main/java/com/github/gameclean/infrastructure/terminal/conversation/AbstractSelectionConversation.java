package com.github.gameclean.infrastructure.terminal.conversation;

import com.github.gameclean.infrastructure.terminal.Affordance;
import com.github.gameclean.infrastructure.terminal.SelectionAffordance;
import com.github.gameclean.infrastructure.terminal.command.Command;
import com.github.gameclean.infrastructure.terminal.command.SelectCommand;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.springframework.context.ApplicationContext;

import java.util.List;

/**
 * Template-Method base for the selection conversations: it factors the part every numbered-menu dialogue shares
 * — casting the answer {@link Command} to a {@link SelectCommand} and extracting its ordinal — leaving each
 * concrete to supply only its {@link #kind()} and which completion interaction the ordinal drives
 * ({@link #resumeWith(int, List, int)}). It mirrors {@code AbstractSelectTargetSubcase} (the core-side Template
 * Method) and, like it, emerges at the <em>second</em> instance — {@code examine} (first) and {@code take}
 * (second) both continue on a bare number, so the shared cast earns its base now.
 *
 * <p>The split is also a testability seam: the cast/ordinal extraction here is unit-testable in isolation,
 * while each concrete's {@code getBean}+call is exercised by integration tests, like every prototype-pull site.
 * Concretes hold the {@link ApplicationContext} to pull a <em>fresh</em> prototype use case per resume (the
 * established idiom — a captured prototype would silently defeat the scope).
 */
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PROTECTED)
public abstract class AbstractSelectionConversation implements Conversation {

    ApplicationContext applicationContext;

    @Override
    public void resume(Command command, Affordance affordance) {
        int ordinal = ((SelectCommand) command).getOrdinal();
        // A selection conversation is only armed by a SelectionAffordance, so the narrowing is total — a wrong
        // family here would be a wiring fault, exactly like the SelectCommand cast above.
        SelectionAffordance selection = (SelectionAffordance) affordance;
        resumeWith(ordinal, selection.getTokens(), selection.getQuantity(), selection.getDestination());
    }

    /**
     * Drives this conversation's completion interaction with the player's pick and the remembered offer —
     * the full relay. The default ignores the destination and defers to the three-argument hook, so only the
     * conversations whose interaction is a <em>two-fragment</em> designation ({@code put … into …}, whose menu
     * carries the destination fragment as well as the count) override this one.
     *
     * @param ordinal     the 1-based menu number the player picked
     * @param offer       the candidate tokens last offered, in display order (handed in as a value)
     * @param quantity    the quantity the player typed with the designation the menu continues (1 when none);
     *                    relayed by the conversations whose interaction counts ({@code take}, {@code drop},
     *                    {@code put … into …}), ignored by the rest
     * @param destination the destination fragment the two-fragment designation named ({@code put … into …}),
     *                    {@code null} for every other designation
     */
    protected void resumeWith(int ordinal, List<String> offer, int quantity, String destination) {
        resumeWith(ordinal, offer, quantity);
    }

    /**
     * Drives this conversation's completion interaction with the player's pick and the remembered offer — the
     * one point of variation between the single-fragment selection conversations.
     *
     * @param ordinal  the 1-based menu number the player picked
     * @param offer    the candidate tokens last offered, in display order (handed in as a value)
     * @param quantity the quantity the player typed with the designation the menu continues (1 when none); relayed
     *                 by the conversations whose interaction counts ({@code take}, {@code drop}), ignored by the rest
     */
    protected abstract void resumeWith(int ordinal, List<String> offer, int quantity);
}
