package com.github.gameclean.core.model.item;

import com.github.gameclean.core.model.DomainValidation;
import com.github.gameclean.core.model.InvalidDomainObjectError;
import com.github.gameclean.core.model.designation.Designatable;
import com.github.gameclean.core.model.player.PlayerId;
import com.github.gameclean.core.model.scene.Lock;
import com.github.gameclean.core.model.scene.SceneId;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.With;
import lombok.experimental.FieldDefaults;

import java.util.Locale;
import java.util.Objects;

/**
 * A thing that can be found in the world — the aggregate root of the item aggregate.
 *
 * <p>Immutable and always-valid: an {@code Item} cannot be constructed without an id or a location, or
 * with a blank short or full description. It carries a {@code shortDescription} (how it reads when listed
 * among a scene's contents) and a {@code fullDescription} (reserved for {@code examine}; not yet rendered,
 * just as {@code Scene.shortDescription} exists ahead of its consumer).
 *
 * <p>An item is <em>not</em> held by the scene aggregate; it references <em>where it is</em> by identity via a
 * {@link Location} value object — {@link Location.OnGround} (lying in a scene) or {@link Location.HeldBy}
 * (carried by a player), exactly as a {@link com.github.gameclean.core.model.player.Player} references its
 * current scene by id. Aggregates reference one another by id, so "the items in a scene" and "the items a
 * player holds" are both queries against this reference, not collections owned by the scene or the player.
 * The location is mobile in both directions: {@link #takenBy(PlayerId)} moves an item from the ground into a
 * player's keeping and {@link #droppedAt(SceneId)} puts it back down (immutable copy-on-write, like
 * {@code Player.moveTo}).
 *
 * <p>An item may be a <b>container</b> — the {@link #container} capability flag, authored on its template.
 * The flag is the only containment fact the container itself carries: its contents are <em>not</em> a
 * collection it owns (the containment error rejected twice already, for {@code Scene} and {@code Player}) but
 * a query against the contained items' {@link Location.Inside} references. There is no {@code Container}
 * subtype — a subtype would own nothing, since containment lives on the contained item's location; the flag
 * grows into a richer capability VO (capacity, lockability) only when an interaction demands it (emergence).
 *
 * <p>An item may be <b>anchored</b> — fixed where it stands, refused by {@code take} as a presented outcome
 * (the use case branches on the fact; the mutators below stay mechanism, not policy). The polarity is
 * deliberate: {@code false} (carryable) is the safe common default under the constructor-level
 * {@code @Builder}, like {@link #container}. In the authored seed the fact is the positive {@code portable}
 * key, with kind-sensitive defaults — a plain item is portable unless authored otherwise, a container is
 * anchored unless authored {@code portable: true} (a transportable container, contents riding along by
 * reference, is an explicit authored fact, never an accident); the seed gate translates.
 *
 * <p>An item may be <b>currency</b> — the {@link #currency} flag marks it as money: one instance counts as one
 * coin toward a price, whatever its template, because the world has a single currency and no denominations.
 * Currency is ordinary held items — coins in the buyer's keeping are what a {@code buy} transaction counts and
 * spends — carried from the template onto every instance like {@link #container} and {@link #opens}. It is
 * subject to an invariant, enforced here as elsewhere by the
 * construction gate: a currency item is <em>neither</em> a container <em>nor</em> anchored — money that holds
 * other things is a purse (a container whose contents would ride along uncounted), and money fixed to the ground
 * cannot be paid. Both are authoring mistakes, rejected rather than modeled around.
 *
 * <p>An item may <b>open a lock</b> — the nullable {@link #opens} handle names the {@link Lock} it opens
 * ({@code null} when it opens nothing). Like {@code Npc.corpseRef}, the handle is an opaque authored
 * {@code String}, non-blank when present, copied from the template onto every instance; the item answers
 * {@link #opens(Lock)} and the moving use case decides what that means for the exit.
 *
 * <p>An item carries the <b>kind</b> it was minted from — the nullable {@link #kindRef}, the authoring handle of
 * its template, copied onto every instance like {@link #opens} (an opaque {@code String}: the model only compares
 * it, never resolves it). An item may be <b>countable</b>: its kind's instances carry no individuating state, so
 * the world lists them as one {@link ItemPile} with a count and may hand over any of them. Countable is gated
 * like currency: a countable item has a kind, and it is no container.
 *
 * <p>It also carries an opaque optimistic-locking {@link #version} — set by persistence on read, checked by
 * persistence on write — so two actors racing to take the same ground item cannot both succeed (the loser's
 * stale write is rejected). Like {@code DayPhaseLog}, the version is carried on the model but never interpreted
 * by it; a freshly spawned item is version {@code 0} (persistence treats that as a new row). It is naturally
 * outside value equality, which is by identity (id) only — two items are the same item when their ids match.
 */
