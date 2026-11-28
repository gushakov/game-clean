package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.port.ErrorHandlingPresenterOutputPort;

import java.util.List;

/**
 * Presenter (driven) output port for {@code Take}, co-located with its use case. It carries only {@code take}'s
 * <em>own</em> outcomes plus the inherited catch-all; the orient not-founds and the disambiguation outcomes
 * belong to the {@code orient} and {@code select} subcase ports respectively, which the concrete terminal
 * presenter implements alongside this one as three flat interfaces (composition, not a presenter base class) —
 * exactly as {@code examine} composes them.
 *
 * <p><b>Why {@code presentItemGotAway} is distinct from {@code select}'s
 * {@code presentTargetNoLongerAvailable}.</b> They are genuinely different domain outcomes that happen to read the
 * same to the player: {@code presentTargetNoLongerAvailable} is the <em>read-side</em> miss (re-provisioning for a
 * menu pick found the item already gone), while {@code presentItemGotAway} is the <em>write-side</em> loss (we
 * read the item as present but lost the optimistic-locking race at commit). The single-match
 * {@code take rusty} path does no read-side re-check, so the write-side guard is its only concurrency net —
 * the two are reachable on different paths and so are kept separate, even though a renderer collapses them to
 * one line.
 *
 * <p>Domain objects pass straight through ({@link Item}, {@link ItemId}, {@link ItemPile}) — no response DTOs.
 */
public interface TakePresenterOutputPort extends ErrorHandlingPresenterOutputPort {

    /**
     * Happy path: the items have been taken into the player's keeping (reached by either designation) — one,
     * or the number the player asked for of a countable kind. Never empty; taking one is the list of one.
     */
    void presentItemsTaken(List<Item> items);

    /**
     * The take lost a concurrent race: the items were present when selected but another actor's write committed
     * first, so one of this take's versioned writes was rejected and the whole take rolled back. The honest
     * "someone got there first" outcome — the write-side twin of {@code select}'s read-side
     * {@code presentTargetNoLongerAvailable}. The transaction reports one loss for the whole block, so the id
     * names an item of the attempted set, not necessarily the one that lost.
     */
    void presentItemGotAway(ItemId itemId);

    /**
     * The item is <em>anchored</em> — fixed where it stands (an anchored chest, an unauthored-portable
     * container), so the take is refused. A business outcome decided by the use case on the domain fact
     * ({@code Item#isAnchored()}), reached before any write: the item stays exactly where it was, so it is
     * not an error and not a race — its own stripe.
     */
    void presentItemAnchored(Item item);

    /**
     * The player asked for more than the designated pile holds ({@code take 5 coins} over three, or
     * {@code take 2 daggers} where a non-countable dagger is a pile of one), so the take is refused and nothing
     * moves. Decided before any write; the pile is handed over so the renderer can state how many there are.
     */
    void presentNotThatMany(ItemPile pile, int requested);
}
