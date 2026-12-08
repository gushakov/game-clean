package com.github.gameclean.infrastructure.terminal.command;

import lombok.Value;

/**
 * Intent: the player wants to put a specific thing they are carrying <em>into a container</em>, both designated
 * by description — produced by {@code put <item> in|into <container>} and {@code put <n> <item> in|into
 * <container>} with a quantity. The parser splits the line remainder (after any leading quantity) on its
 * <em>last</em> standalone {@code in}/{@code into}; each half is a possibly multi-word fragment handed inward as
 * a primitive, and the {@code PutInto} use case does the matching. The bare {@code put <target>} with no
 * preposition is the idiomatic {@code drop} and parses to {@link DropCommand}, not this. The disambiguation
 * follow-up is a bare {@link SelectCommand}, routed by the armed selection kind.
 */
@Value
public class PutIntoCommand implements Command {

    String itemTarget;

    String containerTarget;

    /** How many the player asked for: a positive count, 1 when none was typed. */
    int quantity;

    public PutIntoCommand(String itemTarget, String containerTarget, int quantity) {
        this.itemTarget = itemTarget;
        this.containerTarget = containerTarget;
        this.quantity = quantity;
    }

    /** A put-in with no typed quantity: one. */
    public PutIntoCommand(String itemTarget, String containerTarget) {
        this(itemTarget, containerTarget, 1);
    }
}
