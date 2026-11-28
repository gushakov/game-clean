package com.github.gameclean.infrastructure.persistence.item;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.Location;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.SceneId;
import com.github.gameclean.core.port.concurrency.OptimisticLockingError;
import com.github.gameclean.infrastructure.AbstractPostgresIT;
import com.github.gameclean.infrastructure.persistence.common.ItemLocationKind;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.*;

/**
 * Persistence round-trip for the {@code Item} aggregate against the real, running Dockerized Postgres
 * ({@code @AutoConfigureTestDatabase(replace = NONE)}). Flyway migrates the schema at context startup (through
 * V6, which gives item its {@code (location_kind, location_ref)} pair — now backing the embedded
 * {@code LocationDbEntity} — and {@code @Version} column); the {@code @DataJdbcTest} slice rolls each test back.
 *
 * <p>It exercises what {@code take}, {@code drop} and the coin-payment of {@code buy} need end to end: a ground
 * item inserts and is found by its scene; taking it moves it off the ground (a {@code GROUND}→{@code HELD}
 * location change) and updates in place; a held item is found in its holder's keeping and dropping it returns
 * it to the ground; {@code deleteItem} removes a paid coin's row outright; and the optimistic lock has
 * <b>teeth</b> on both writes — a save <em>or a delete</em> carrying a version the store has moved past is
 * rejected with {@link OptimisticLockingError} rather than silently overwriting, which is exactly what stops
 * two actors both taking the same item. The MapStruct mapper is pulled in via {@code @Import}.
 */
@DataJdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ItemDbEntityMapperImpl.class)
class ItemRoundTripIT extends AbstractPostgresIT {

    private static final SceneId HERE = SceneId.of("scn1");

    @Autowired
    private ItemSpringDataRepository repository;

    @Autowired
    private ItemDbEntityMapper mapper;

