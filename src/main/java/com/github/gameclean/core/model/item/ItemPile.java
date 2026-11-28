package com.github.gameclean.core.model.item;

import com.github.gameclean.core.model.InvalidDomainObjectError;
import com.github.gameclean.core.model.designation.Designatable;
import lombok.Value;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The items a player sees as <em>one thing</em> — the unit {@code look}, {@code inventory} and the item
 * {@code select} dialogue trade in. Instances of a countable kind are interchangeable, so they show as one line
 * with a count and are designated together; every other item is a pile of one.
 *
 * <p>The pile is <b>derived, never stored</b>: each coin stays its own {@link Item} aggregate with its own row and
 * version, and {@link #pilesOf(List)} groups them at read time. Nothing writes a pile, so there is no split or
 * merge to persist and no shared row for two takers to contend over; a purchase still counts and deletes the
 * coin rows one by one.
 *
 * <p>Members are held in ascending order of their flattened id, which fixes which ones {@link #pick(int)} hands
 * over (the purchase precedent: the first coins by id pay). The order carries no meaning beyond being stable.
 *
 * <p>As a {@link Designatable} the pile is matched by its members' common short description, and identified by
 * a token it owns. A pile of one non-countable item is identified by that item's id, so a menu of plain items
 * reads exactly as before. A countable pile is identified by its <em>kind</em>, prefixed with
 * {@link #KIND_TOKEN_PREFIX}: authored kind handles ({@code itm3}) and minted item ids share the {@code itm}
 * prefix, so without the discriminator a kind token would be a well-formed item id. Identifying a countable pile
 * by kind is what makes it fungible across a menu pick: any coin still lying here answers for the pile.
 */
@Value
public class ItemPile implements Designatable {

    /** Marks a remembered token as naming a countable kind rather than a single item id. */
    public static final String KIND_TOKEN_PREFIX = "kind:";

    /** The items of this pile, in ascending order of flattened id. Never empty. */
    List<Item> members;

    private ItemPile(List<Item> members) {
        if (members == null || members.isEmpty()) {
            throw new InvalidDomainObjectError("item pile must hold at least one item");
        }
        Item first = members.get(0);
        if (members.size() > 1) {
            boolean oneKind = members.stream()
                    .allMatch(item -> item.isCountable() && first.isCountable()
                            && Objects.equals(item.getKindRef(), first.getKindRef()));
            if (!oneKind) {
                throw new InvalidDomainObjectError("a pile of several items must hold countable items of one kind");
            }
        }
        this.members = members.stream()
                .sorted(Comparator.comparing(item -> item.getId().asString()))
                .toList();
    }

    /**
     * Groups the given items into piles: countable items by kind, every other item alone. Piles come in the
     * order their first item appears in the given list; within a pile, items are ordered by id.
     *
     * @param items the items to group (must not be null)
     * @return one pile per countable kind present, plus one pile per non-countable item
     */
    public static List<ItemPile> pilesOf(List<Item> items) {
        Objects.requireNonNull(items, "items must not be null");
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item item : items) {
            String key = item.isCountable() ? KIND_TOKEN_PREFIX + item.getKindRef() : item.getId().asString();
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(item);
        }
        return groups.values().stream().map(ItemPile::new).toList();
    }

    /** How many items this pile holds — one for every non-countable item. */
    public int size() {
        return members.size();
    }

    /** Whether this pile is a countable kind (and may therefore hold more than one item). */
    public boolean isCountable() {
        return members.get(0).isCountable();
    }

    /**
     * The item that stands for the pile when one is described or handed over: the first by id. All members of a
     * countable pile are interchangeable, so which one stands for them is a matter of stability only.
     */
    public Item representative() {
        return members.get(0);
    }

    /**
     * The first {@code count} items of this pile, by id — the ones a taker receives.
     *
     * <p>A count outside {@code 1..size()} is a <em>caller programming error</em>: whether the pile holds enough
     * is the interaction's question to ask ({@link #size()}) and its outcome to present, so it stays a plain
     * {@link IllegalArgumentException} per the behaviour-method guard convention.
     *
     * @param count how many items to pick
     * @return the picked items, in id order
     */
    public List<Item> pick(int count) {
        if (count < 1 || count > members.size()) {
            throw new IllegalArgumentException(
                    "cannot pick %d item(s) from a pile of %d".formatted(count, members.size()));
        }
        return members.subList(0, count);
    }

    /**
     * This pile's candidate handle: {@code kind:<kind handle>} for a countable pile, the item's id flatten for a
     * pile of one non-countable item. It is what a disambiguation menu remembers and what
     * {@link #hasIdToken(String)} is confirmed against.
     */
    public String idToken() {
        Item first = representative();
        return first.isCountable() ? KIND_TOKEN_PREFIX + first.getKindRef() : first.getId().asString();
    }

    /**
     * Tells whether the fragment designates this pile — the members' common short description, matched as
     * {@link Item#matches(String)} matches it. A null fragment is a caller programming error (plain NPE).
     */
    @Override
    public boolean matches(String fragment) {
        String needle = Objects.requireNonNull(fragment, "fragment must not be null").strip().toLowerCase(Locale.ROOT);
        return representative().getShortDescription().toLowerCase(Locale.ROOT).contains(needle);
    }

    /**
     * Tells whether the remembered token identifies this pile — a pure comparison against {@link #idToken()}. A
     * null token is a caller programming error (plain NPE).
     */
    @Override
    public boolean hasIdToken(String idToken) {
        return idToken().equals(Objects.requireNonNull(idToken, "id token must not be null"));
    }

    /**
     * The shape gate for a remembered pile token, fired by the item select concretes before any read: a
     * {@link #KIND_TOKEN_PREFIX} token must name a non-blank kind; any other token must be a well-formed
     * {@link ItemId}. A malformed token came from the system's own remembered menu, so it is an internal fault —
     * an {@link InvalidDomainObjectError} reaching the use case's catch-all.
     *
     * @param idToken the remembered token (must not be null — a caller guard)
     * @throws InvalidDomainObjectError when the token is neither a kind token nor an item id
     */
    public static void requireWellFormedToken(String idToken) {
        Objects.requireNonNull(idToken, "id token must not be null");
        if (idToken.startsWith(KIND_TOKEN_PREFIX)) {
            if (idToken.substring(KIND_TOKEN_PREFIX.length()).strip().isEmpty()) {
                throw new InvalidDomainObjectError("item pile kind token must name a kind, got " + idToken);
            }
            return;
        }
        ItemId.of(idToken);
    }
}
