package com.github.gameclean.infrastructure.terminal.presenter;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.usecase.inventory.PutIntoPresenterOutputPort;
import com.github.gameclean.core.usecase.orient.OrientPlayerPresenterOutputPort;
import com.github.gameclean.core.usecase.select.SelectTargetPresenterOutputPort;
import com.github.gameclean.infrastructure.terminal.AffordanceContext;
import com.github.gameclean.infrastructure.terminal.AffordanceKind;
import com.github.gameclean.infrastructure.terminal.render.Console;
import com.github.gameclean.infrastructure.terminal.render.ItemRenderer;
import com.github.gameclean.infrastructure.terminal.render.OrientRenderer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;

import java.util.Comparator;
import java.util.List;

/**
 * Secondary (driven) adapter rendering the {@code PutInto} use case's outcomes to the shared JLine console.
 * The same flat composition as its {@code drop} sibling — the {@code orient} port, the {@code select} port,
 * and the use case's own — over the shared renderers.
 *
 * <p>It shares {@code drop}'s <b>carry-flavored</b> select English (the item menu reads the player's keeping:
 * "you are not carrying anything like that", "you are no longer carrying that", and the shortage refusal in
 * {@code drop}'s exact "you are carrying only N" words), and differs where the destination shows: the use
 * case's own outcomes render the container refusals and the putting-in confirmation. The menu arms
 * {@link AffordanceKind#PUT_INTO} so a subsequent bare number resumes putting the chosen item <em>into the
 * named container</em>; the destination fragment rides the offer, copied by {@link AffordanceContext#offer}
 * from the console's echo of the player's own line (the typed-quantity discipline). The menu order is decided
 * once here and both displayed and remembered.
 */
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
@RequiredArgsConstructor
@Slf4j
public class TerminalPutIntoPresenter
        implements OrientPlayerPresenterOutputPort, SelectTargetPresenterOutputPort<ItemPile>, PutIntoPresenterOutputPort {

    OrientRenderer orientRenderer;
    ItemRenderer itemRenderer;
    Console console;
    AffordanceContext affordanceContext;

    @Override
    public void presentItemsPutInto(List<Item> items, Item container) {
        itemRenderer.renderItemsPutInto(items, container);
    }

    @Override
    public void presentNotThatMany(ItemPile pile, int requested) {
        itemRenderer.renderNotThatManyCarried(pile);
    }

    @Override
    public void presentNoSuchContainer(String containerTarget) {
        itemRenderer.renderNoSuchPutIntoContainer(containerTarget);
    }

    @Override
    public void presentAmbiguousContainer(String containerTarget) {
        itemRenderer.renderAmbiguousContainer(containerTarget);
    }

    @Override
    public void presentContainerGotAway(Item container) {
        itemRenderer.renderContainerGotAway(container);
    }

    @Override
    public void presentNoSuchTarget(String target) {
        itemRenderer.renderNoSuchCarriedTarget(target);
    }

    @Override
    public void presentAmbiguousTarget(String target, List<ItemPile> candidates) {
        // Decide the menu order once, here — the visible menu and the remembered offer are produced from it.
        List<ItemPile> ordered = candidates.stream()
                .sorted(Comparator.comparing((ItemPile pile) -> pile.representative().getShortDescription())
                        .thenComparing(ItemPile::idToken))
                .toList();
        itemRenderer.renderAmbiguousTarget(target, ordered);
        // Flatten identities to tokens on this driven side; tag the offer PUT_INTO so a later bare number puts
        // the chosen item into the destination — the typed container fragment travels with it from the buffer.
        affordanceContext.offer(AffordanceKind.PUT_INTO,
                ordered.stream().map(ItemPile::idToken).toList());
    }

    @Override
    public void presentTargetNoLongerAvailable(String idToken) {
        itemRenderer.renderItemNoLongerCarried(idToken);
    }

    @Override
    public void presentNoSuchOption(int ordinal) {
        itemRenderer.renderNoSuchOption(ordinal);
    }

    @Override
    public void presentPlayerNotFound(PlayerId playerId) {
        orientRenderer.renderPlayerNotFound(playerId);
    }

    @Override
    public void presentCurrentSceneNotFound(SceneId sceneId) {
        orientRenderer.renderCurrentSceneNotFound(sceneId);
    }

    @Override
    public void presentError(Exception e) {
        log.error("[PutInto] Unexpected error", e);
        console.printError("Something went wrong. Please try again.");
    }
}
