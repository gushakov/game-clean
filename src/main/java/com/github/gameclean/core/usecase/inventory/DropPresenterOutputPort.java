package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.port.ErrorHandlingPresenterOutputPort;

import java.util.List;

/**
 * Presenter (driven) output port for {@code Drop}, co-located with its use case. It carries only
 * {@code drop}'s <em>own</em> outcomes plus the inherited catch-all; the orient not-founds and the
 * disambiguation outcomes belong to the {@code orient} and {@code select} subcase ports respectively, which
 * the concrete terminal presenter implements alongside this one as three flat interfaces (composition, not a
 * presenter base class) — exactly as {@code examine} and {@code take} compose them.
 *
 * <p><b>Deliberately no {@code presentItemGotAway} twin.</b> {@code take} distinguishes a
 * write-side lock loss because a ground item is contested by any actor in the scene; a held item is
 * single-writer (only its holder drops it), so that race does not exist here and no lock-loss outcome is
 * minted for it. Should the unreachable happen, the propagating {@code OptimisticLockingError} rides to
 * {@code presentError} as the fault-like surprise it would be — the contested→handler vs
 * single-writer→propagate contrast (design-notes §5).
 *
 * <p>Domain objects pass straight through ({@link Item}, {@link ItemPile}) — no response DTOs.
 */
public interface DropPresenterOutputPort extends ErrorHandlingPresenterOutputPort {

    /**
     * Happy path: the items now lie on the ground of the player's current scene (reached by either designation)
     * — one, or the number the player asked for of a countable kind. Never empty; dropping one is the list of one.
     */
    void presentItemsDropped(List<Item> items);

    /**
     * The player asked to drop more than they carry of the designated kind ({@code drop 5 coins} while carrying
     * three, or {@code drop 2 daggers} where a non-countable dagger is a pile of one), so the drop is refused and
     * nothing moves. Decided before any write; the pile is handed over so the renderer can state how many there are.
     */
    void presentNotThatMany(ItemPile pile, int requested);
}
