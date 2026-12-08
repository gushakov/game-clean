package com.github.gameclean.core.usecase.inventory;

import java.util.List;

/**
 * Driving (input) port for the <b>PutInto</b> user goal: the player moves a specific thing they are carrying
 * <em>into a container</em> lying in their current scene — coins into a chest, a key into a corpse's pocket —
 * completing the inventory criss-cross: {@code take} selects by scene and mutates by player, {@code drop}
 * selects by player and mutates by scene, {@code take-from} selects over containers and mutates by player, and
 * this selects by player and mutates by container. A <b>two-interaction</b> use case (designate the item by
 * description or, when that is ambiguous, by choosing from a numbered menu) that <em>writes</em>: the resolved
 * items' location moves from the player's keeping to inside the container.
 *
 * <p><b>The container fragment names a <em>destination</em>, not a search scope.</b> Unlike {@code TakeFrom},
 * where every fragment-matching container is searched and the container needs no disambiguation, here exactly
 * one container must be picked: nothing matches is its own outcome, and so is more than one — the player is
 * asked to name the destination more precisely rather than offered a second menu, because one extra word
 * resolves what a dialogue would only delay. Only the <em>item</em> ever gets the disambiguation menu, resolved
 * over the player's keeping through the same inventory-sourced {@code select} subcase {@code drop} uses.
 *
 * <p><b>The quantity</b> is how many the player asked for, 1 when they typed none, crossing as a plain
 * {@code int} on both interactions exactly as for {@code take}/{@code drop}: {@code put 3 coins into chest}
 * moves three coins of the designated kind; carrying fewer is refused with the count stated.
 *
 * <p><b>Concurrency — single-writer writes, contestable destination.</b> The written rows are the player's own
 * carried items, so there is no lock race to lose and no got-away twin of {@code take}'s on the write itself.
 * What <em>is</em> contestable is the destination by reference: another actor can lift the container between
 * resolving it and committing, so the write tail re-checks it still lies on the ground here and refuses with
 * {@code presentContainerGotAway} if it does not — a checkpointed outcome, not a lock.
 *
 * <p>Both methods are {@code void}: every outcome is reported through {@link PutIntoPresenterOutputPort},
 * never returned. The driving adapter hands the offered tokens and the remembered container fragment in as
 * values (dependency rejection), exactly as for {@code drop}.
 */
public interface PutIntoInputPort {

    /**
     * The player designates a carried thing to put into a container, both <em>by description</em>. Resolves the
     * destination among the containers on the ground here (none or several are refusals of this use case's
     * own), then resolves the item in the player's keeping — the single match is put in, nothing-matches or
     * ambiguity are {@code select}'s outcomes.
     *
     * @param itemTarget      the player's free-text fragment for the thing to put (non-blank)
     * @param containerTarget the player's free-text fragment for the destination container (non-blank)
     * @param quantity        how many the player asked for (positive; 1 when none was typed)
     */
    void playerPutsTargetInto(String itemTarget, String containerTarget, int quantity);

    /**
     * The player designates a carried thing to put in <em>by choosing from the candidates last offered</em> —
     * the completion of the item disambiguation. The pick is resolved against the offered tokens (out of range
     * → no such option) and re-validated against the player's live keeping, and the destination is re-resolved
     * from the fragment the original command named (gone or now ambiguous are the same refusals as before,
     * decided again against live state) before any item moves.
     *
     * @param ordinal                the 1-based menu number the player picked
     * @param offeredCandidateTokens the candidate id tokens last offered, in display order — supplied as a
     *                               value by the driving adapter, empty when no offer is pending
     * @param quantity               how many the player asked for with the designation the menu continues
     *                               (positive; 1 when none was typed)
     * @param containerTarget        the container fragment the designation the menu continues named — the
     *                               player's own input, echoed back so the destination is not lost on the way
     *                               through the menu
     */
    void playerPutsChosenCandidate(int ordinal, List<String> offeredCandidateTokens, int quantity,
                                   String containerTarget);
}
