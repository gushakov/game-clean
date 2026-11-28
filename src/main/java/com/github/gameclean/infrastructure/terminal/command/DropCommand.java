package com.github.gameclean.infrastructure.terminal.command;

import lombok.Value;

/**
 * Intent: the player wants to put down a specific thing they are carrying, designated <em>by description</em> —
 * produced by {@code drop <target>} and {@code put <target>}, or {@code drop <n> <target>} with a quantity. The
 * {@code target} is the free-text remainder of the command line (a possibly multi-word fragment like "rusty
 * sword"); the {@code quantity} is how many the player asked for, 1 when they typed none. The console hands both
 * inward as primitives and the {@code Drop} use case does the matching and the counting. Mirrors
 * {@link TakeCommand}; the disambiguation follow-up is a bare {@link SelectCommand}, routed to {@code drop} by the
 * armed selection kind.
 */
@Value
public class DropCommand implements Command {

    String target;

    /** How many the player asked for: a positive count, 1 when none was typed. */
    int quantity;

    public DropCommand(String target, int quantity) {
        this.target = target;
        this.quantity = quantity;
    }

    /** A drop with no typed quantity: one. */
    public DropCommand(String target) {
        this(target, 1);
    }
}
