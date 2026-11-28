package com.github.gameclean.core.model.item;

import com.github.gameclean.core.model.InvalidDomainObjectError;
import com.github.gameclean.core.model.scene.SceneId;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNoException;

/**
 * Unit tests for {@link ItemPile}: how items group into piles (countable by kind, everything else alone), which
 * members a pick hands over, how a pile is designated, and the token grammar its select concretes gate on.
 */
class ItemPileTest {

    private static final SceneId HERE = SceneId.of("scn1");

    @Test
    void groups_countable_items_by_kind_and_leaves_every_other_item_alone() {
        Item copperA = countable("itmC0inBbbb", "itm3", "A copper coin.");
        Item dagger = plain("itmRt4Xw7Kq", "A rusty dagger.");
        Item silver = countable("itmS1lvAaaa", "itm4", "A silver coin.");
        Item copperB = countable("itmC0inAaaa", "itm3", "A copper coin.");
        Item otherDagger = plain("itmRt4Xw7Kr", "A rusty dagger.");

        List<ItemPile> piles = ItemPile.pilesOf(List.of(copperA, dagger, silver, copperB, otherDagger));

        // Piles in order of first appearance; members by id. Two identical non-countable daggers stay apart.
        assertThat(piles).extracting(ItemPile::getMembers).containsExactly(
                List.of(copperB, copperA), List.of(dagger), List.of(silver), List.of(otherDagger));
        assertThat(piles).extracting(ItemPile::size).containsExactly(2, 1, 1, 1);
    }

    @Test
    void groups_nothing_into_no_piles() {
        assertThat(ItemPile.pilesOf(List.of())).isEmpty();
    }

    @Test
    void pick_hands_over_the_first_members_by_id() {
        Item a = countable("itmC0inAaaa", "itm3", "A copper coin.");
        Item b = countable("itmC0inBbbb", "itm3", "A copper coin.");
        Item c = countable("itmC0inCccc", "itm3", "A copper coin.");
        ItemPile pile = ItemPile.pilesOf(List.of(c, a, b)).get(0);

        assertThat(pile.pick(1)).containsExactly(a);
        assertThat(pile.pick(2)).containsExactly(a, b);
        assertThat(pile.pick(3)).containsExactly(a, b, c);
        assertThat(pile.representative()).isEqualTo(a);
    }

    @Test
    void pick_of_a_count_the_pile_does_not_hold_is_a_caller_error() {
        ItemPile pile = ItemPile.pilesOf(List.of(countable("itmC0inAaaa", "itm3", "A copper coin."))).get(0);

        assertThatIllegalArgumentException().isThrownBy(() -> pile.pick(0));
        assertThatIllegalArgumentException().isThrownBy(() -> pile.pick(2));
    }

    @Test
    void a_countable_pile_is_identified_by_its_kind_and_any_other_pile_by_its_item() {
        ItemPile coins = ItemPile.pilesOf(List.of(
                countable("itmC0inAaaa", "itm3", "A copper coin."),
                countable("itmC0inBbbb", "itm3", "A copper coin."))).get(0);
        ItemPile dagger = ItemPile.pilesOf(List.of(plain("itmRt4Xw7Kq", "A rusty dagger."))).get(0);

        assertThat(coins.idToken()).isEqualTo("kind:itm3");
        assertThat(coins.hasIdToken("kind:itm3")).isTrue();
        assertThat(coins.hasIdToken("itmC0inAaaa")).isFalse();
        assertThat(coins.isCountable()).isTrue();

        assertThat(dagger.idToken()).isEqualTo("itmRt4Xw7Kq");
        assertThat(dagger.hasIdToken("itmRt4Xw7Kq")).isTrue();
        assertThat(dagger.isCountable()).isFalse();
    }

    @Test
    void a_single_countable_item_is_still_identified_by_its_kind() {
        ItemPile lastCoin = ItemPile.pilesOf(List.of(countable("itmC0inAaaa", "itm3", "A copper coin."))).get(0);

        assertThat(lastCoin.idToken()).isEqualTo("kind:itm3");
    }

    @Test
    void matches_the_short_description_its_members_share() {
        ItemPile coins = ItemPile.pilesOf(List.of(countable("itmC0inAaaa", "itm3", "A copper coin."))).get(0);

        assertThat(coins.matches(" COPPER ")).isTrue();
        assertThat(coins.matches("silver")).isFalse();
    }

    @Test
    void token_gate_accepts_a_kind_token_and_an_item_id() {
        assertThatNoException().isThrownBy(() -> ItemPile.requireWellFormedToken("kind:itm3"));
        assertThatNoException().isThrownBy(() -> ItemPile.requireWellFormedToken("itmRt4Xw7Kq"));
        // An authored handle is itself a well-formed item id — which is why a kind token needs its prefix.
        assertThatNoException().isThrownBy(() -> ItemPile.requireWellFormedToken("itm3"));
    }

    @Test
    void token_gate_rejects_a_kind_token_without_a_kind_and_a_malformed_item_id() {
        assertThatExceptionOfType(InvalidDomainObjectError.class)
                .isThrownBy(() -> ItemPile.requireWellFormedToken("kind:"));
        assertThatExceptionOfType(InvalidDomainObjectError.class)
                .isThrownBy(() -> ItemPile.requireWellFormedToken("kind:  "));
        assertThatExceptionOfType(InvalidDomainObjectError.class)
                .isThrownBy(() -> ItemPile.requireWellFormedToken("not-an-item-id"));
    }

    // --- fixtures -----------------------------------------------------------------------------------

    private static Item countable(String id, String kind, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription(shortDescription)
                .fullDescription("A single coin.")
                .kindRef(kind)
                .countable(true)
                .build();
    }

    private static Item plain(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription(shortDescription)
                .fullDescription("A plain iron dagger.")
                .kindRef("itm1")
                .build();
    }
}
