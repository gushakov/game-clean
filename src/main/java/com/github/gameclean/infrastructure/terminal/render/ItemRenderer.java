package com.github.gameclean.infrastructure.terminal.render;

import com.github.gameclean.core.model.item.Item;
import com.github.gameclean.core.model.item.ItemId;
import com.github.gameclean.core.model.item.ItemPile;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Renders the item-interaction outcomes — {@code examine}'s reveal, the shared disambiguation dialogue, and
 * {@code take}/{@code drop}'s confirmations and misses — to the shared console. The item counterpart of
 * {@link CurrentSceneRenderer}: a shared, domain-aware collaborator (it knows {@link Item}) over the
 * domain-agnostic {@link Console}. Where a provenance-neutral select outcome reads differently by context
 * (nothing designated; the chosen one gone), it offers a ground-flavored and a carry-flavored rendering and
 * each presenter picks its own English.
 *
 * <p>It only <em>renders</em> the numbered menu it is given; it does not decide the order or remember the
 * offer. The presenter imposes a stable order, passes it here to display (numbered 1..N), and separately
 * deposits the same order as the affordance — see
 * {@link com.github.gameclean.infrastructure.terminal.presenter.TerminalExaminePresenter}.
 */
@Component
@ConditionalOnProperty(prefix = "game.terminal", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class ItemRenderer {

    Console console;

    /** The reveal: the item's short description as a heading, then its full description beneath. */
    public void renderItemDescription(Item item) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW).bold())
                .append(item.getShortDescription())
                .style(AttributedStyle.DEFAULT)
                .append(System.lineSeparator())
                .append(item.getFullDescription().strip());
        console.write(sb);
    }

    /**
     * The container reveal: the container's description exactly as {@link #renderItemDescription}, then what
     * lies inside — each content on its own line by short description, sorted for a stable display order, or
     * "It is empty." Choosing the empty phrasing is formatting this renderer owns; <em>that</em> the item is
     * a container was the use case's decision (a distinct outcome stripe), never inferred here.
     */
    public void renderContainerContents(Item container, List<ItemPile> contents) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW).bold())
                .append(container.getShortDescription())
                .style(AttributedStyle.DEFAULT)
                .append(System.lineSeparator())
                .append(container.getFullDescription().strip())
                .append(System.lineSeparator());
        if (contents.isEmpty()) {
            sb.append("It is empty.");
        } else {
            sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                    .append("Inside you see:")
                    .style(AttributedStyle.DEFAULT);
            contents.stream()
                    .map(ItemRenderer::pileLine)
                    .sorted()
                    .forEach(line -> sb.append(System.lineSeparator()).append("  ").append(line));
        }
        console.write(sb);
    }

    /** Nothing present is designated by the fragment the player typed. */
    public void renderNoSuchTarget(String target) {
        console.printError("You see nothing like '%s' here.".formatted(target));
    }

    /** Nothing the player carries is designated by the fragment — the carry-flavored twin of {@link #renderNoSuchTarget}. */
    public void renderNoSuchCarriedTarget(String target) {
        console.printError("You are not carrying anything like '%s'.".formatted(target));
    }

    /**
     * The disambiguation menu: a prompt naming the ambiguous fragment, then the candidates numbered 1..N in
     * the order given (the presenter's stable order), then how to choose.
     */
    public void renderAmbiguousTarget(String target, List<ItemPile> orderedCandidates) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                .append("Which '%s' do you mean?".formatted(target))
                .style(AttributedStyle.DEFAULT);
        int number = 1;
        for (ItemPile candidate : orderedCandidates) {
            sb.append(System.lineSeparator())
                    .append("  %d. ".formatted(number++))
                    .append(pileLine(candidate));
        }
        sb.append(System.lineSeparator()).append("Type the number to choose.");
        console.write(sb);
    }

    /** A chosen item that is no longer on the ground here (taken, moved, or despawned since it was offered). */
    public void renderItemNoLongerHere(String idToken) {
        console.printError("That is no longer here.");
    }

    /** A chosen item that is no longer in the player's keeping — the carry-flavored twin of {@link #renderItemNoLongerHere}. */
    public void renderItemNoLongerCarried(String idToken) {
        console.printError("You are no longer carrying that.");
    }

    /**
     * Confirmation that the player has taken items into their keeping: one item by its short description, several
     * (always of one countable kind) as a count — "You take 3 copper coins."
     */
    public void renderItemsTaken(List<Item> items) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.GREEN))
                .append(items.size() == 1
                        ? "You take %s".formatted(items.getFirst().getShortDescription())
                        : "You take %s.".formatted(counted(items)));
        console.write(sb);
    }

    /** The take was refused: the pile on the ground holds fewer than the player asked for — "There are only 3 copper coins here." */
    public void renderNotThatManyHere(ItemPile pile) {
        console.printError("There %s only %s here.".formatted(
                pile.size() == 1 ? "is" : "are", countedPile(pile)));
    }

    /** The drop was refused: the player carries fewer than they asked to drop — "You are carrying only 3 copper coins." */
    public void renderNotThatManyCarried(ItemPile pile) {
        console.printError("You are carrying only %s.".formatted(countedPile(pile)));
    }

    /**
     * The carried item that let the player through a locked exit — one line, printed before the entered scene.
     */
    public void renderWayOpenedWith(Item key) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.GREEN))
                .append("You open the way with %s.".formatted(midSentence(key.getShortDescription())));
        console.write(sb);
    }

    /**
     * The take lost a concurrent race — the item was there when chosen but another actor took it first, so this
     * take was rejected. The write-side twin of {@link #renderItemNoLongerHere(String)}; reads the same to the
     * player.
     */
    public void renderItemGotAway(ItemId itemId) {
        console.printError("Someone got there first — it is no longer here.");
    }

    /**
     * Confirmation that the player has taken an item out of a container. Both short descriptions are authored
     * as standalone lines ("A tarnished silver ring."), so they are recast for mid-sentence use.
     */
    public void renderItemTakenFrom(Item item, Item container) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.GREEN))
                .append("You take %s from %s.".formatted(
                        midSentence(item.getShortDescription()), midSentence(container.getShortDescription())));
        console.write(sb);
    }

    /** No container on the ground here is designated by the fragment the player typed after {@code from}. */
    public void renderNoSuchContainer(String containerTarget) {
        console.printError("You see nothing like '%s' here to take things from.".formatted(containerTarget));
    }

    /** Nothing inside the searched container(s) is designated by the fragment — the contained twin of {@link #renderNoSuchTarget}. */
    public void renderNoSuchContainedTarget(String target) {
        console.printError("You find nothing like '%s' in there.".formatted(target));
    }

    /** A chosen item that no longer lies in a container here — the contained twin of {@link #renderItemNoLongerHere}. */
    public void renderItemNoLongerContained(String idToken) {
        console.printError("That is no longer in there.");
    }

    /** The take was refused: the item is anchored — fixed where it stands. */
    public void renderItemAnchored(Item item) {
        console.printError("You cannot carry that — it will not budge.");
    }

    /**
     * Confirmation that the player has put items down in the current scene: one item by its short description,
     * several (always of one countable kind) as a count — "You drop 2 copper coins."
     */
    public void renderItemsDropped(List<Item> items) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.GREEN))
                .append(items.size() == 1
                        ? "You drop %s".formatted(items.getFirst().getShortDescription())
                        : "You drop %s.".formatted(counted(items)));
        console.write(sb);
    }

    /**
     * Confirmation that the player has put items into a container: one item by its short description, several
     * (always of one countable kind) as a count, both descriptions recast for mid-sentence use — "You put 3
     * copper coins into an oak chest." The putting-in twin of {@link #renderItemTakenFrom}.
     */
    public void renderItemsPutInto(List<Item> items, Item container) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.GREEN))
                .append("You put %s into %s.".formatted(
                        items.size() == 1
                                ? midSentence(items.getFirst().getShortDescription())
                                : counted(items),
                        midSentence(container.getShortDescription())));
        console.write(sb);
    }

    /** No container on the ground here is designated by the fragment — the putting-in twin of {@link #renderNoSuchContainer}. */
    public void renderNoSuchPutIntoContainer(String containerTarget) {
        console.printError("You see nothing like '%s' here to put things into.".formatted(containerTarget));
    }

    /**
     * The fragment designates several containers on the ground here — unlike a {@code take … from …} search, a
     * destination must be one thing, so the player is asked to name it more precisely.
     */
    public void renderAmbiguousContainer(String containerTarget) {
        console.printError("You see several things here like '%s' — name the one to put things into more precisely."
                .formatted(containerTarget));
    }

    /**
     * The destination was on the ground when resolved but another actor moved it first — the putting-in twin of
     * {@link #renderItemGotAway}, naming the container that is no longer within reach.
     */
    public void renderContainerGotAway(Item container) {
        console.printError("Someone got there first — %s is no longer here."
                .formatted(midSentence(container.getShortDescription())));
    }

    /** Several items of one kind worded as a count of the first one's description: "3 copper coins". */
    private static String counted(List<Item> items) {
        return English.quantity(items.size(), English.nounPhrase(items.getFirst().getShortDescription()));
    }

    /** A pile worded as a count of its description: "3 copper coins", "1 rusty dagger". */
    private static String countedPile(ItemPile pile) {
        return English.quantity(pile.size(), English.nounPhrase(pile.representative().getShortDescription()));
    }

    /**
     * The player's keeping: a heading, then each carried item on its own line by short description, sorted
     * for a stable display order (the persisted collection is unordered). An empty keeping is the same
     * outcome phrased differently — choosing that wording is exactly the formatting this renderer owns.
     */
    public void renderCarriedItems(List<ItemPile> items) {
        if (items.isEmpty()) {
            console.write(new AttributedStringBuilder().append("You are carrying nothing."));
            return;
        }
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                .append("You are carrying:")
                .style(AttributedStyle.DEFAULT);
        items.stream()
                .map(ItemRenderer::pileLine)
                .sorted()
                .forEach(line -> sb.append(System.lineSeparator()).append("  ").append(line));
        console.write(sb);
    }

    /**
     * One pile as a listed line: the short description, followed by "(N total)" when the pile holds more than
     * one item — "A copper coin. (3 total)". The grouping is the model's; this only words the count. Shared by
     * every listing of items (the ground, the keeping, a container's contents, a disambiguation menu).
     */
    public static String pileLine(ItemPile pile) {
        String description = pile.representative().getShortDescription();
        return pile.size() > 1 ? "%s (%d total)".formatted(description, pile.size()) : description;
    }

    /** The player picked a number outside the offered menu; the menu still stands. */
    public void renderNoSuchOption(int ordinal) {
        console.printError("There is no option %d. Type one of the numbers shown.".formatted(ordinal));
    }

    /**
     * Recasts a short description authored as a standalone line ("The corpse of a hooded wanderer.") for use
     * inside a sentence: the closing full stop dropped and the leading capital lowered.
     */
    private static String midSentence(String shortDescription) {
        String phrase = shortDescription.strip();
        if (phrase.endsWith(".")) {
            phrase = phrase.substring(0, phrase.length() - 1);
        }
        return phrase.isEmpty() ? phrase : Character.toLowerCase(phrase.charAt(0)) + phrase.substring(1);
    }
}
