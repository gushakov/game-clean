package com.github.gameclean.core.usecase.inventory;

import com.github.gameclean.core.model.combat.HitPoints;
import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.player.Player;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.Scene;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.SubcaseAlreadyPresented;
import com.github.gameclean.core.port.concurrency.OptimisticLockingError;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;
import com.github.gameclean.core.port.persistence.PersistenceOperationsError;
import com.github.gameclean.core.port.transaction.TransactionOperationsOutputPort;
import com.github.gameclean.core.usecase.orient.OrientPlayerResult;
import com.github.gameclean.core.usecase.orient.OrientPlayerSubcaseInputPort;
import com.github.gameclean.core.usecase.select.SelectTargetSubcaseInputPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static com.github.gameclean.core.usecase.TransactionPortStubs.runLockAwareTransactionWithResult;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/**
 * Interaction tests for {@link TakeUseCase} in isolation — every collaborator is mocked. The use case is pure
 * orchestration: the {@code orient} subcase resolves the player and scene, the {@code select} subcase resolves
 * the item (both mocked here; their own outcomes are covered by their tests), and the use case mutates and
 * persists. The transaction port is stubbed via the result-returning lock-aware helper, which mirrors the
 * adapter: the action's result on a commit, the supplied loss value on a lost race, any other error propagated.
 *
 * <p>The interaction presents <em>once</em> on every path, and always after the transaction block: a subcase
 * signals {@link SubcaseAlreadyPresented} (then nothing more happens here); the happy path presents the taken
 * item once the block has returned; a lost optimistic-lock race presents "got away"; anything unhandled —
 * including a write that fails inside the block — routes to {@code presentError} with no success presented. Note {@code Item} equality is by
 * id, so the saved item is captured and its <em>location</em> asserted — the proof the take actually moved it.
 */
@ExtendWith(MockitoExtension.class)
class TakeUseCaseTest {

    private static final SceneId HERE = SceneId.of("scn1");

    @Mock
    private TakePresenterOutputPort presenter;
    @Mock
    private OrientPlayerSubcaseInputPort orientPlayerSubcase;
    @Mock
    private SelectTargetSubcaseInputPort<SceneId, ItemPile> selectTargetSubcase;
    @Mock
    private ItemRepositoryOperationsOutputPort itemOps;
    @Mock
    private TransactionOperationsOutputPort txOps;

    @InjectMocks
    private TakeUseCase useCase;

    @Test
    void takesTheItemDesignatedByDescriptionAndPresentsItAfterCommit() {
        orientedAtScn1();
        Item dagger = groundItem("itm1", "A rusty dagger.");
        when(selectTargetSubcase.playerDesignatesTarget("dagger", HERE)).thenReturn(pileOf(dagger));
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("dagger", 1);

        // The item is saved into the player's keeping (location moved, identity and version preserved)...
        Item saved = capturedSavedItem();
        assertThat(saved.getId()).isEqualTo(ItemId.of("itm1"));
        assertThat(saved.getLocation()).isEqualTo(new Location.HeldBy(PlayerId.of("plr1")));
        // ...and the taken item is presented only once the write has been made, never ahead of it.
        InOrder writeThenPresent = inOrder(itemOps, presenter);
        writeThenPresent.verify(itemOps).saveItem(saved);
        writeThenPresent.verify(presenter).presentItemsTaken(List.of(saved));
        verify(presenter, never()).presentItemGotAway(any());
    }

    @Test
    void takesOneItemOfACountablePileTheFirstById() {
        orientedAtScn1();
        Item firstCoin = groundCoin("itmC0inAaaa");
        Item secondCoin = groundCoin("itmC0inBbbb");
        Item thirdCoin = groundCoin("itmC0inCccc");
        when(selectTargetSubcase.playerDesignatesTarget("coin", HERE))
                .thenReturn(ItemPile.pilesOf(List.of(thirdCoin, firstCoin, secondCoin)).get(0));
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("coin", 1);

        // One coin is taken — the first by id — and only that one is written.
        Item saved = capturedSavedItem();
        assertThat(saved.getId()).isEqualTo(firstCoin.getId());
        assertThat(saved.getLocation()).isEqualTo(new Location.HeldBy(PlayerId.of("plr1")));
        verify(presenter).presentItemsTaken(List.of(saved));
    }

    @Test
    void takesTheChosenCandidateAndPresentsItAfterCommit() {
        orientedAtScn1();
        Item dagger = groundItem("itm1", "A rusty dagger.");
        when(selectTargetSubcase.playerDesignatesChosenCandidate(2, List.of("itm0", "itm1"), HERE))
                .thenReturn(pileOf(dagger));
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesChosenCandidate(2, List.of("itm0", "itm1"), 1);

        Item saved = capturedSavedItem();
        assertThat(saved.getLocation()).isEqualTo(new Location.HeldBy(PlayerId.of("plr1")));
        verify(presenter).presentItemsTaken(List.of(saved));
    }

