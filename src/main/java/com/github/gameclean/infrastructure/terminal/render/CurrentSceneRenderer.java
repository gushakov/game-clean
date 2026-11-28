package com.github.gameclean.infrastructure.terminal.render;

import com.github.gameclean.core.model.item.ItemPile;
import com.github.gameclean.core.model.npc.Npc;
import com.github.gameclean.core.model.scene.Exit;
import com.github.gameclean.core.model.scene.Scene;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Renders a scene description — {@code look}'s {@code presentScene} and {@code move}'s
 * {@code presentSceneEntered} outcomes — to the shared console. It is the single home of that rendering,
 * injected by the {@code look} and {@code move} presenter beans (the two use cases that render a scene) so a
 * scene is written one way, not copied per use case. The two outcomes stay distinct on their ports (observing
 * where one stands vs entering a new scene); that they render alike today is this collaborator's choice, free
 * to diverge without port surgery.
 *
 * <p>This is the form chosen for sharing presentation between use cases: a shared <em>collaborator</em>
 * (composition), not a presenter base class (inheritance) and not a grab-bag presenter port. It is
 * domain-aware (it knows {@link Scene}) and delegates the actual terminal writing to the domain-agnostic
 * {@link Console}. The orient not-found outcomes it once also rendered moved to {@link OrientRenderer} when
 * {@code examine} (which shares the orient opening but renders an item, not a scene) arrived — mirroring the
 * presenter-port re-split.
 */
@Component
@ConditionalOnProperty(prefix = "game.terminal", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class CurrentSceneRenderer {

    Console console;

    /**
     * Renders a scene: its name, full description, the sorted list of exit names, then — when any are present —
     * the items on the ground and the NPCs standing here, each on its own line by short description.
     */
    public void renderScene(Scene scene, List<ItemPile> itemsOnGround, List<Npc> npcsPresent) {
        AttributedStringBuilder sb = new AttributedStringBuilder();
        sb.style(AttributedStyle.DEFAULT.foreground(AttributedStyle.YELLOW).bold())
                .append(scene.getName())
                .style(AttributedStyle.DEFAULT)
                .append(System.lineSeparator())
                .append(scene.getFullDescription().strip())
                .append(System.lineSeparator())
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                .append("Exits: ")
                .style(AttributedStyle.DEFAULT)
                .append(exitNames(scene));
        appendItemsOnGround(sb, itemsOnGround);
        appendNpcsPresent(sb, npcsPresent);
        console.write(sb);
    }

    /**
     * Appends the items on the ground, one line per pile (a countable kind's count follows its description),
     * sorted for a stable display order (the persisted collection is unordered, and several items may share a
     * description). Nothing is appended when the ground is empty — the line appears only when there is
     * something to see.
     */
    private static void appendItemsOnGround(AttributedStringBuilder sb, List<ItemPile> itemsOnGround) {
        if (itemsOnGround.isEmpty()) {
            return;
        }
        sb.append(System.lineSeparator())
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                .append("On the ground:")
                .style(AttributedStyle.DEFAULT);
        itemsOnGround.stream()
                .map(ItemRenderer::pileLine)
                .sorted(Comparator.naturalOrder())
                .forEach(line -> sb.append(System.lineSeparator()).append("  ").append(line));
    }

    /**
     * Appends the NPCs standing in the scene, each on its own line, sorted by short description for a stable
     * display order (the persisted collection is unordered, and several NPCs may share a description). Nothing
     * is appended when none are present — the line appears only when there is someone to see.
     */
    private static void appendNpcsPresent(AttributedStringBuilder sb, List<Npc> npcsPresent) {
        if (npcsPresent.isEmpty()) {
            return;
        }
        sb.append(System.lineSeparator())
                .style(AttributedStyle.DEFAULT.foreground(AttributedStyle.CYAN))
                .append("Also here:")
                .style(AttributedStyle.DEFAULT);
        npcsPresent.stream()
                .map(Npc::getShortDescription)
                .sorted(Comparator.naturalOrder())
                .forEach(description -> sb.append(System.lineSeparator()).append("  ").append(description));
    }

    /** Exit names, sorted for a stable display order (the persisted collection is unordered). */
    private static String exitNames(Scene scene) {
        if (scene.getExits().isEmpty()) {
            return "none";
        }
        return scene.getExits().stream()
                .map(Exit::getName)
                .sorted(Comparator.naturalOrder())
                .collect(Collectors.joining(", "));
    }
}
