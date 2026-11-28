package com.github.gameclean.core.usecase.inventory;

import java.util.List;

/**
 * Driving (input) port for the <b>Take</b> user goal: the player picks a specific thing up off the ground in
 * their current scene into their keeping — one, or a number of a countable kind ({@code take 3 coins}). Like
 * {@code examine}, a <b>two-interaction</b> use case — the player designates the target either by description
 * or, when that is ambiguous, by choosing from a numbered menu — but unlike {@code examine} it <em>writes</em>:
 * the resolved items' location moves from the ground to the player.
 *
 * <p>Both interactions are initiated by the <em>player</em>, both open with the shared {@code orient} prologue
 * and resolve a pile through the shared {@code select} subcase, and both converge on the same success outcome
 * — {@code presentItemsTaken}. They differ only in how the player <b>designates</b> the thing (the Cockburn
 * variation/extension structure the {@code select} subcase owns):
 *
 * <ul>
 *   <li>{@link #playerTakesTarget(String, int)} — the main success scenario: designate by a descriptive
 *       fragment. Branches three ways inside {@code select} — no match, exactly one (taken), or more than one
 *       (disambiguation menu offered).</li>
 *   <li>{@link #playerTakesChosenCandidate(int, List, int)} — designation by choosing from the candidates last
 *       offered, completing the disambiguation.</li>
 * </ul>
 *
 * <p><b>The quantity</b> is how many the player asked for, 1 when they typed none. It crosses as a plain
 * {@code int} on both interactions: on the menu path the driving adapter relays the count typed with the
 * designation that produced the menu. A pile holding fewer is refused with the count stated, never a
 * take-what-is-there.
 *
 * <p><b>Concurrency.</b> A ground item is a contested resource — any actor in the scene can grab it — so this
 * is the project's first select-then-mutate where two actors can race. {@code select}'s re-provision-and-confirm
 * only narrows the window; the authoritative close is the items' optimistic-locking versions, and a lost race
 * over any of them is presented as {@code presentItemGotAway} (the write-side twin of {@code select}'s
 * read-side {@code presentTargetNoLongerAvailable}).
 *
 * <p>Both methods are {@code void}: every outcome is reported through
 * {@link TakePresenterOutputPort}, never returned. The driving adapter hands the offered tokens in as a value
 * (dependency rejection), exactly as for {@code examine}.
 */
public interface TakeInputPort {

    /**
     * The player designates a thing to take <em>by description</em>. Resolves the items on the ground in the
     * player's current scene and either takes the single match, reports nothing-matches, or — when the
     * fragment is ambiguous — offers the candidates to disambiguate.
     *
     * @param target   the player's free-text fragment (non-blank; the driving adapter supplies the trimmed
     *                 remainder of the command line)
     * @param quantity how many the player asked for (positive; 1 when none was typed)
     */
    void playerTakesTarget(String target, int quantity);

    /**
     * The player designates a thing to take <em>by choosing from the candidates last offered</em> — the
     * completion of the disambiguation flow. The pick is resolved against the offered tokens (empty → nothing
     * offered; out of range → no such option) and re-validated against live scene state before the items are
     * taken (gone → no longer here; fewer than asked → not that many; lost race at commit → got away).
     *
     * @param ordinal                the 1-based menu number the player picked
     * @param offeredCandidateTokens the candidate id tokens last offered, in display order — supplied as a value
     *                               by the driving adapter, empty when no offer is pending
     * @param quantity               how many the player asked for with the designation the menu continues
     *                               (positive; 1 when none was typed)
     */
    void playerTakesChosenCandidate(int ordinal, List<String> offeredCandidateTokens, int quantity);
}