    @Test
    void saveItem_inserts_a_ground_item_then_finds_it_in_its_scene() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);

        adapter.saveItem(groundItem("itm1", "A rusty dagger."));

        assertThat(adapter.findItemsInScene(HERE))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getId()).isEqualTo(ItemId.of("itm1"));
                    assertThat(item.getLocation()).isEqualTo(new Location.OnGround(HERE));
                });
    }

    @Test
    void taking_an_item_moves_it_off_the_ground_and_updates_in_place() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));
        Item onGround = adapter.findItemsInScene(HERE).getFirst();   // carries the post-insert version

        adapter.saveItem(onGround.takenBy(PlayerId.of("plr1")));

        // No longer on the ground here ...
        assertThat(adapter.findItemsInScene(HERE)).isEmpty();
        // ... but the same row persists, now held by the player (one row, updated in place).
        assertThat(repository.count()).isEqualTo(1);
        ItemDbEntity stored = repository.findById("itm1").orElseThrow();
        assertThat(stored.getLocation().getKind()).isEqualTo(ItemLocationKind.HELD);
        assertThat(stored.getLocation().getRef()).isEqualTo("plr1");
    }

    @Test
    void dropping_a_held_item_returns_it_to_the_ground() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));
        Item onGround = adapter.findItemsInScene(HERE).getFirst();   // carries the post-insert version
        adapter.saveItem(onGround.takenBy(PlayerId.of("plr1")));

        // Held: found in the holder's keeping, and only theirs ...
        assertThat(adapter.findItemsHeldBy(PlayerId.of("plr1")))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getId()).isEqualTo(ItemId.of("itm1"));
                    assertThat(item.getLocation()).isEqualTo(new Location.HeldBy(PlayerId.of("plr1")));
                });
        assertThat(adapter.findItemsHeldBy(PlayerId.of("plr2"))).isEmpty();

        // ... and dropping it in another scene moves it back to the ground there, the same row updated in place.
        Item held = adapter.findItemsHeldBy(PlayerId.of("plr1")).getFirst();   // carries the current version
        adapter.saveItem(held.droppedAt(SceneId.of("scn2")));

        assertThat(adapter.findItemsHeldBy(PlayerId.of("plr1"))).isEmpty();
        assertThat(adapter.findItemsInScene(SceneId.of("scn2")))
                .singleElement()
                .satisfies(item -> assertThat(item.getLocation()).isEqualTo(new Location.OnGround(SceneId.of("scn2"))));
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void a_contained_item_round_trips_and_is_found_inside_its_container_not_on_the_ground() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        Item chest = Item.builder()
                .id(ItemId.of("itm1"))
                .location(new Location.OnGround(HERE))
                .shortDescription("An oak chest.")
                .fullDescription("A heavy oak chest banded in black iron.")
                .container(true)
                .anchored(true)
                .build();
        Item dagger = Item.builder()
                .id(ItemId.of("itm2"))
                .location(new Location.Inside(chest.getId()))
                .shortDescription("A rusty dagger.")
                .fullDescription("A longer description of the item.")
                .build();
        adapter.saveItem(chest);
        adapter.saveItem(dagger);

        // The contained item is invisible to the ground listing (the kind-filtered query excludes it) ...
        assertThat(adapter.findItemsInScene(HERE))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getId()).isEqualTo(chest.getId());
                    assertThat(item.isContainer()).isTrue();   // the capability column round-trips (V13)
                    assertThat(item.isAnchored()).isTrue();    // the anchored column round-trips (V14)
                });

        // ... and is found inside its container, reconstituted through the CONTAINED (kind, ref) encoding.
        assertThat(adapter.findItemsInside(chest.getId()))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getId()).isEqualTo(ItemId.of("itm2"));
                    assertThat(item.isContainer()).isFalse();
                    assertThat(item.getLocation()).isEqualTo(new Location.Inside(ItemId.of("itm1")));
                });
        ItemDbEntity stored = repository.findById("itm2").orElseThrow();
        assertThat(stored.getLocation().getKind()).isEqualTo(ItemLocationKind.CONTAINED);
        assertThat(stored.getLocation().getRef()).isEqualTo("itm1");
    }

    @Test
    void taking_a_contained_item_moves_it_out_of_its_container_and_leaves_the_container_untouched() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        Item corpse = Item.builder()
                .id(ItemId.of("itm1"))
                .location(new Location.OnGround(HERE))
                .shortDescription("The corpse of a hooded wanderer.")
                .fullDescription("It lies where it fell.")
                .container(true)
                .anchored(true)
                .build();
        adapter.saveItem(corpse);
        adapter.saveItem(Item.builder()
                .id(ItemId.of("itm2"))
                .location(new Location.Inside(corpse.getId()))
                .shortDescription("A tarnished silver ring.")
                .fullDescription("A longer description of the item.")
                .build());
        long corpseVersion = repository.findById("itm1").orElseThrow().getVersion();
        Item ring = adapter.findItemsInside(corpse.getId()).getFirst();   // carries the post-insert version

        adapter.saveItem(ring.takenBy(PlayerId.of("plr1")));

        // Out of the container and into the player's keeping — the same row, CONTAINED -> HELD ...
        assertThat(adapter.findItemsInside(corpse.getId())).isEmpty();
        assertThat(adapter.findItemsHeldBy(PlayerId.of("plr1")))
                .singleElement()
                .satisfies(item -> assertThat(item.getId()).isEqualTo(ItemId.of("itm2")));
        ItemDbEntity stored = repository.findById("itm2").orElseThrow();
        assertThat(stored.getLocation().getKind()).isEqualTo(ItemLocationKind.HELD);
        assertThat(stored.getLocation().getRef()).isEqualTo("plr1");
        // ... while the container, which owns no collection, is neither moved nor version-bumped.
        assertThat(adapter.findItemsInScene(HERE)).singleElement().isEqualTo(corpse);
        assertThat(repository.findById("itm1").orElseThrow().getVersion()).isEqualTo(corpseVersion);
        assertThat(repository.count()).isEqualTo(2);

        // And the contained item's own version has teeth: a second taker holding the stale read loses.
        assertThatExceptionOfType(OptimisticLockingError.class)
                .isThrownBy(() -> adapter.saveItem(ring.takenBy(PlayerId.of("plr2"))));
    }

    @Test
    void saveItem_rejects_a_stale_write_with_an_optimistic_locking_error() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));
        Item loaded = adapter.findItemsInScene(HERE).getFirst();   // captures the current version

        // A first take succeeds and moves the stored version past what `loaded` holds ...
        adapter.saveItem(loaded.takenBy(PlayerId.of("plr1")));

        // ... so a second write still carrying the original (now stale) version is rejected — the two-actor race.
        assertThatExceptionOfType(OptimisticLockingError.class)
                .isThrownBy(() -> adapter.saveItem(loaded.takenBy(PlayerId.of("plr2"))));
    }

    @Test
    void the_opens_handle_round_trips_and_its_absence_reads_back_as_none() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        Item key = Item.builder()
                .id(ItemId.of("itm6"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A small brass key.")
                .fullDescription("A small brass key on a loop of frayed red cord.")
                .opens("guest-room")
                .build();

        adapter.saveItem(key);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));

        assertThat(adapter.findItemsInScene(HERE))
                .extracting(item -> item.getId().asString(), Item::getOpens)
                .containsExactlyInAnyOrder(tuple("itm6", "guest-room"), tuple("itm1", null));
    }

    @Test
    void the_currency_flag_round_trips_and_its_absence_reads_back_as_false() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        Item coin = Item.builder()
                .id(ItemId.of("itm3"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin, one face worn smooth.")
                .currency(true)
                .build();

        adapter.saveItem(coin);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));

        // The V19 column carries the fact both ways: money reads back as money, an ordinary item as not money.
        assertThat(adapter.findItemsInScene(HERE))
                .extracting(item -> item.getId().asString(), Item::isCurrency)
                .containsExactlyInAnyOrder(tuple("itm3", true), tuple("itm1", false));
    }

    @Test
    void the_kind_handle_and_countable_flag_round_trip_and_their_absence_reads_back_as_absent() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(Item.builder()
                .id(ItemId.of("itmC0inAaaa"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin.")
                .currency(true)
                .kindRef("itm3")
                .countable(true)
                .build());
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));

        // The V21 columns carry both facts: a countable coin reads back with its kind, an item saved without
        // them (as every row older than the columns is) reads back kindless and not countable.
        assertThat(adapter.findItemsInScene(HERE))
                .extracting(item -> item.getId().asString(), Item::getKindRef, Item::isCountable)
                .containsExactlyInAnyOrder(tuple("itmC0inAaaa", "itm3", true), tuple("itm1", null, false));
    }

    @Test
    void deleteItem_removes_the_row_a_paid_coin_leaves_no_trace() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));
        adapter.saveItem(Item.builder()
                .id(ItemId.of("itm3"))
                .location(new Location.OnGround(HERE))
                .shortDescription("A copper coin.")
                .fullDescription("A single dull copper coin, one face worn smooth.")
                .currency(true)
                .build());
        Item coin = adapter.findItemsInScene(HERE).stream()
                .filter(Item::isCurrency).findFirst().orElseThrow();   // carries the post-insert version

        // The purchase pays by deleting: the spent coin is gone outright, not relocated — no trace, while
        // the ordinary item stays.
        adapter.deleteItem(coin);

        assertThat(repository.count()).isEqualTo(1);
        assertThat(adapter.findItemsInScene(HERE))
                .singleElement()
                .satisfies(survivor -> assertThat(survivor.getId()).isEqualTo(ItemId.of("itm1")));
    }

    @Test
    void deleteItem_rejects_a_stale_delete_with_an_optimistic_locking_error() {
        SpringItemRepositoryAdapter adapter = new SpringItemRepositoryAdapter(repository, mapper);
        adapter.saveItem(groundItem("itm1", "A rusty dagger."));
        Item loaded = adapter.findItemsInScene(HERE).getFirst();   // captures the current version

        // Another writer (a take) moves the stored version past `loaded` ...
        adapter.saveItem(loaded.takenBy(PlayerId.of("plr1")));

        // ... so a delete still carrying the original version must lose the race — the row survives, exactly
        // as deleteNpc does: a payment never deletes an item some other actor has just moved.
        assertThatExceptionOfType(OptimisticLockingError.class)
                .isThrownBy(() -> adapter.deleteItem(loaded.droppedAt(SceneId.of("scn2"))));
        assertThat(repository.count()).isEqualTo(1);
        assertThat(adapter.findItemsHeldBy(PlayerId.of("plr1")))
                .singleElement()
                .satisfies(stillHeld -> assertThat(stillHeld.getId()).isEqualTo(ItemId.of("itm1")));
    }

    private static Item groundItem(String id, String shortDescription) {
        return Item.builder()
                .id(ItemId.of(id))
                .location(new Location.OnGround(HERE))
                .shortDescription(shortDescription)
                .fullDescription("A longer description of the item.")
                .build();
    }
}
