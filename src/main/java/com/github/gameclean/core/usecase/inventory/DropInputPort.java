package com.github.gameclean.core.usecase.inventory;

import java.util.List;

/**
 * Driving (input) port for the <b>Drop</b> user goal: the player puts a specific thing they are carrying down
 * onto the ground of their current scene — one, or a number of a countable kind ({@code drop 2 coins}). The
 * mirror image of {@code take} over the same {@code orient}+{@code select} opening — like it, a
 * <b>two-interaction</b> use case (designate the target by description or, when that is ambiguous, by choosing
 * from a numbered menu) that <em>writes</em>: the resolved items' location moves from the player to the scene.
 *
 * <p>Both interactions are initiated by the <em>player</em>, both open with the shared {@code orient}
 * prologue and resolve a pile through the inventory-sourced {@code select} subcase, and both converge on
 * the same success outcome — {@code presentItemsDropped}:
 *
 * <ul>
 *   <li>{@link #playerDropsTarget(String, int)} — the main success scenario: designate by a descriptive
 *       fragment. Branches three ways inside {@code select} — no match, exactly one (dropped), or more than one
 *       (disambiguation menu offered).</li>
 *   <li>{@link #playerDropsChosenCandidate(int, List, int)} — designation by choosing from the candidates last
 *       offered, completing the disambiguation.</li>
 * </ul>
 *
 * <p><b>The quantity</b> is how many the player asked for, 1 when they typed none, crossing as a plain
 * {@code int} on both interactions exactly as for {@code take}. Carrying fewer is refused with the count stated.
 *
 * <p><b>Concurrency — deliberately none of {@code take}'s handling.</b> A held item is single-writer today
 * (only its holder's own {@code drop} writes it), so unlike a contested ground item there is no race to
 * lose: the versioned saves still guard integrity, but a lock loss is unreachable and would propagate to the
 * catch-all as the fault-like surprise it would be — the single-writer counterpart of {@code take}'s
 * contested-resource {@code onLockDetected}.
 *
 * <p>Both methods are {@code void}: every outcome is reported through {@link DropPresenterOutputPort}, never
 * returned. The driving adapter hands the offered tokens in as a value (dependency rejection), exactly as
 * for {@code examine}/{@code take}.
 */
public interface DropInputPort {

    /**
     * The player designates a carried thing to drop <em>by description</em>. Resolves the items in the
     * player's keeping and either drops the single match, reports nothing-matches, or — when the fragment is
     * ambiguous — offers the candidates to disambiguate.
     *
     * @param target   the player's free-text fragment (non-blank; the driving adapter supplies the trimmed
     *                 remainder of the command line)
     * @param quantity how many the player asked for (positive; 1 when none was typed)
     */
    void playerDropsTarget(String target, int quantity);

    /**
     * The player designates a carried thing to drop <em>by choosing from the candidates last offered</em> —
     * the completion of the disambiguation flow. The pick is resolved against the offered tokens (out of
     * range → no such option) and re-validated against the player's live keeping (gone → no longer
     * available; fewer than asked → not that many) before the items are dropped.
     *
     * @param ordinal                the 1-based menu number the player picked
     * @param offeredCandidateTokens the candidate id tokens last offered, in display order — supplied as a
     *                               value by the driving adapter, empty when no offer is pending
     * @param quantity               how many the player asked for with the designation the menu continues
     *                               (positive; 1 when none was typed)
     */
    void playerDropsChosenCandidate(int ordinal, List<String> offeredCandidateTokens, int quantity);
}
