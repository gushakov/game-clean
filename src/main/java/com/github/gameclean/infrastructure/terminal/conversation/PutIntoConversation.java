package com.github.gameclean.infrastructure.terminal.conversation;

import com.github.gameclean.core.usecase.inventory.PutIntoInputPort;
import com.github.gameclean.infrastructure.terminal.AffordanceKind;
import org.springframework.context.ApplicationContext;

import java.util.List;

/**
 * The {@code put … into …} item disambiguation as a {@link Conversation}: a bare number while a put-into offer
 * is armed resumes by putting the chosen content into the destination. Its own kind, distinct from
 * {@link DropConversation}'s, because the two resume different interactions — a number after
 * {@code put coins into chest} must move the coins <em>into the chest</em>, not onto the ground. The first
 * conversation to use the base's four-argument relay: it forwards the remembered destination fragment beside
 * the tokens and quantity (the {@code put … into …} designation's second half, echoed by the console exactly
 * as the typed count is), so the resuming use case re-resolves the destination against live state. Wired in
 * the composition root.
 */
public class PutIntoConversation extends AbstractSelectionConversation {

    public PutIntoConversation(ApplicationContext applicationContext) {
        super(applicationContext);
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
        // Fresh prototype per resume (like ConsoleSession's other pulls); the use case presents every outcome.
        applicationContext.getBean(PutIntoInputPort.class)
                .playerPutsChosenCandidate(ordinal, offer, quantity, destination);
    }
}
