package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.combat.HitPoints;
import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.player.Player;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.Scene;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.SubcaseAlreadyPresented;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;
import com.github.gameclean.core.port.persistence.PersistenceOperationsError;
import com.github.gameclean.core.port.transaction.TransactionOperationsOutputPort;
import com.github.gameclean.core.usecase.orient.OrientPlayerResult;
import com.github.gameclean.core.usecase.orient.OrientPlayerSubcaseInputPort;
import com.github.gameclean.core.usecase.select.SelectTargetSubcaseInputPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static com.github.gameclean.core.usecase.TransactionPortStubs.runTransaction;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Interaction tests for {@link PutIntoUseCase} in isolation — every collaborator is mocked. The {@code orient}
 * subcase resolves the player and scene and the (keeping-sourced, {@code drop}'s) {@code select} subcase
 * resolves the item pile (both mocked; their own outcomes are covered by their tests); what is this use case's
 * own is the destination resolution (its none and several refusals), the quantity gate, the destination's
 * liveness re-check, and the single-writer write tail.
 *
 * <p>The interaction presents <em>once</em> on every path. {@code Item} equality is by id, so the saved items
 * are captured and their <em>location</em> asserted — the proof the put moved them into the container — and
 * only the moved items' rows are ever written, never the container's.
 */
@ExtendWith(MockitoExtension.class)
class PutIntoUseCaseTest {

    private static final SceneId HERE = SceneId.of("scn1");
    private static final PlayerId SELF = PlayerId.of("plr1");

    @Mock
    private PutIntoPresenterOutputPort presenter;
    @Mock
    private OrientPlayerSubcaseInputPort orientPlayerSubcase;
    @Mock
    private SelectTargetSubcaseInputPort<PlayerId, ItemPile> selectTargetSubcase;
    @Mock
    private ItemRepositoryOperationsOutputPort itemOps;
    @Mock
    private TransactionOperationsOutputPort txOps;

    @InjectMocks
    private PutIntoUseCase useCase;

    // --- playerPutsTargetInto (designation by description) ------------------------------------------

    @Test
    void putsTheCountedPileIntoTheContainerAndPresentsItAfterCommit() {
        // The stacking dividend made concrete: one designation of a kind, N members moved in one write tail.
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"), heldCoin("itm22"), heldCoin("itm23"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesTarget("coin", SELF)).thenReturn(coins);
        runTransaction(txOps);

        useCase.playerPutsTargetInto("coin", "chest", 3);

        // All three coin rows written — each moved inside the chest, version preserved ...
        List<Item> saved = capturedSavedItems(3);
        assertThat(saved).extracting(Item::getLocation)
                .containsExactly(new Location.Inside(chest.getId()), new Location.Inside(chest.getId()),
                        new Location.Inside(chest.getId()));
        assertThat(saved).extracting(Item::getId)
                .containsExactly(ItemId.of("itm21"), ItemId.of("itm22"), ItemId.of("itm23"));
        assertThat(saved.get(0).getVersion()).isEqualTo(1);
        // ... and the success, naming the container they went into, is presented after the block.
        verify(presenter).presentItemsPutInto(saved, chest);
        verify(presenter, never()).presentContainerGotAway(any());
    }

    @Test
    void putsOneWhenTheDesignationTypedNoQuantity() {
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"), heldCoin("itm22"), heldCoin("itm23"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesTarget("coin", SELF)).thenReturn(coins);
        runTransaction(txOps);

        useCase.playerPutsTargetInto("coin", "chest", 1);

        List<Item> saved = capturedSavedItems(1);
        assertThat(saved.get(0).getId()).isEqualTo(ItemId.of("itm21"));
        assertThat(saved.get(0).getLocation()).isEqualTo(new Location.Inside(chest.getId()));
        verify(presenter).presentItemsPutInto(saved, chest);
    }

    @Test
    void putsIntoAnAnchoredContainerBecauseTheContainerIsNeverTheAnchoredGate() {
        // The load-bearing semantic shared with take-from: a chest IS anchored (the container polarity
        // default) and is exactly what one puts into. No anchored checkpoint exists in this use case.
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        assertThat(chest.isAnchored()).isTrue();
        ItemPile ring = pileOf(heldItem("itm9", "A tarnished silver ring."));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesTarget("ring", SELF)).thenReturn(ring);
        runTransaction(txOps);

        useCase.playerPutsTargetInto("ring", "chest", 1);

        verify(presenter).presentItemsPutInto(any(), any());
    }

    @Test
    void refusesWhenTheKeepingHoldsFewerThanAskedAndWritesNothing() {
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"), heldCoin("itm22"), heldCoin("itm23"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesTarget("coin", SELF)).thenReturn(coins);

        useCase.playerPutsTargetInto("coin", "chest", 5);

        verify(presenter).presentNotThatMany(coins, 5);
        verify(presenter, never()).presentItemsPutInto(any(), any());
        verify(itemOps, never()).saveItem(any());
        verifyNoInteractions(txOps);
    }

    @Test
    void presentsNoSuchContainerWhenNothingOnTheGroundMatchesTheFragment() {
        orientedAtScn1();
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(container("itm5", "The corpse of a hooded wanderer.")));

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verify(presenter).presentNoSuchContainer("chest");
        verifyNoInteractions(selectTargetSubcase, txOps);
        verify(itemOps, never()).saveItem(any());
    }

    @Test
    void presentsNoSuchContainerWhenWhatTheFragmentDesignatesCannotHoldThings() {
        orientedAtScn1();
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(groundItem("itm1", "A rusty dagger.")));

        useCase.playerPutsTargetInto("coin", "dagger", 1);

        verify(presenter).presentNoSuchContainer("dagger");
        verifyNoInteractions(selectTargetSubcase, txOps);
    }

    @Test
    void presentsAmbiguousContainerWhenTheFragmentDesignatesSeveral() {
        // The inversion of take-from: a destination must be one thing, so 'chest' over two chests is a
        // refusal to be more precise — the item is never even looked at.
        orientedAtScn1();
        Item oak = container("itm7", "An oak chest.");
        Item iron = container("itm8", "An iron chest.");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(oak, iron));

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verify(presenter).presentAmbiguousContainer("chest");
        verifyNoInteractions(selectTargetSubcase, txOps);
        verify(itemOps, never()).saveItem(any());
    }

    @Test
    void presentsContainerGotAwayWhenAnotherActorLiftedTheDestinationBeforeTheWrite() {
        // The contested read behind the single-writer write: the destination resolved, then the second live
        // read (the write tail's liveness checkpoint) finds it gone — refused by name, nothing written.
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest)).thenReturn(List.of());
        when(selectTargetSubcase.playerDesignatesTarget("coin", SELF)).thenReturn(coins);

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verify(presenter).presentContainerGotAway(chest);
        verify(presenter, never()).presentItemsPutInto(any(), any());
        verify(itemOps, never()).saveItem(any());
        verifyNoInteractions(txOps);
    }

    @Test
    void presentsOnlyTheErrorWhenTheWriteFailsInsideTheTransaction() {
        // Single-writer shape (drop's, not take's): a plain overload, the fault rides to the catch-all —
        // there is no lock-loss stripe to present.
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesTarget("coin", SELF)).thenReturn(coins);
        PersistenceOperationsError boom = new PersistenceOperationsError("database unavailable");
        doThrow(boom).when(itemOps).saveItem(any());
        runTransaction(txOps);

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verify(presenter).presentError(boom);
        verify(presenter, never()).presentItemsPutInto(any(), any());
    }

    // --- playerPutsChosenCandidate (designation by choosing from the offer) -------------------------

    @Test
    void putsTheChosenCandidateReResolvingTheDestinationFromTheEchoedFragment() {
        orientedAtScn1();
        Item chest = container("itm7", "An oak chest.");
        ItemPile coins = pileOf(heldCoin("itm21"), heldCoin("itm22"));
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(chest));
        when(selectTargetSubcase.playerDesignatesChosenCandidate(2, List.of("kind:itm3", "itmAAA"), SELF))
                .thenReturn(coins);
        runTransaction(txOps);

        useCase.playerPutsChosenCandidate(2, List.of("kind:itm3", "itmAAA"), 2, "chest");

        List<Item> saved = capturedSavedItems(2);
        assertThat(saved).allSatisfy(item ->
                assertThat(item.getLocation()).isEqualTo(new Location.Inside(chest.getId())));
        verify(presenter).presentItemsPutInto(saved, chest);
    }

    @Test
    void presentsNoSuchContainerWhenTheDestinationIsGoneByThePick() {
        // The fragment is echoed back and re-run against live state: the destination went away while the
        // menu was armed — the very same refusal as the direct path, decided again.
        orientedAtScn1();
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of());

        useCase.playerPutsChosenCandidate(1, List.of("kind:itm3"), 1, "chest");

        verify(presenter).presentNoSuchContainer("chest");
        verifyNoInteractions(selectTargetSubcase, txOps);
    }

    @Test
    void presentsAmbiguousContainerWhenTheDestinationGrewAmbiguousByThePick() {
        orientedAtScn1();
        when(itemOps.findItemsInScene(HERE))
                .thenReturn(List.of(container("itm7", "An oak chest."), container("itm8", "An iron chest.")));

        useCase.playerPutsChosenCandidate(1, List.of("kind:itm3"), 1, "chest");

        verify(presenter).presentAmbiguousContainer("chest");
        verifyNoInteractions(selectTargetSubcase, txOps);
    }

    // --- shared paths -------------------------------------------------------------------------------

    @Test
    void presentsNothingWhenTheOrientSubcaseHasAlreadyPresented() {
        when(orientPlayerSubcase.playerGetsBearings()).thenThrow(new SubcaseAlreadyPresented());

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verifyNoInteractions(presenter, selectTargetSubcase, itemOps, txOps);
    }

    @Test
    void presentsNothingWhenTheSelectSubcaseHasAlreadyPresented() {
        orientedAtScn1();
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(container("itm7", "An oak chest.")));
        when(selectTargetSubcase.playerDesignatesTarget(any(), any())).thenThrow(new SubcaseAlreadyPresented());

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verifyNoInteractions(presenter, txOps);
        verify(itemOps, never()).saveItem(any());
    }

    @Test
    void routesAnUnexpectedFailureToTheCatchAll() {
        orientedAtScn1();
        PersistenceOperationsError boom = new PersistenceOperationsError("database unavailable");
        when(itemOps.findItemsInScene(HERE)).thenThrow(boom);

        useCase.playerPutsTargetInto("coin", "chest", 1);

        verify(presenter).presentError(boom);
        verify(itemOps, never()).saveItem(any());
    }

    // --- fixtures -----------------------------------------------------------------------------------

    private void orientedAtScn1() {
        Player player = Player.builder().id(SELF).currentScene(HERE)
                .hitPoints(HitPoints.full(30)).version(1).build();
        when(orientPlayerSubcase.playerGetsBearings()).thenReturn(new OrientPlayerResult(player, scn1()));
    }

    private List<Item> capturedSavedItems(int count) {
        ArgumentCaptor<Item> saved = ArgumentCaptor.forClass(Item.class);
        verify(itemOps, times(count)).saveItem(saved.capture());
        return saved.getAllValues();
    }

    /** A container on the ground here — anchored, as the container polarity default makes chests and corpses. */
    private static Item container(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription(shortDescription)
                .fullDescription("A longer description of the container.")
                .container(true)
                .anchored(true)
                .version(1)
                .build();
    }

    private static Item groundItem(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription(shortDescription)
                .fullDescription("A longer description of the item.")
                .version(1)
                .build();
    }

    private static Item heldCoin(String id) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.HeldBy(SELF))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin.")
                .kindRef("itm3")
                .countable(true)
                .version(1)
                .build();
    }

    private static Item heldItem(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.HeldBy(SELF))
                .shortDescription(shortDescription)
                .fullDescription("A longer description of the item.")
                .version(1)
                .build();
    }

    private static Scene scn1() {
        return Scene.builder()
                .id(HERE)
                .name("Old Gate")
                .shortDescription("A weathered archway.")
                .fullDescription("The gate's iron hinges have long since rusted shut.")
                .exits(List.of())
                .build();
    }

    private static ItemPile pileOf(Item... items) {
        return ItemPile.pilesOf(List.of(items)).get(0);
    }
}