    @Test
    void presentsItemGotAwayWhenTheVersionedWriteLosesTheRace() {
        orientedAtScn1();
        Item dagger = groundItem("itm1", "A rusty dagger.");
        when(selectTargetSubcase.playerDesignatesTarget("dagger", HERE)).thenReturn(pileOf(dagger));
        // The item was present when selected, but another actor's take committed first.
        doThrow(new OptimisticLockingError("stale version")).when(itemOps).saveItem(any());
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("dagger", 1);

        verify(presenter).presentItemGotAway(ItemId.of("itm1"));
        verify(presenter, never()).presentItemsTaken(any());
        verify(presenter, never()).presentError(any());
    }

    @Test
    void presentsOnlyTheErrorWhenTheWriteFailsInsideTheTransaction() {
        orientedAtScn1();
        Item dagger = groundItem("itm1", "A rusty dagger.");
        when(selectTargetSubcase.playerDesignatesTarget("dagger", HERE)).thenReturn(pileOf(dagger));
        PersistenceOperationsError boom = new PersistenceOperationsError("database unavailable");
        doThrow(boom).when(itemOps).saveItem(any());
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("dagger", 1);

        // A fault is not a lost race: it unwinds past the statements after the block, so nothing that
        // follows the transaction runs on a rollback — neither the success nor the "got away" stripe.
        verify(presenter).presentError(boom);
        verify(presenter, never()).presentItemsTaken(any());
        verify(presenter, never()).presentItemGotAway(any());
    }

