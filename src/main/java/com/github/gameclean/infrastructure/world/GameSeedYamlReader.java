package com.github.gameclean.infrastructure.world;

import com.github.gameclean.core.port.seed.ContainsEntry;
import com.github.gameclean.core.port.seed.ExitEntry;
import com.github.gameclean.core.port.seed.GameSeed;
import com.github.gameclean.core.port.seed.ItemEntry;
import com.github.gameclean.core.port.seed.NpcEntry;
import com.github.gameclean.core.port.seed.OfferEntry;
import com.github.gameclean.core.port.seed.SceneEntry;
import com.github.gameclean.core.port.seed.SpawnEntry;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads the authored seed YAML and assembles the {@link GameSeed} carrier. A deliberately dumb boundary
 * translator: it parses YAML into plain maps/lists and hand-maps them to the {@link SceneEntry} /
 * {@link ExitEntry} / {@link ItemEntry} / {@link SpawnEntry} DTOs (which live in {@code core.port.seed},
 * the seed-source port's return contract). It knows nothing of the domain model — no {@code Scene}, no
 * {@code ItemId} — so the validity gate stays where it belongs (the domain constructors, driven by the
 * use case).
 *
 * <p>It does, however, normalize the <em>authoring syntax</em> the way a parser should: a {@code "scn2, scn3"}
 * spawn-scene list is split into entries, and a {@code "12/50"} chance fraction is split into its numerator
 * and denominator. That split is syntactic — the resulting numbers may still be <em>domain</em>-invalid
 * (e.g. a zero denominator), which the use-case gate rejects as a presented outcome. A fraction that is not
 * two integers is a malformed authored file and fails fast here, like malformed YAML.
 *
 * <p>The scenes and items come from the file; the starting scene id is supplied by the caller (from
 * configuration). SnakeYAML is loaded with a {@link SafeConstructor}, the recommended safe-loading mode.
 *
 * <p>A {@code @Component} so the {@link GameSeeder} can inject it; tests instantiate it directly with
 * {@code new} to play the driving adapter's role in isolation — both work because it is stateless.
 */
@Component
public class GameSeedYamlReader {

    /**
     * Parses the given YAML stream and assembles the full game seed. The document may carry top-level
     * {@code scenes:}, {@code items:} and {@code npcs:} sequences; any absent yields an empty list.
     *
     * @param yamlStream         the authored seed document
     * @param startingSceneId    the configured starting scene id (not read from the file)
     * @param playerMaxHitPoints the configured player's max hit points (not read from the file)
     * @return the assembled {@link GameSeed} (never null)
     */
    public GameSeed read(InputStream yamlStream, String startingSceneId, int playerMaxHitPoints) {
        Objects.requireNonNull(yamlStream, "yaml stream must not be null");

        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        Map<String, Object> root = yaml.load(yamlStream);

        return new GameSeed(
                parseScenes(root), startingSceneId, playerMaxHitPoints, parseItems(root), parseNpcs(root));
    }

    private static List<SceneEntry> parseScenes(Map<String, Object> root) {
        if (root == null || root.get("scenes") == null) {
            return List.of();
        }
        List<SceneEntry> scenes = new ArrayList<>();
        for (Map<String, Object> sceneNode : asListOfMaps(root.get("scenes"))) {
            scenes.add(toSceneEntry(sceneNode));
        }
        return scenes;
    }

    private static List<ItemEntry> parseItems(Map<String, Object> root) {
        if (root == null || root.get("items") == null) {
            return List.of();
        }
        List<ItemEntry> items = new ArrayList<>();
        for (Map<String, Object> itemNode : asListOfMaps(root.get("items"))) {
            items.add(toItemEntry(itemNode));
        }
        return items;
    }

    private static List<NpcEntry> parseNpcs(Map<String, Object> root) {
        if (root == null || root.get("npcs") == null) {
            return List.of();
        }
        List<NpcEntry> npcs = new ArrayList<>();
        for (Map<String, Object> npcNode : asListOfMaps(root.get("npcs"))) {
            npcs.add(toNpcEntry(npcNode));
        }
        return npcs;
    }

    private static SceneEntry toSceneEntry(Map<String, Object> node) {
        List<ExitEntry> exits = new ArrayList<>();
        Object exitsNode = node.get("exits");
        if (exitsNode != null) {
            for (Map<String, Object> exitNode : asListOfMaps(exitsNode)) {
                // The lock and its refusal line stay null when unauthored (an ordinary exit — authored absence).
                exits.add(new ExitEntry(
                        asString(exitNode.get("name")),
                        asString(exitNode.get("target")),
                        asString(exitNode.get("lock")),
                        asString(exitNode.get("lockedDescription"))));
            }
        }
        return new SceneEntry(
                asString(node.get("id")),
                asString(node.get("name")),
                asString(node.get("shortDescription")),
                asString(node.get("fullDescription")),
                exits,
                parseCommaList(asString(node.get("mini-games"))));
    }

    private static ItemEntry toItemEntry(Map<String, Object> node) {
        Object spawnNode = node.get("spawn");
        SpawnEntry spawn = spawnNode == null ? null : toSpawnEntry(asMap(spawnNode));
        return new ItemEntry(
                asString(node.get("id")),
                asString(node.get("shortDescription")),
                asString(node.get("fullDescription")),
                asBoolean(node.get("container")),
                asOptionalBoolean(node.get("portable")),
                parseContains(node.get("contains")),
                spawn,
                // An unauthored countable flag is authored absence: instances stay individual items (asBoolean).
                asBoolean(node.get("countable")),
                // The lock handle stays null when unauthored (the item opens nothing — authored absence).
                asString(node.get("opens")),
                // An unauthored currency flag is authored absence: an item is ordinary property (asBoolean).
                asBoolean(node.get("currency")));
    }

    /**
     * Parses an item's authored {@code contains:} sequence — one {@code {item, chance}} entry per possible
     * content — into {@link ContainsEntry} carriers; an absent key stays {@code null} (authored absence, the
     * same convention as an absent {@code spawn:}). The chance fraction is split syntactically here, like the
     * spawn chance; whether the referenced item resolves is the use-case gate's business.
     */
    private static List<ContainsEntry> parseContains(Object node) {
        if (node == null) {
            return null;
        }
        List<ContainsEntry> contains = new ArrayList<>();
        for (Map<String, Object> containsNode : asListOfMaps(node)) {
            int[] chance = parseChance(asString(containsNode.get("chance")));
            contains.add(new ContainsEntry(asString(containsNode.get("item")), chance[0], chance[1]));
        }
        return contains;
    }

    private static NpcEntry toNpcEntry(Map<String, Object> node) {
        Object spawnNode = node.get("spawn");
        SpawnEntry spawn = spawnNode == null ? null : toSpawnEntry(asMap(spawnNode));
        int[] moveChance = parseChance(asString(node.get("moveChance")));
        int[] attackChance = parseChance(asString(node.get("attackChance")));
        return new NpcEntry(
                asString(node.get("id")),
                asString(node.get("shortDescription")),
                asString(node.get("fullDescription")),
                spawn,
                moveChance[0],
                moveChance[1],
                attackChance[0],
                attackChance[1],
                asInt(node.get("hitPoints"), "npc hit points"),
                // The corpse ref stays null when unauthored (the NPC leaves no corpse — authored absence,
                // like an absent spawn); whether it resolves is the use-case gate's business.
                asString(node.get("corpse")),
                // The sayings are an optional YAML sequence of lines; absent yields the empty list (the NPC has
                // nothing to say). Each line is carried raw — non-blankness is the template's gate.
                asListOfStrings(node.get("sayings")),
                // The offers are an optional YAML sequence of entries; absent yields the empty list (the NPC sells
                // nothing). Each entry is carried raw — its shape and the uniqueness of its handles are the
                // template's gate, and that its item resolves is the use case's inter-template rule.
                parseOffers(node.get("offers")));
    }

    /**
     * Parses an NPC's authored {@code offers:} sequence — one {@code {id, name, price, item}} entry per thing for
     * sale — into {@link OfferEntry} carriers; an absent key stays the empty list (authored absence, the same
     * convention as an absent {@code sayings:}). The price is a required scalar of the entry, read like an NPC's
     * {@code hitPoints}: an entry the author wrote is an entry the author meant, so a missing or non-numeric price
     * is a malformed file, failing fast here. A price below one coin, by contrast, is domain-invalid and stays the
     * {@code Offer} gate's.
     */
    private static List<OfferEntry> parseOffers(Object node) {
        if (node == null) {
            return List.of();
        }
        List<OfferEntry> offers = new ArrayList<>();
        for (Map<String, Object> offerNode : asListOfMaps(node)) {
            offers.add(new OfferEntry(
                    asString(offerNode.get("id")),
                    asString(offerNode.get("name")),
                    asInt(offerNode.get("price"), "npc offer price"),
                    asString(offerNode.get("item"))));
        }
        return offers;
    }

    /**
     * Reads an optional YAML sequence of scalars ({@code sayings:}) as trimmed strings in authored order;
     * null yields an empty list. Non-string scalars (a bare number) are tolerated via {@code toString}, the way
     * {@code asInt} tolerates quoted numbers.
     */
    private static List<String> asListOfStrings(Object node) {
        if (node == null) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (Object value : (List<?>) node) {
            values.add(value == null ? null : value.toString().strip());
        }
        return values;
    }

    private static SpawnEntry toSpawnEntry(Map<String, Object> node) {
        List<String> scenes = parseCommaList(asString(node.get("scenes")));
        int[] chance = parseChance(asString(node.get("chance")));
        int max = asInt(node.get("max"), "spawn max");
        return new SpawnEntry(scenes, chance[0], chance[1], max);
    }

    /**
     * Splits a comma-separated authoring list ({@code "scn2, scn3"} spawn scenes, {@code "blackjack"}
     * mini-games) into trimmed, non-empty entries; null/blank yields an empty list.
     */
    private static List<String> parseCommaList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::strip)
                .filter(token -> !token.isEmpty())
                .toList();
    }

    /** Splits a {@code "12/50"} authoring fraction into {@code [numerator, denominator]}. */
    private static int[] parseChance(String value) {
        String[] parts = Objects.requireNonNull(value, "chance must not be null").split("/");
        if (parts.length != 2) {
            throw new IllegalArgumentException(
                    "malformed chance '%s'; expected 'numerator/denominator'".formatted(value));
        }
        return new int[]{Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip())};
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asListOfMaps(Object node) {
        return (List<Map<String, Object>>) node;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object node) {
        return (Map<String, Object>) node;
    }

    private static boolean asBoolean(Object value) {
        // An absent flag is authored absence — false. SafeConstructor yields a Boolean for YAML booleans;
        // a quoted "true" arrives as a String, tolerated the same way asInt tolerates quoted numbers.
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(value.toString().strip());
    }

    /**
     * A boolean whose absence must stay visible ({@code null}), because the gate applies a kind-sensitive
     * default — unlike {@link #asBoolean}, which folds absence into {@code false}.
     */
    private static Boolean asOptionalBoolean(Object value) {
        return value == null ? null : asBoolean(value);
    }

    private static int asInt(Object value, String what) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(Objects.requireNonNull(value, what + " must not be null").toString().strip());
    }

    private static String asString(Object value) {
        // YAML scalars come back as Strings under SafeConstructor; trim block-scalar trailing
        // newlines so multi-line descriptions arrive clean.
        return value == null ? null : value.toString().strip();
    }
}
