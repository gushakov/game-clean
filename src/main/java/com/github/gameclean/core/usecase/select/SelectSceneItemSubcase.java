package com.github.gameclean.core.usecase.select;

import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;

import java.util.List;

/**
 * Resolves which item on the <b>ground</b> the player means among the candidates in their current scene —
 * the scene-sourced concrete of the {@code select} Template Method, used by {@code examine} and {@code take}.
 * Framework-free, constructed by the composition root and handed the <em>same presenter instance</em> as the
 * parent it serves.
 *
 * <p>The whole dialogue skeleton lives on {@link AbstractSelectTargetSubcase}; this concrete binds the two
 * type-specific facts — its provenance (the items lying in the given scene, through the port it holds; the
 * subcase owns its provisioning, so a parent passes only the {@link SceneId} coordinate) and its candidate
 * type's token shape. The candidates are {@link ItemPile}s: the coins of one countable kind are one candidate,
 * so naming them never asks the player to choose between identical lines.
 */
public class SelectSceneItemSubcase extends AbstractSelectTargetSubcase<SceneId, ItemPile> {

    private final ItemRepositoryOperationsOutputPort itemOps;

    public SelectSceneItemSubcase(SelectTargetPresenterOutputPort<ItemPile> presenter,
                                  ItemRepositoryOperationsOutputPort itemOps) {
        super(presenter);
        this.itemOps = itemOps;
    }

    @Override
    protected List<ItemPile> provisionCandidates(SceneId sceneId) {
        return ItemPile.pilesOf(itemOps.findItemsInScene(sceneId));
    }

    @Override
    protected void requireWellFormedToken(String idToken) {
        ItemPile.requireWellFormedToken(idToken);
    }
}