@Getter
@With
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class Item implements Designatable {

    @EqualsAndHashCode.Include
    ItemId id;
    Location location;
    String shortDescription;
    String fullDescription;

    /** Container capability: whether other items can be located {@link Location.Inside} this one. */
    boolean container;

    /** Anchored: fixed where it stands — {@code take} refuses to carry it (a presented outcome). */
    boolean anchored;

    /** Currency: this item is money — one instance counts as one coin toward a price. */
    boolean currency;

    /** Authored handle of the lock this item opens — {@code null} when it opens nothing. */
    String opens;

    /** Authored handle of the kind this item was minted from — {@code null} only on rows older than the handle. */
    String kindRef;

    /** Countable: instances of this item's kind are interchangeable, so the world may group and pick any of them. */
    boolean countable;

    /** Optimistic-locking token — opaque to the domain, managed by persistence, not part of value equality. */
    long version;

    @Builder
    public Item(ItemId id, Location location, String shortDescription, String fullDescription,
                boolean container, boolean anchored, boolean currency, String opens,
                String kindRef, boolean countable, long version) {
        this.id = DomainValidation.requireNonNull(id, "item id must not be null");
        this.location = DomainValidation.requireNonNull(location, "item location must not be null");
        this.shortDescription = requireNonBlank(shortDescription, "item short description");
        this.fullDescription = requireNonBlank(fullDescription, "item full description");
        this.container = container;
        this.anchored = anchored;
        // Money is never a purse and never bolted to the floor: a currency item carries neither capability.
        if (currency && container) {
            throw new InvalidDomainObjectError("currency item must not be a container");
        }
        if (currency && anchored) {
            throw new InvalidDomainObjectError("currency item must not be anchored");
        }
        this.currency = currency;
        // Authored absence is a valid state (the item opens nothing); a present handle must carry content.
        if (opens != null && opens.strip().isEmpty()) {
            throw new InvalidDomainObjectError("item opens handle must not be blank when present");
        }
        this.opens = opens;
        this.kindRef = requireValidKind(kindRef, countable, container);
        this.countable = countable;
        if (version < 0) {
            throw new InvalidDomainObjectError("item version must not be negative, got " + version);
        }
        this.version = version;
    }

    /**
     * Tells whether this item is <em>designated</em> by the given free-text fragment — a side-effect-free
     * query the {@code examine} use case uses to resolve a player's typed target against the things on the
     * ground. The test is a case-insensitive substring over the {@link #shortDescription} (what the player
     * sees listed), so {@code "rusty"} designates both "A rusty dagger." and "A rusty key." — which is exactly
     * the ambiguity {@code examine} must disambiguate.
     *
     * <p>Matching the short description only (not the full one, reserved for the reveal) is the minimal rule
     * the interaction needs; it widens when an interaction asks it to (emergence). Behaviour lives on the item
     * itself — Tell-Don't-Ask — so the use case asks each item "are you the one?" rather than reaching into its
     * fields.
     *
     * <p>A null fragment is a <em>caller programming error</em>, not invalid domain input, so it stays a plain
     * {@link NullPointerException} — the boundary between behaviour-method guards and the construction gate
     * (which throws {@link InvalidDomainObjectError}). The use case only ever calls this with a non-blank,
     * already-trimmed target.
     */
    @Override
    public boolean matches(String fragment) {
        String needle = Objects.requireNonNull(fragment, "fragment must not be null").strip().toLowerCase(Locale.ROOT);
        return shortDescription.toLowerCase(Locale.ROOT).contains(needle);
    }

    /**
     * Tells whether the given raw id token identifies this item — a pure comparison against this item's own
     * id flatten ({@code id.asString()}), the {@link Designatable} re-confirmation fact. No reconstitution
     * happens here: the token's shape gate is the select concrete's, fired before any candidate is asked.
     *
     * <p>A null token is a <em>caller programming error</em> (the select subcase gates the token before
     * comparing), so it stays a plain {@link NullPointerException} per the behaviour-method guard convention.
     */
    @Override
    public boolean hasIdToken(String idToken) {
        return id.asString().equals(Objects.requireNonNull(idToken, "id token must not be null"));
    }

    /**
     * Whether this item opens the given lock — {@code true} exactly when this item's {@link #opens} handle equals
     * the lock's {@code ref}; an item that opens nothing opens no lock. A side-effect-free query over authored
     * state: the item answers, the moving use case decides.
     *
     * <p>A null lock is a <em>caller programming error</em> (the use case asks only about an exit's actual lock),
     * so it stays a plain {@link NullPointerException} per the behaviour-method guard convention.
     *
     * @param lock the lock asked about (must not be null)
     * @return whether carrying this item lets its carrier through that lock
     */
    public boolean opens(Lock lock) {
        Objects.requireNonNull(lock, "lock must not be null");
        return opens != null && opens.equals(lock.getRef());
    }

    /**
     * Picks this item up into the given holder's keeping: returns a new item whose {@link #location} is
     * {@link Location.HeldBy} that holder, carrying the current {@link #version} forward so the persisting
     * write is checked against the version the use case read. The original is untouched (immutable
     * copy-on-write via Lombok {@code @With}, which routes through the validating constructor).
     *
     * <p>A null holder is a <em>caller programming error</em>, not invalid domain input — the {@code take} use
     * case always resolves a real player before calling this — so it stays a plain {@link NullPointerException}
     * (the behaviour-method guard convention), distinct from the construction gate.
     *
     * @param holder the player taking this item (must not be null)
     * @return a new item held by {@code holder}, carrying this item's version
     */
    public Item takenBy(PlayerId holder) {
        Objects.requireNonNull(holder, "holder must not be null");
        return withLocation(new Location.HeldBy(holder));
    }

    /**
     * Puts this item down onto the ground of the given scene: returns a new item whose {@link #location} is
     * {@link Location.OnGround} that scene, carrying the current {@link #version} forward so the persisting
     * write is checked against the version the use case read. The mirror of {@link #takenBy(PlayerId)}, with
     * the same copy-on-write mechanics (the original is untouched; {@code @With} routes through the
     * validating constructor).
     *
     * <p>A null scene is a <em>caller programming error</em>, not invalid domain input — the {@code drop} use
     * case always resolves the player's real current scene before calling this — so it stays a plain
     * {@link NullPointerException} (the behaviour-method guard convention), distinct from the construction gate.
     *
     * @param scene the scene the item is put down in (must not be null)
     * @return a new item lying on the ground in {@code scene}, carrying this item's version
     */
    public Item droppedAt(SceneId scene) {
        Objects.requireNonNull(scene, "scene must not be null");
        return withLocation(new Location.OnGround(scene));
    }

    /**
     * Puts this item inside a container: returns a new item whose {@link #location} is
     * {@link Location.Inside} that container, carrying the current {@link #version} forward so the persisting
     * write is checked against the version the use case read. The mirror of {@link #takenBy(PlayerId)} and
     * {@link #droppedAt(SceneId)}, with the same copy-on-write mechanics (the original is untouched; {@code @With}
     * routes through the validating constructor).
     *
     * <p>Whether the referenced item <em>can</em> contain — its {@code container} capability, still in reach — is
     * the inter-aggregate rule the {@code PutInto} use case's checkpoints enforce before calling this, exactly as
     * {@link Location.Inside}'s javadoc predicted; this mutator holds only the id and cannot reach out to check.
     *
     * <p>A null container is a <em>caller programming error</em>, not invalid domain input — the {@code PutInto}
     * use case always resolves a real container before calling this — so it stays a plain
     * {@link NullPointerException} (the behaviour-method guard convention), distinct from the construction gate.
     *
     * @param container the container item this item is put inside (must not be null)
     * @return a new item lying inside {@code container}, carrying this item's version
     */
    public Item placedInside(ItemId container) {
        Objects.requireNonNull(container, "container must not be null");
        return withLocation(new Location.Inside(container));
    }

    /**
     * The kind-handle gate, shared with {@link ItemTemplate}: a present handle carries content, and a countable
     * item has a kind (it is grouped by it) and is no container (a pile of purses would hide what each holds).
     */
    static String requireValidKind(String kindRef, boolean countable, boolean container) {
        if (kindRef != null && kindRef.strip().isEmpty()) {
            throw new InvalidDomainObjectError("item kind handle must not be blank when present");
        }
        if (countable && kindRef == null) {
            throw new InvalidDomainObjectError("countable item must carry a kind handle");
        }
        if (countable && container) {
            throw new InvalidDomainObjectError("countable item must not be a container");
        }
        return kindRef;
    }

    private static String requireNonBlank(String value, String what) {
        if (DomainValidation.requireNonNull(value, what + " must not be null").strip().isEmpty()) {
            throw new InvalidDomainObjectError(what + " must not be blank");
        }
        return value;
    }
}
