package com.github.gameclean.core.usecase.explore;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.npc.Npc;
import com.github.gameclean.core.model.npc.NpcId;
import com.github.gameclean.core.model.combat.HitPoints;
import com.github.gameclean.core.model.dice.Chance;
import com.github.gameclean.core.model.player.Player;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.Scene;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.SubcaseAlreadyPresented;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;
import com.github.gameclean.core.port.persistence.NpcRepositoryOperationsOutputPort;
import com.github.gameclean.core.port.persistence.PersistenceOperationsError;
import com.github.gameclean.core.usecase.orient.OrientPlayerResult;
import com.github.gameclean.core.usecase.orient.OrientPlayerSubcaseInputPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Interaction tests for {@link LookUseCase} in isolation. {@code look}'s own surface is now thin: it drives
 * the {@link OrientPlayerSubcaseInputPort orient subcase}, fetches the items lying in the resolved scene, and
 * presents the scene with them. So the subcase and the item port are mocked and the three paths through the
 * use case are pinned — the subcase returns (fetch items, present the scene), the subcase has already
 * presented and signals {@link SubcaseAlreadyPresented} (no-op), or the subcase fails unexpectedly (route to
 * the catch-all). The not-found outcomes themselves are the subcase's responsibility and are covered by
 * {@code OrientPlayerSubcaseTest}.
 */
@ExtendWith(MockitoExtension.class)
class LookUseCaseTest {

    @Mock
    private LookPresenterOutputPort presenter;
    @Mock
    private OrientPlayerSubcaseInputPort orientPlayerSubcase;
    @Mock
    private ItemRepositoryOperationsOutputPort itemOps;
    @Mock
    private NpcRepositoryOperationsOutputPort npcOps;

    @InjectMocks
    private LookUseCase useCase;

    @Test
    void presentsThePlayersCurrentSceneWithItemsAndNpcs() {
        Scene oldGate = scene("scn1");
        List<Item> itemsOnGround = List.of(item("itm1", "scn1", "A rusty dagger."));
        List<Npc> npcsPresent = List.of(npc("npc1", "scn1"));
        when(orientPlayerSubcase.playerGetsBearings())
                .thenReturn(new OrientPlayerResult(player("plr1", "scn1"), oldGate));
        when(itemOps.findItemsInScene(SceneId.of("scn1"))).thenReturn(itemsOnGround);
        when(npcOps.findNpcsInScene(SceneId.of("scn1"))).thenReturn(npcsPresent);

        useCase.playerLooksAround();

        verify(presenter).presentScene(oldGate, ItemPile.pilesOf(itemsOnGround), npcsPresent);
        verifyNoMoreInteractions(presenter);
    }

    @Test
    void presentsTheCoinsOfACountableKindAsOnePile() {
        Scene oldGate = scene("scn1");
        Item firstCoin = coin("itmC0inAaaa");
        Item secondCoin = coin("itmC0inBbbb");
        Item dagger = item("itm1", "scn1", "A rusty dagger.");
        when(orientPlayerSubcase.playerGetsBearings())
                .thenReturn(new OrientPlayerResult(player("plr1", "scn1"), oldGate));
        when(itemOps.findItemsInScene(SceneId.of("scn1"))).thenReturn(List.of(firstCoin, dagger, secondCoin));
        when(npcOps.findNpcsInScene(SceneId.of("scn1"))).thenReturn(List.of());

        useCase.playerLooksAround();

        ArgumentCaptor<List<ItemPile>> piles = pilesCaptor();
        verify(presenter).presentScene(eq(oldGate), piles.capture(), eq(List.of()));
        assertThat(piles.getValue()).extracting(ItemPile::getMembers)
                .containsExactly(List.of(firstCoin, secondCoin), List.of(dagger));
    }

    @Test
    void presentsNothingWhenTheSubcaseHasAlreadyPresented() {
        when(orientPlayerSubcase.playerGetsBearings()).thenThrow(new SubcaseAlreadyPresented());

        useCase.playerLooksAround();

        verifyNoInteractions(presenter, itemOps, npcOps);
    }

    @Test
    void routesAnUnexpectedSubcaseFailureToTheCatchAll() {
        PersistenceOperationsError boom = new PersistenceOperationsError("database unavailable");
        when(orientPlayerSubcase.playerGetsBearings()).thenThrow(boom);

        useCase.playerLooksAround();

        verify(presenter).presentError(boom);
        verify(presenter, never()).presentScene(any(), any(), any());
    }

    // --- fixtures -----------------------------------------------------------------------------------

    private static Player player(String id, String currentScene) {
        return Player.builder().id(PlayerId.of(id)).currentScene(SceneId.of(currentScene))
                .hitPoints(HitPoints.full(30)).version(1).build();
    }

    private static Scene scene(String id) {
        return Scene.builder()
                .id(SceneId.of(id))
                .name("Old Gate")
                .shortDescription("A weathered archway.")
                .fullDescription("The gate's iron hinges have long since rusted shut.")
                .exits(List.of())
                .build();
    }

    private static Item item(String id, String scene, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(SceneId.of(scene)))
                .shortDescription(shortDescription)
                .fullDescription("A longer description of the item.")
                .build();
    }

    private static Item coin(String id) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(SceneId.of("scn1")))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin.")
                .kindRef("itm3")
                .countable(true)
                .build();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<ItemPile>> pilesCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    private static Npc npc(String id, String scene) {
        return Npc.builder()
                .id(NpcId.of(id))
                .currentScene(SceneId.of(scene))
                .shortDescription("A hooded wanderer.")
                .fullDescription("A cloaked figure.")
                .moveChance(new Chance(1, 4))
                .attackChance(new Chance(1, 3))
                .hitPoints(HitPoints.full(10))
                .hostile(false)
                .build();
    }
}
