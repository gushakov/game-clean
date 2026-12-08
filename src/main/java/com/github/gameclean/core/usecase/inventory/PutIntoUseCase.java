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
 * Moves carried items into a container lying in the player's current scene. Implementation of
 * {@link PutIntoInputPort}; framework-free, wired by the composition root, exercised in isolation against
 * mocked subcases and ports.
 *
 * <p><b>The closing diagonal of the inventory criss-cross.</b> {@code take} selects by scene and mutates by
 * player, {@code drop} selects by player and mutates by scene, {@code take-from} selects over containers and
 * mutates by player — this selects by player (the keeping-sourced {@code select} {@code drop} uses) and mutates
 * by container, the {@code TakeFrom} destination logic inverted. The {@code orient} prologue resolves both
 * coordinates; every input reaching the write tail is already a valid domain object.
 *
 * <p><b>Two designations, but only one dialogue — and the destination is not it.</b> The command names an item
 * and a container; only the item is disambiguated. The destination is resolved inline, as a filter over the
 * scene's ground (the containers it designates that the fragment matches), with <em>two</em> refusals of its
 * own: none ({@code presentNoSuchContainer}) and <em>several</em> ({@code presentAmbiguousContainer}) — the
 * inversion of {@code TakeFrom}, where several matching containers are simply all searched. A destination must
 * be one thing, and asking the player for one more word costs less than arming a second menu they must read.
 *
 * <p><b>The write tail, shared by both interactions.</b> Once the destination is resolved and {@code select}
 * returns the keeping pile, both designations converge on {@link #putFromResolvedPile}: a pile holding fewer
 * than asked is refused ({@code presentNotThatMany}); then the destination is re-checked against live state —
 * still an {@link Location.OnGround} container of this scene — because it is a by-reference coordinate no
 * version check covers; then the first {@code quantity} members are moved ({@code item.placedInside}) and saved
 * inside one narrow read-write transaction, with the success presented as the statement after it. The container
 * owns no collection, so only the moved items' rows are written — never the container's.
 *
 * <p><b>Deliberately the plain transaction overload — {@code drop}'s single-writer argument, kept whole.</b>
 * The written rows are the player's own carried items, written only by their holder, so there is no lock race
 * to lose (design-notes §5: contested→handler, single-writer→propagate). The contestable fact is the
 * <em>destination</em>, and it is handled where it is actually contested — as the checkpointed
 * {@code presentContainerGotAway}, not as a lock-loss stripe on the write.
 *
 * <p><b>The menu pick re-resolves the destination from the player's own fragment.</b> No container <em>identity</em>
 * travels with a menu pick; the fragment the original command typed is echoed back by the driving adapter (the
 * {@code rememberTypedQuantity} precedent) and re-run through the same destination resolution — gone or now
 * ambiguous are the very same refusals, decided again against live state. The fungibility that lets any
 * matching container answer for the named one is {@code TakeFrom}'s: the player pointed at "the chest", and the
 * live question is merely "which chest answers to that now?".
 *
 * <p>On every path exactly one {@code present*} is reached: a subcase presents its own outcome and throws
 * {@link SubcaseAlreadyPresented} (swallowed here as a no-op); this use case presents the destination refusals
 * and the shortage refusal, or — past the block — the success; the outermost {@code catch} routes anything
 * unhandled to {@code presentError}.
 */
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class PutIntoUseCase implements PutIntoInputPort {

    PutIntoPresenterOutputPort presenter;
    OrientPlayerSubcaseInputPort orientPlayerSubcase;
    SelectTargetSubcaseInputPort<PlayerId, ItemPile> selectTargetSubcase;
    ItemRepositoryOperationsOutputPort itemOps;
    TransactionOperationsOutputPort txOps;

    @Override
    public void playerPutsTargetInto(String itemTarget, String containerTarget, int quantity) {
        try {
            OrientPlayerResult bearings = orientPlayerSubcase.playerGetsBearings();

            // Checkpoint — where it goes: exactly one container on the ground here answers to the fragment.
            // Both refusals are this use case's own outcomes; the item is not looked at until the destination stands.
            Item container = resolveContainer(bearings.getScene().getId(), containerTarget);
            if (container == null) {
                return;
            }

            ItemPile pile = selectTargetSubcase.playerDesignatesTarget(itemTarget, bearings.getPlayer().getId());
            putFromResolvedPile(bearings.getScene().getId(), container, pile, quantity);
        } catch (SubcaseAlreadyPresented e) {
            // The orient or select subcase already presented its outcome; no-op.
        } catch (Exception e) {
            presenter.presentError(e);
        }
    }

    @Override
    public void playerPutsChosenCandidate(int ordinal, List<String> offeredCandidateTokens, int quantity,
                                          String containerTarget) {
        try {
            OrientPlayerResult bearings = orientPlayerSubcase.playerGetsBearings();

            // No identity travels with a menu pick: the fragment is echoed back and the destination resolved
            // again against live state — the same two refusals as the direct path, decided the same way.
            Item container = resolveContainer(bearings.getScene().getId(), containerTarget);
            if (container == null) {
                return;
            }

            ItemPile pile = selectTargetSubcase.playerDesignatesChosenCandidate(
                    ordinal, offeredCandidateTokens, bearings.getPlayer().getId());
            putFromResolvedPile(bearings.getScene().getId(), container, pile, quantity);
        } catch (SubcaseAlreadyPresented e) {
            // The orient or select subcase already presented its outcome; no-op.
        } catch (Exception e) {
            presenter.presentError(e);
        }
    }

    /**
     * The destination, among the containers on the ground here, that the fragment designates — or {@code null}
     * after presenting the refusal: none matches ({@code presentNoSuchContainer}), or several do and the player
     * must name one more precisely ({@code presentAmbiguousContainer}).
     */
    private Item resolveContainer(SceneId scene, String containerTarget) {
        List<Item> matching = containersOnGround(scene).stream()
                .filter(container -> container.matches(containerTarget))
                .toList();
        if (matching.isEmpty()) {
            presenter.presentNoSuchContainer(containerTarget);
            return null;
        }
        if (matching.size() > 1) {
            presenter.presentAmbiguousContainer(containerTarget);
            return null;
        }
        return matching.get(0);
    }

    /**
     * The shared write tail: refuse a pile holding fewer than asked; refuse a destination another actor has
     * lifted since it was resolved (its by-reference location is the one fact no version check covers);
     * otherwise move the first {@code quantity} members inside the container and persist them in one narrow
     * transaction, then present the success. Void and terminal — it ends in a presentation on every path, so
     * callers do nothing after it. Plain overload on purpose: a lock loss on single-writer held items is
     * unreachable, so it is left to propagate as a fault rather than handled as an outcome.
     */
    private void putFromResolvedPile(SceneId scene, Item container, ItemPile pile, int quantity) {
        // Checkpoint — the player carries fewer than they asked to put in: refused with the count, nothing moves.
        if (quantity > pile.size()) {
            presenter.presentNotThatMany(pile, quantity);
            return;
        }
        // Checkpoint — the destination must still lie on the ground here; another actor may have lifted it
        // (across the menu, or since the filter above), and an item buried in a carried chest is out of reach.
        if (!containerStillOnGround(scene, container.getId())) {
            presenter.presentContainerGotAway(container);
            return;
        }
        List<Item> placed = pile.pick(quantity).stream()
                .map(item -> item.placedInside(container.getId()))
                .toList();
        txOps.doInTransaction(false, () -> placed.forEach(itemOps::saveItem));
        presenter.presentItemsPutInto(placed, container);
    }

    /** The items on the scene's ground that can hold things. Held containers are out of reach of this goal. */
    private List<Item> containersOnGround(SceneId scene) {
        return itemOps.findItemsInScene(scene).stream()
                .filter(Item::isContainer)
                .toList();
    }

    /** A fresh live read of the destination — the contested read behind the single-writer write. */
    private boolean containerStillOnGround(SceneId scene, ItemId containerId) {
        return itemOps.findItemsInScene(scene).stream()
                .anyMatch(item -> item.isContainer() && containerId.equals(item.getId()));
    }
}
