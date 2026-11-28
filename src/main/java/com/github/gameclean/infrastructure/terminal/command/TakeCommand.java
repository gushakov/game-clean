package com.github.gameclean.infrastructure.terminal.command;

import lombok.Value;

/**
 * Intent: the player wants to take a specific thing off the ground, designated <em>by description</em> —
 * produced by {@code take <target>} and {@code get <target>}, or {@code take <n> <target>} with a quantity. The
 * {@code target} is the free-text remainder of the command line (a possibly multi-word fragment like "rusty
 * sword"); the {@code quantity} is how many the player asked for, 1 when they typed none. The console hands both
 * inward as primitives and the {@code Take} use case does the matching and the counting. Mirrors
 * {@link ExamineCommand}; the disambiguation follow-up is a bare {@link SelectCommand}, routed to {@code take} by
 * the armed selection kind.
 */
@Value
public class TakeCommand implements Command {

    String target;

    /** How many the player asked for: a positive count, 1 when none was typed. */
    int quantity;

    public TakeCommand(String target, int quantity) {
        this.target = target;
        this.quantity = quantity;
    }

    /** A take with no typed quantity: one. */
    public TakeCommand(String target) {
        this(target, 1);
    }
}