    @Test
    void refusesToTakeAnAnchoredItemAndWritesNothing() {
        orientedAtScn1();
        Item chest = Item.builder()
                .id(ItemId.of("itm6"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A barnacled sea chest.")
                .fullDescription("A longer description of the chest.")
                .container(true)
                .anchored(true)
                .version(1)
                .build();
        when(selectTargetSubcase.playerDesignatesTarget("chest", HERE)).thenReturn(pileOf(chest));

        useCase.playerTakesTarget("chest", 1);

        // A business refusal decided on the domain fact, before any write or transaction opens.
        verify(presenter).presentItemAnchored(chest);
        verify(presenter, never()).presentItemsTaken(any());
        verifyNoInteractions(itemOps, txOps);
    }

    // --- quantity --------------------------------------------------------------------------------------

    @Test
    void takesTheRequestedNumberOfACountablePileTheFirstByIdInOneBlock() {
        orientedAtScn1();
        Item firstCoin = groundCoin("itmC0inAaaa");
        Item secondCoin = groundCoin("itmC0inBbbb");
        Item thirdCoin = groundCoin("itmC0inCccc");
        when(selectTargetSubcase.playerDesignatesTarget("coin", HERE))
                .thenReturn(ItemPile.pilesOf(List.of(thirdCoin, firstCoin, secondCoin)).get(0));
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("coin", 2);

        // The first two by id are written, both into the player's keeping, and presented together.
        List<Item> saved = capturedSavedItems(2);
        assertThat(saved).extracting(Item::getId).containsExactly(firstCoin.getId(), secondCoin.getId());
        assertThat(saved).extracting(Item::getLocation).containsOnly(new Location.HeldBy(PlayerId.of("plr1")));
        verify(presenter).presentItemsTaken(saved);
    }

    @Test
    void takesTheRequestedNumberThroughTheChosenCandidate() {
        orientedAtScn1();
        Item firstCoin = groundCoin("itmC0inAaaa");
        Item secondCoin = groundCoin("itmC0inBbbb");
        Item thirdCoin = groundCoin("itmC0inCccc");
        when(selectTargetSubcase.playerDesignatesChosenCandidate(1, List.of("kind:itm3", "itm1"), HERE))
                .thenReturn(ItemPile.pilesOf(List.of(firstCoin, secondCoin, thirdCoin)).get(0));
        runLockAwareTransactionWithResult(txOps);

        // The quantity typed with the designation is relayed with the pick.
        useCase.playerTakesChosenCandidate(1, List.of("kind:itm3", "itm1"), 3);

        List<Item> saved = capturedSavedItems(3);
        verify(presenter).presentItemsTaken(saved);
    }

    @Test
    void refusesWhenThePileHoldsFewerThanRequestedAndWritesNothing() {
        orientedAtScn1();
        ItemPile coins = ItemPile.pilesOf(List.of(groundCoin("itmC0inAaaa"), groundCoin("itmC0inBbbb"))).get(0);
        when(selectTargetSubcase.playerDesignatesTarget("coin", HERE)).thenReturn(coins);

        useCase.playerTakesTarget("coin", 5);

        // No take-what-is-there: refused with the count, before any transaction opens.
        verify(presenter).presentNotThatMany(coins, 5);
        verify(presenter, never()).presentItemsTaken(any());
        verifyNoInteractions(itemOps, txOps);
    }

    @Test
    void refusesTakingSeveralOfANonCountableThingAPileOfOne() {
        orientedAtScn1();
        ItemPile dagger = pileOf(groundItem("itm1", "A rusty dagger."));
        when(selectTargetSubcase.playerDesignatesTarget("dagger", HERE)).thenReturn(dagger);

        useCase.playerTakesTarget("dagger", 2);

        verify(presenter).presentNotThatMany(dagger, 2);
        verifyNoInteractions(itemOps, txOps);
    }

    @Test
    void refusesAnAnchoredThingBeforeCountingIt() {
        orientedAtScn1();
        Item chest = Item.builder()
                .id(ItemId.of("itm6"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A barnacled sea chest.")
                .fullDescription("A longer description of the chest.")
                .container(true)
                .anchored(true)
                .version(1)
                .build();
        when(selectTargetSubcase.playerDesignatesTarget("chest", HERE)).thenReturn(pileOf(chest));

        useCase.playerTakesTarget("chest", 2);

        // An anchored thing cannot be taken even once, so that is the refusal, not the count.
        verify(presenter).presentItemAnchored(chest);
        verify(presenter, never()).presentNotThatMany(any(), anyInt());
        verifyNoInteractions(itemOps, txOps);
    }

    @Test
    void presentsItemGotAwayWhenAnyOfSeveralVersionedWritesLosesTheRace() {
        orientedAtScn1();
        Item firstCoin = groundCoin("itmC0inAaaa");
        Item secondCoin = groundCoin("itmC0inBbbb");
        when(selectTargetSubcase.playerDesignatesTarget("coin", HERE))
                .thenReturn(ItemPile.pilesOf(List.of(firstCoin, secondCoin)).get(0));
        // The first save goes through; the second coin was taken by another actor meanwhile.
        doNothing().doThrow(new OptimisticLockingError("stale version")).when(itemOps).saveItem(any());
        runLockAwareTransactionWithResult(txOps);

        useCase.playerTakesTarget("coin", 2);

        // All or nothing: the whole block rolled back, so the take is presented as lost, never as partial.
        verify(presenter).presentItemGotAway(firstCoin.getId());
        verify(presenter, never()).presentItemsTaken(any());
        verify(presenter, never()).presentError(any());
    }

    @Test
    void routesANonPositiveQuantityToTheCatchAllWithoutWriting() {
        orientedAtScn1();
        when(selectTargetSubcase.playerDesignatesTarget("coin", HERE))
                .thenReturn(pileOf(groundCoin("itmC0inAaaa")));

        useCase.playerTakesTarget("coin", 0);

        // The driving adapter never sends one: the pile's own precondition fires, a fault, not a player outcome.
        verify(presenter).presentError(any(IllegalArgumentException.class));
        verify(presenter, never()).presentNotThatMany(any(), anyInt());
        verifyNoInteractions(itemOps, txOps);
    }

    @Test
    void presentsNothingWhenTheOrientSubcaseHasAlreadyPresented() {
        when(orientPlayerSubcase.playerGetsBearings()).thenThrow(new SubcaseAlreadyPresented());

        useCase.playerTakesTarget("dagger", 1);

        verifyNoInteractions(presenter, selectTargetSubcase, itemOps, txOps);
    }

    @Test
    void presentsNothingWhenTheSelectSubcaseHasAlreadyPresented() {
        orientedAtScn1();
        when(selectTargetSubcase.playerDesignatesTarget(any(), any())).thenThrow(new SubcaseAlreadyPresented());

        useCase.playerTakesTarget("rusty", 1);

        verifyNoInteractions(presenter, itemOps, txOps);
    }

    @Test
    void routesAnUnexpectedFailureToTheCatchAll() {
        orientedAtScn1();
        PersistenceOperationsError boom = new PersistenceOperationsError("database unavailable");
        when(selectTargetSubcase.playerDesignatesTarget("dagger", HERE)).thenThrow(boom);

        useCase.playerTakesTarget("dagger", 1);

        verify(presenter).presentError(boom);
        verify(presenter, never()).presentItemsTaken(any());
        verify(itemOps, never()).saveItem(any());
    }

    // --- fixtures -----------------------------------------------------------------------------------

    private void orientedAtScn1() {
        Player player = Player.builder().id(PlayerId.of("plr1")).currentScene(HERE)
                .hitPoints(HitPoints.full(30)).version(1).build();
        when(orientPlayerSubcase.playerGetsBearings()).thenReturn(new OrientPlayerResult(player, scn1()));
    }

    private Item capturedSavedItem() {
        ArgumentCaptor<Item> saved = ArgumentCaptor.forClass(Item.class);
        verify(itemOps).saveItem(saved.capture());
        return saved.getValue();
    }

    private List<Item> capturedSavedItems(int count) {
        ArgumentCaptor<Item> saved = ArgumentCaptor.forClass(Item.class);
        verify(itemOps, times(count)).saveItem(saved.capture());
        return saved.getAllValues();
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

    private static Item groundCoin(String id) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin.")
                .kindRef("itm3")
                .countable(true)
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

    private static ItemPile pileOf(Item item) {
        return ItemPile.pilesOf(List.of(item)).get(0);
    }
}
