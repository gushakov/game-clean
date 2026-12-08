package com.github.gameclean.infrastructure.terminal;

import lombok.Value;

import java.util.List;
import java.util.Objects;

/**
 * The selection conversations' armed affordance: a numbered-menu offer carried as raw id <b>correlation
 * tokens</b> in the order the presenter displayed (and numbered) them. Relay-only — written once by the driven
 * presenter, read once by the resuming {@code Conversation}, forwarded straight into the input port, then
 * re-validated by the use case against live state — so the shell never resolves or decides anything from it.
 * Kept a {@code List<String>} of primitives on purpose: "primitives inward" at the driving edge (design-notes
 * §9), and the minimal currency because a durable source of truth exists to correlate the pick against.
 *
 * <p>It also carries the <b>quantity the player typed</b> with the designation the menu continues ({@code take 2
 * coin} over two kinds of coin): the one field the core did not compute. It is the player's own input, echoed
 * back to the pick so the count is not lost on the way through the menu, the way a form keeps a field's value
 * across a re-render. The console stamps it on {@link AffordanceContext} before dispatching a counted
 * designation, and {@link AffordanceContext#offer} copies it in; it is 1 for every designation that carries no
 * count. Like the tokens it is relayed, never read to decide: the use case asks whether the pile holds that many.
 *
 * <p>And, for the two-fragment designations, the <b>destination fragment</b> the player typed
 * ({@code put 3 coins into chest}): the same echo discipline as the quantity — the player's own input, kept so
 * the pick re-resolves the destination the menu does not carry. {@code null} for every designation that names
 * one thing, as for every selection conversation so far.
 *
 * @see Affordance
 */
@Value
public class SelectionAffordance implements Affordance {

    AffordanceKind kind;

    /** The offered candidate id tokens in display order. */
    List<String> tokens;

    /** The quantity the player typed with the designation this menu continues; 1 when none was typed. */
    int quantity;

    /** The destination fragment the designation named, for two-fragment designations ({@code put … into …}); else null. */
    String destination;

    public SelectionAffordance(AffordanceKind kind, List<String> tokens, int quantity, String destination) {
        this.kind = Objects.requireNonNull(kind, "kind must not be null");
        this.tokens = List.copyOf(Objects.requireNonNull(tokens, "tokens must not be null"));
        if (quantity < 1) {
            throw new IllegalArgumentException("quantity must be positive, got " + quantity);
        }
        this.quantity = quantity;
        this.destination = destination;
    }

    /** An offer continuing a designation with no typed quantity and no destination: one, none. */
    public SelectionAffordance(AffordanceKind kind, List<String> tokens) {
        this(kind, tokens, 1, null);
    }

    /** An offer continuing a counted designation with no destination (the {@code take}/{@code drop} shape). */
    public SelectionAffordance(AffordanceKind kind, List<String> tokens, int quantity) {
        this(kind, tokens, quantity, null);
    }
}
