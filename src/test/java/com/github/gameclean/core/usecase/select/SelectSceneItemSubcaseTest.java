package com.github.gameclean.core.usecase.select;

import com.github.gameclean.core.model.InvalidDomainObjectError;
import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.SubcaseAlreadyPresented;
import com.github.gameclean.core.port.persistence.ItemRepositoryOperationsOutputPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Interaction tests for {@link SelectSceneItemSubcase} in isolation — the presenter and the item port are
 * mocked and the subcase is exercised directly. The guarded prologue has two kinds of exit and the tests pin
 * both: a clean single resolution <em>returns</em> the item and presents nothing; every disambiguation
 * outcome <em>presents</em> and throws {@link SubcaseAlreadyPresented}. Because the subcase owns its candidate
 * fetch, the item port is stubbed here (not in the parent's test).
 *
 * <p>A deliberate assertion of the variation/extension design: on the ambiguous branch the subcase passes the
 * matches <em>unordered</em> (repository order) — ordering the menu is the presenter's job, so this asserts
 * membership, not order.
 */
@ExtendWith(MockitoExtension.class)
class SelectSceneItemSubcaseTest {

    private static final SceneId HERE = SceneId.of("scn1");

    @Mock
    private SelectTargetPresenterOutputPort<ItemPile> presenter;
    @Mock
    private ItemRepositoryOperationsOutputPort itemOps;

    @InjectMocks
    private SelectSceneItemSubcase subcase;

    // --- playerDesignatesTarget (designation by description) ----------------------------------------

    @Test
    void returnsTheSingleItemAFragmentDesignates() {
        Item dagger = item("itmRt4Xw7Kq", "A rusty dagger.");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(dagger, item("itmLm2bQ9Zx", "A brass lantern.")));

        ItemPile resolved = subcase.playerDesignatesTarget("dagger", HERE);

        assertThat(resolved.getMembers()).containsExactly(dagger);
        verifyNoInteractions(presenter);
    }

    @Test
    void presentsNoSuchTargetAndSignalsWhenAFragmentDesignatesNothing() {
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(item("itmRt4Xw7Kq", "A rusty dagger.")));

        assertThatThrownBy(() -> subcase.playerDesignatesTarget("sword", HERE))
                .isInstanceOf(SubcaseAlreadyPresented.class);

        verify(presenter).presentNoSuchTarget("sword");
    }

    @Test
    void presentsAmbiguousTargetUnorderedAndSignalsWhenAFragmentMatchesMany() {
        Item rustyDagger = item("itmRt4Xw7Kq", "A rusty dagger.");
        Item rustyKey = item("itmKey8Pp3a", "A rusty key.");
        when(itemOps.findItemsInScene(HERE))
                .thenReturn(List.of(rustyDagger, rustyKey, item("itmLm2bQ9Zx", "A brass lantern.")));

        assertThatThrownBy(() -> subcase.playerDesignatesTarget("rusty", HERE))
                .isInstanceOf(SubcaseAlreadyPresented.class);

        ArgumentCaptor<List<ItemPile>> captor = captor();
        verify(presenter).presentAmbiguousTarget(eq("rusty"), captor.capture());
        assertThat(captor.getValue()).extracting(ItemPile::representative).containsExactlyInAnyOrder(rustyDagger, rustyKey);
    }

    @Test
    void returnsTheWholePileWhenAFragmentDesignatesACountableKind() {
        // Three coins of one countable kind are one candidate: a single match, no menu of identical lines.
        Item first = coin("itmC0inAaaa");
        Item second = coin("itmC0inBbbb");
        Item third = coin("itmC0inCccc");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(third, first, second));

        ItemPile resolved = subcase.playerDesignatesTarget("coin", HERE);

        assertThat(resolved.getMembers()).containsExactly(first, second, third);
        verifyNoInteractions(presenter);
    }

    @Test
    void offersOnePileOfACountableKindBesideAnotherMatchingItem() {
        Item coin = coin("itmC0inAaaa");
        Item otherCoin = coin("itmC0inBbbb");
        Item medal = item("itmMed4lXyz", "A copper medal.");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(coin, medal, otherCoin));

        assertThatThrownBy(() -> subcase.playerDesignatesTarget("copper", HERE))
                .isInstanceOf(SubcaseAlreadyPresented.class);

        ArgumentCaptor<List<ItemPile>> captor = captor();
        verify(presenter).presentAmbiguousTarget(eq("copper"), captor.capture());
        assertThat(captor.getValue()).extracting(ItemPile::size).containsExactlyInAnyOrder(2, 1);
    }

    @Test
    void returnsTheCountablePileAKindTokenNamesWhileAnyOfItsItemsRemains() {
        // The menu remembered the kind, not one coin: any coin of the kind still lying here answers for it.
        Item remaining = coin("itmC0inBbbb");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(remaining));

        ItemPile resolved = subcase.playerDesignatesChosenCandidate(1, List.of("kind:itm3"), HERE);

        assertThat(resolved.getMembers()).containsExactly(remaining);
        verifyNoInteractions(presenter);
    }

    @Test
    void propagatesAKindTokenNamingNoKindWithoutPresenting() {
        assertThatThrownBy(() -> subcase.playerDesignatesChosenCandidate(1, List.of("kind: "), HERE))
                .isInstanceOf(InvalidDomainObjectError.class);

        verifyNoInteractions(presenter, itemOps);
    }

    // --- playerDesignatesChosenCandidate (designation by choosing from the offer) -------------------

    @Test
    void returnsTheChosenCandidateWhenItIsStillPresent() {
        Item dagger = item("itmRt4Xw7Kq", "A rusty dagger.");
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(dagger));

        ItemPile resolved = subcase.playerDesignatesChosenCandidate(1, List.of("itmRt4Xw7Kq", "itmKey8Pp3a"), HERE);

        assertThat(resolved.getMembers()).containsExactly(dagger);
        verifyNoInteractions(presenter);
    }

    @Test
    void presentsTargetNoLongerAvailableAndSignalsWhenTheChosenCandidateHasLeft() {
        // The token was offered earlier, but the item is no longer on the ground (taken / despawned).
        when(itemOps.findItemsInScene(HERE)).thenReturn(List.of(item("itmLm2bQ9Zx", "A brass lantern.")));

        assertThatThrownBy(() -> subcase.playerDesignatesChosenCandidate(1, List.of("itmRt4Xw7Kq"), HERE))
                .isInstanceOf(SubcaseAlreadyPresented.class);

        verify(presenter).presentTargetNoLongerAvailable("itmRt4Xw7Kq");
    }

    @Test
    void throwsAPreconditionFaultWhenNothingWasOffered() {
        // With the conversation dispatcher the console resumes only an armed conversation, so an empty offer
        // reaching the subcase is a wiring fault, not a player outcome: it throws to the parent's catch-all and
        // presents nothing (presenting "no such option" would mislabel a programming error as a player mistake).
        assertThatThrownBy(() -> subcase.playerDesignatesChosenCandidate(1, List.of(), HERE))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(presenter, itemOps);   // gated before any read, and never presented
    }

    @Test
    void presentsNoSuchOptionAndSignalsWhenThePickIsOutOfRange() {
        assertThatThrownBy(() -> subcase.playerDesignatesChosenCandidate(5, List.of("itmRt4Xw7Kq", "itmKey8Pp3a"), HERE))
                .isInstanceOf(SubcaseAlreadyPresented.class);

        verify(presenter).presentNoSuchOption(5);
        verifyNoInteractions(itemOps);   // gated before any read
    }

    @Test
    void propagatesAMalformedChosenTokenWithoutPresenting() {
        // The token comes from our own remembered offer, so a malformed one is an internal fault — it reaches
        // the parent's catch-all, never a presented outcome. Gated (the concrete's requireWellFormedToken
        // reconstitutes the ItemId) before provisioning, so no read happens.
        assertThatThrownBy(() -> subcase.playerDesignatesChosenCandidate(1, List.of("not-an-item-id"), HERE))
                .isInstanceOf(InvalidDomainObjectError.class);

        verifyNoInteractions(presenter, itemOps);
    }

    // --- fixtures -----------------------------------------------------------------------------------

    private static Item item(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(SceneId.of("scn1")))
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
    private static ArgumentCaptor<List<ItemPile>> captor() {
        return ArgumentCaptor.forClass(List.class);
    }
}
