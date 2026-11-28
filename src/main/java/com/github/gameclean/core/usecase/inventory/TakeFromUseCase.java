package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.SubcaseAlreadyPresented;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;
import com.github.gameclean.core.port.transaction.TransactionOperationsOutputPort;
import com.github.gameclean.core.usecase.orient.OrientPlayerResult;
import com.github.gameclean.core.usecase.orient.OrientPlayerSubcaseInputPort;
import com.github.gameclean.core.usecase.select.SelectTargetSubcaseInputPort;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;

import java.util.List;

/**
 * Takes an item out of a container lying in the player's current scene into the player's keeping.
 * Implementation of {@link TakeFromInputPort}; framework-free, wired by the composition root, exercised in
 * isolation against mocked subcases and ports.
 *
 * <p><b>Two designations, one dialogue.</b> The command names an item and a container, but only the item is
 * ever disambiguated. The container fragment is resolved <em>here</em>, inline, as a plain filter over the
 * scene's ground — the containers it designates — with a single outcome of its own (none:
 * {@code presentNoSuchContainer}). The surviving set is the <em>coordinate</em> handed to the {@code select}
 * subcase, which matches the item fragment over the union of their contents and owns every disambiguation
 * outcome. A second, container-level menu would buy nothing the player wants — two look-alike corpses are not
 * a choice worth asking about when only one of them holds the ring — and would need two armed menus where the
 * terminal holds one.
 *
 * <p><b>The menu pick is re-validated against reachability, not against the original fragment.</b> The
 * chosen-content interaction is handed only the offered tokens, so it re-provisions over <em>every</em>
 * container on the ground here: the remembered token identifies the item, and the live question is merely
 * "does it still lie inside something within reach?".
 *
 * <p><b>The write tail</b> mirrors {@code Take}'s. Its opening checkpoint is the anchored refusal — read off
 * the <em>item being taken</em>, never the container: a corpse is anchored and is exactly what one takes from.
 * Past that gate the item moves into the player's keeping ({@code item.takenBy} — the mutator is
 * location-agnostic, so no model change was needed) and is saved inside one narrow read-write transaction
 * that holds the write and nothing else. The block returns what it settled (a {@link TakeFromAttempt}) and the
 * presentation is the plain statement after it. Only the contained item's row is written; the container owns
 * no collection, so it is neither written nor version-checked.
 *
 * <p><b>Concurrency.</b> Contents of a container on the ground are within any actor's reach, so the write is
 * contested like a ground take: the lock-aware
 * {@link TransactionOperationsOutputPort#doInTransactionWithResult(java.util.function.Supplier, Object)
 * doInTransactionWithResult}, whose lost race comes back as {@link TakeFromAttempt#GOT_AWAY} and is presented
 * as {@code presentItemGotAway}.
 *
 * <p>{@code select} resolves an {@link ItemPile}, grouped over every searched container; the take receives the
 * first of its members and names the container that member lies in. A countable kind spread over two
 * containers is therefore one candidate, and the success names wherever the item handed over came from.
 *
 * <p>On every path exactly one {@code present*} is reached: a subcase presents its own outcome and throws
 * {@link SubcaseAlreadyPresented} (swallowed here as a no-op); this use case presents no-such-container, the
 * anchored refusal, or — past the block — the take or the lost race; the outermost {@code catch} routes anything
 * unhandled to {@code presentError}.
 */
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class TakeFromUseCase implements TakeFromInputPort {

    TakeFromPresenterOutputPort presenter;
    OrientPlayerSubcaseInputPort orientPlayerSubcase;
    SelectTargetSubcaseInputPort<List<ItemId>, ItemPile> selectTargetSubcase;
    ItemRepositoryOperationsOutputPort itemOps;
    TransactionOperationsOutputPort txOps;

    @Override
    public void playerTakesTargetFrom(String itemTarget, String containerTarget) {
        try {
            OrientPlayerResult bearings = orientPlayerSubcase.playerGetsBearings();

            // Checkpoint — where to look: the containers on the ground here that the fragment designates.
            // None is a presented outcome of this use case's own; several is not an ambiguity to resolve —
            // all of them are searched.
            List<Item> containers = containersOnGround(bearings.getScene().getId()).stream()
                    .filter(container -> container.matches(containerTarget))
                    .toList();
            if (containers.isEmpty()) {
                presenter.presentNoSuchContainer(containerTarget);
                return;
            }

            ItemPile pile = selectTargetSubcase.playerDesignatesTarget(itemTarget, idsOf(containers));
            takeResolvedItem(bearings.getPlayer().getId(), pile.pick(1).get(0), containers);
        } catch (SubcaseAlreadyPresented e) {
            // The orient or select subcase already presented its outcome; no-op.
        } catch (Exception e) {
            presenter.presentError(e);
        }
    }

    @Override
    public void playerTakesChosenContent(int ordinal, List<String> offeredCandidateTokens) {
        try {
            OrientPlayerResult bearings = orientPlayerSubcase.playerGetsBearings();

            // No fragment travels with a menu pick: re-validate against everything within reach. If the
            // containers are gone the subcase finds nothing and presents "no longer available" itself.
            List<Item> containers = containersOnGround(bearings.getScene().getId());

            ItemPile pile = selectTargetSubcase.playerDesignatesChosenCandidate(
                    ordinal, offeredCandidateTokens, idsOf(containers));
            takeResolvedItem(bearings.getPlayer().getId(), pile.pick(1).get(0), containers);
        } catch (SubcaseAlreadyPresented e) {
            // The orient or select subcase already presented its outcome; no-op.
        } catch (Exception e) {
            presenter.presentError(e);
        }
    }

    /**
     * What the take's transaction settled: the versioned write committed, or it lost a concurrent race and
     * rolled back. Private to this use case; it only carries the block's one bit to the presentation.
     */
    private enum TakeFromAttempt { TAKEN, GOT_AWAY }

    /**
     * The shared write tail: refuse an anchored item, otherwise move the resolved item into the holder's
     * keeping, persist it in one narrow transaction, and present what the transaction settled. Void and terminal — it ends in a presentation on every path, so
     * callers do nothing after it.
     */
    private void takeResolvedItem(PlayerId holder, Item item, List<Item> containers) {
        // Checkpoint — the anchored gate reads the item taken, not the container it lies in.
        if (item.isAnchored()) {
            presenter.presentItemAnchored(item);
            return;
        }
        Item container = containerHolding(item, containers);
        Item taken = item.takenBy(holder);

        // The write set, and nothing else.
        TakeFromAttempt attempt = txOps.doInTransactionWithResult(
                () -> {
                    itemOps.saveItem(taken);
                    return TakeFromAttempt.TAKEN;
                },
                TakeFromAttempt.GOT_AWAY);

        // All presentation is after the block: the transaction has committed or rolled back by now.
        if (attempt == TakeFromAttempt.TAKEN) {
            presenter.presentItemTakenFrom(taken, container);
        } else {
            presenter.presentItemGotAway(item.getId());
        }
    }

    /** The items on the scene's ground that can hold things. Held containers are out of reach of this goal. */
    private List<Item> containersOnGround(SceneId scene) {
        return itemOps.findItemsInScene(scene).stream()
                .filter(Item::isContainer)
                .toList();
    }

    private static List<ItemId> idsOf(List<Item> containers) {
        return containers.stream().map(Item::getId).toList();
    }

    /**
     * The container, among those searched, that the resolved item lies inside — needed only to name it in the
     * success outcome. The item was provisioned from exactly these containers, so a miss is a wiring fault
     * (a select subcase bound to a different provenance), not a player outcome: it throws to the catch-all,
     * like the select skeleton's own empty-offer precondition.
     */
    private static Item containerHolding(Item item, List<Item> containers) {
        return containers.stream()
                .filter(container -> new Location.Inside(container.getId()).equals(item.getLocation()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "take-from resolved an item lying in none of the searched containers — "
                                + "the select subcase must provision from the containers it is handed"));
    }
}
