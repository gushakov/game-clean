package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.port.ErrorHandlingPresenterOutputPort;

import java.util.List;

/**
 * Presenter (driven) output port for {@code PutInto}, co-located with its use case. It carries only the use
 * case's <em>own</em> outcomes plus the inherited catch-all; the orient not-founds and the item disambiguation
 * outcomes belong to the {@code orient} and {@code select} subcase ports, which the concrete terminal presenter
 * implements alongside this one as three flat interfaces — exactly as {@code drop} and {@code take-from} compose
 * them.
 *
 * <p>Like {@code TakeFrom}'s port, it deliberately repeats {@code drop}'s {@code presentNotThatMany} by name
 * rather than extending its port: ports are flat, and a port declares exactly what its owner presents — here
 * the shortage is stated against the keeping, in {@code drop}'s exact words, while the success names the
 * container the items went <em>into</em>, which {@code Drop} cannot.
 *
 * <p><b>No got-away twin on the write itself.</b> The written rows are the player's own carried items —
 * single-writer, no lock race to present (the {@code Drop} precedent). The container's three refusals instead
 * trace the destination's life: nothing it designates ({@link #presentNoSuchContainer}), more than one thing it
 * designates ({@link #presentAmbiguousContainer}), and one that was there when resolved but another actor
 * lifted it before the commit ({@link #presentContainerGotAway}) — the contested <em>read</em> this
 * single-writer write carries.
 *
 * <p>Domain objects pass straight through ({@link Item}, {@link ItemPile}) — no response DTOs.
 */
public interface PutIntoPresenterOutputPort extends ErrorHandlingPresenterOutputPort {

    /**
     * Happy path: the items now lie inside the container (reached by either designation) — one, or the number
     * the player asked for of a countable kind. Never empty; putting in one is the list of one.
     *
     * @param items     the items as placed — now lying inside {@code container}
     * @param container the destination they went into
     */
    void presentItemsPutInto(List<Item> items, Item container);

    /**
     * The player asked to put in more than they carry of the designated kind, so the put is refused and nothing
     * moves. Decided before any write; the pile is handed over so the renderer can state how many are carried.
     */
    void presentNotThatMany(ItemPile pile, int requested);

    /**
     * No container on the ground here is designated by the container fragment — nothing the fragment names lies
     * here, or what it names is not a container. Decided before the item is even looked at.
     */
    void presentNoSuchContainer(String containerTarget);

    /**
     * The container fragment designates <em>more than one</em> container on the ground here. Unlike a
     * {@code take … from …} search — where several candidates are simply all searched — a destination must be
     * one thing, so the put is refused and the player is asked to name it more precisely.
     */
    void presentAmbiguousContainer(String containerTarget);

    /**
     * The destination was on the ground when resolved but another actor moved it before this write committed —
     * the container is no longer within reach here, so nothing was put in. The contested-destination twin of
     * {@code take}'s write-side {@code presentItemGotAway}, for the one reference this single-writer write reads.
     */
    void presentContainerGotAway(Item container);
}
