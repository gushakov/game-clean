package com.github.gameclean.infrastructure.terminal.command;

import lombok.AccessLevel;
import lombok.Value;
import lombok.experimental.FieldDefaults;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Turns a raw input line into a {@link Command} intent — a tokenizer plus a small command <em>registry</em>.
 * Each verb is registered with a single factory that inspects the argument tokens and returns the command it
 * builds, or {@code null} when those arguments do not fit the verb (the line then becomes an
 * {@link UnknownCommand}). Adding a command, a synonym, or an extra arity is one {@link #register} line, which
 * is the whole point: the language is programmable from one place, with no parser-generator machinery for what
 * is still a {@code verb [words]} grammar. The seam is intentionally shaped so a richer grammar (ANTLR or
 * otherwise) could replace this class without touching the console controller or the core.
 *
 * <p>Two shapes go beyond the plain "verb + fixed arity" form, both driven by {@code examine}:
 * <ul>
 *   <li><b>A verb with several arities.</b> {@code look} alone means "look around" ({@link LookCommand}); with a
 *       target it means "examine that" ({@link ExamineCommand}). One factory branches on the argument count.</li>
 *   <li><b>The remainder as one argument.</b> {@code look <words>} / {@code examine <words>} take the whole
 *       remainder of the line as a single target ("rusty sword"), since a thing's description can be
 *       multi-word — unlike {@code move <exit>}, whose single token is an exit name.</li>
 *   <li><b>A leading quantity.</b> {@code take 3 coins} / {@code drop 2 coins}: a positive integer followed by more
 *       words is how many the player asked for, and the plural ending of the last word is dropped so the target
 *       still matches a singular description (see {@link #quantified}).</li>
 * </ul>
 *
 * <p>A line that is a single positive integer is a {@link SelectCommand} (a menu pick) regardless of the verb
 * registry — its <em>meaning</em> depends on context the console holds, but its <em>shape</em> is recognised
 * here. Anything else that matches no verb (or whose arguments no factory accepts) becomes an
 * {@link UnknownCommand} carrying the original input; blank input yields no command at all.
 */
@Component
@ConditionalOnProperty(prefix = "game.terminal", name = "enabled", havingValue = "true")
@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)
public class CommandParser {

    /** A verb's factory: build a command from the argument tokens, or return {@code null} if they do not fit. */
    @FunctionalInterface
    private interface CommandFactory {
        Command create(List<String> args);
    }

    Map<String, CommandFactory> registry = new HashMap<>();

    public CommandParser() {
        // 'look' alone looks around; 'look <words>' examines the described target.
        register("look", args -> args.isEmpty() ? new LookCommand() : new ExamineCommand(joinRemainder(args)));
        // 'examine'/'x' always take a target; bare 'examine' does not fit (falls through to unknown).
        register("examine", args -> args.isEmpty() ? null : new ExamineCommand(joinRemainder(args)));
        register("x", args -> args.isEmpty() ? null : new ExamineCommand(joinRemainder(args)));
        // 'take'/'get' take the described target as the line remainder (multi-word), like 'examine' — or,
        // with a 'from', an item out of a container: two intents sharing a verb, split by token shape.
        register("take", CommandParser::takeCommand);
        register("get", CommandParser::takeCommand);
        // 'drop'/'put' take the described target as the line remainder (multi-word), like 'take', with the same
        // optional leading quantity. 'put' additionally splits on an 'in'/'into' into the two-fragment
        // put-into form — two intents sharing a verb, split by token shape, like 'take' and its 'from'.
        register("drop", CommandParser::dropCommand);
        register("put", CommandParser::putCommand);
        // 'hit' is two intents sharing a verb, split by token shape (parsing is this adapter's job): bare
        // 'hit' and the idiomatic 'hit me' are blackjack card talk; any other remainder designates an NPC
        // to strike, multi-word like 'take'.
        register("hit", args -> {
            if (args.isEmpty() || joinRemainder(args).equalsIgnoreCase("me")) {
                return new HitCardCommand();
            }
            return new HitCommand(joinRemainder(args));
        });
        // 'talk'/'speak' address an NPC by description, the remainder as the target like 'hit <target>'. An
        // idiomatic leading 'to'/'with' ('talk to the wanderer') is dropped — the preposition is grammar, not
        // designation. Bare 'talk' (or a bare preposition) names no one and falls through to unknown.
        register("talk", CommandParser::talkCommand);
        register("speak", CommandParser::talkCommand);
        // 'buy'/'rent' name a ware on offer in the scene, the remainder as the target like 'take <target>' —
        // the two verbs are plain synonyms (you rent a room and buy a key with the same word). Bare 'buy'
        // names nothing and falls through to unknown.
        register("buy", args -> args.isEmpty() ? null : new BuyCommand(joinRemainder(args)));
        register("rent", args -> args.isEmpty() ? null : new BuyCommand(joinRemainder(args)));
        // Mini-game verbs. 'play' sits down at the table; 'stand'/'stay' and 'game'/'table' continue an armed
        // blackjack conversation (unarmed they fold into guidance). All argument-free.
        register("play", args -> args.isEmpty() ? new PlayCommand() : null);
        register("stand", args -> args.isEmpty() ? new StandCommand() : null);
        register("stay", args -> args.isEmpty() ? new StandCommand() : null);
        register("game", args -> args.isEmpty() ? new GameStandingCommand() : null);
        register("table", args -> args.isEmpty() ? new GameStandingCommand() : null);
        // 'inventory'/'i' review the player's keeping; they take no argument.
        register("inventory", args -> args.isEmpty() ? new InventoryCommand() : null);
        register("i", args -> args.isEmpty() ? new InventoryCommand() : null);
        // 'move'/'go' take exactly one exit-name token.
        register("move", args -> args.size() == 1 ? new MoveCommand(args.get(0)) : null);
        register("go", args -> args.size() == 1 ? new MoveCommand(args.get(0)) : null);
        register("now", args -> args.isEmpty() ? new TimeCommand() : null);
        register("time", args -> args.isEmpty() ? new TimeCommand() : null);
        register("bye", args -> args.isEmpty() ? new QuitCommand() : null);
        register("quit", args -> args.isEmpty() ? new QuitCommand() : null);
    }

    /**
     * @return the parsed command, or empty when the line is blank (a no-op the console skips).
     */
    public Optional<Command> parse(String line) {
        if (line == null) {
            return Optional.empty();
        }
        String stripped = line.strip();
        if (stripped.isEmpty()) {
            return Optional.empty();
        }
        String[] tokens = stripped.split("\\s+");

        // A bare positive integer is a menu selection — its meaning depends on context the console holds.
        if (tokens.length == 1 && isMenuNumber(tokens[0])) {
            return Optional.of(new SelectCommand(Integer.parseInt(tokens[0])));
        }

        String verb = tokens[0].toLowerCase(Locale.ROOT);
        List<String> args = Arrays.asList(tokens).subList(1, tokens.length);

        CommandFactory factory = registry.get(verb);
        if (factory != null) {
            Command command = factory.create(args);
            if (command != null) {
                return Optional.of(command);
            }
        }
        return Optional.of(new UnknownCommand(stripped));
    }

    private void register(String verb, CommandFactory factory) {
        registry.put(verb, factory);
    }

    /**
     * {@code take}/{@code get}: without a {@code from} the whole remainder is one ground target; with one, the
     * remainder is split on its <em>last</em> standalone {@code from} into the item and the container to take
     * it out of ({@code take the ring from the corpse}). A {@code from} with nothing on one side of it names
     * half a command and fits neither form (unknown). The split is purely lexical — a ground item whose own
     * description contains the word would be read as a take-from; none is authored, and the grammar stays a
     * {@code verb [words]} one.
     *
     * <p>A leading quantity ({@code take 3 coins}) makes a counted ground take. With a {@code from} as well it
     * fits neither form: taking a number of things out of a container is not offered yet, and dropping the count
     * silently would take fewer than the player asked for.
     */
    private static Command takeCommand(List<String> args) {
        if (args.isEmpty()) {
            return null;
        }
        if (hasLeadingQuantity(args)) {
            Quantified quantified = quantified(args);
            if (quantified == null || containsFrom(quantified.getWords())) {
                return null;
            }
            return new TakeCommand(joinRemainder(quantified.getWords()), quantified.getQuantity());
        }
        int from = -1;
        for (int i = 0; i < args.size(); i++) {
            if (args.get(i).equalsIgnoreCase("from")) {
                from = i;
            }
        }
        if (from < 0) {
            return new TakeCommand(joinRemainder(args));
        }
        if (from == 0 || from == args.size() - 1) {
            return null;
        }
        return new TakeFromCommand(
                joinRemainder(args.subList(0, from)), joinRemainder(args.subList(from + 1, args.size())));
    }

    /**
     * {@code drop}/{@code put}: the whole remainder is the carried target, optionally preceded by a quantity
     * ({@code drop 2 coins}).
     */
    private static Command dropCommand(List<String> args) {
        if (args.isEmpty()) {
            return null;
        }
        if (hasLeadingQuantity(args)) {
            Quantified quantified = quantified(args);
            return quantified == null
                    ? null
                    : new DropCommand(joinRemainder(quantified.getWords()), quantified.getQuantity());
        }
        return new DropCommand(joinRemainder(args));
    }

    /**
     * {@code put}: two intents sharing a verb, split by token shape — {@code take}'s {@code from} in a new
     * guise. Without a standalone {@code in}/{@code into} the whole remainder is the carried target and the
     * line is the idiomatic {@code drop} ({@code put 2 coins} means {@code drop 2 coins}, its plural handling
     * and all); with one, the remainder (after any leading quantity) is split on its <em>last</em> such
     * preposition into the item and the destination container ({@code put 3 gold into chest} — the counted form
     * the bare {@code take … from …} deliberately refuses, because putting N of a kind in is exactly what
     * stacking is for). In the counted two-fragment form the count designates the <em>item</em>, so it is the
     * word before the preposition that sheds the plural ending ("3 copper coins into chest" counts
     * "copper coin"), where {@code drop}'s whole-remainder shape drops it from the last word. A preposition
     * with nothing on one side of it names half a command and fits neither form (unknown). The split is purely
     * lexical — a description containing the word would be read as a split; none is authored, and the grammar
     * stays a {@code verb [words]} one.
     */
    private static Command putCommand(List<String> args) {
        if (args.isEmpty()) {
            return null;
        }
        if (!hasLeadingQuantity(args)) {
            int preposition = lastPutPreposition(args);
            return preposition < 0
                    ? new DropCommand(joinRemainder(args))
                    : putIntoCommand(new ArrayList<>(args), preposition, 1);
        }
        if (!isMenuNumber(args.getFirst())) {
            return null;
        }
        int quantity = Integer.parseInt(args.getFirst());
        List<String> words = new ArrayList<>(args.subList(1, args.size()));
        int preposition = lastPutPreposition(words);
        if (preposition < 0) {
            // The plain 'drop [n] <target>' shape, plural handling included (the guard above is its own).
            return new DropCommand(joinRemainder(quantified(args).getWords()), quantity);
        }
        return putIntoCommand(words, preposition, quantity);
    }

    /**
     * The two-fragment form from the counted-or-plain words and the index of their last put preposition:
     * half-empty halves fit neither side and return {@code null} (unknown); a counted designation sheds one
     * trailing {@code s} from the <em>item</em> half's last word — the word before the preposition — the way
     * {@code drop} sheds it from its whole remainder's.
     */
    private static Command putIntoCommand(List<String> words, int preposition, int quantity) {
        if (preposition == 0 || preposition == words.size() - 1) {
            return null;
        }
        String countedWord = words.get(preposition - 1);
        if (quantity > 1 && countedWord.length() > 1
                && (countedWord.endsWith("s") || countedWord.endsWith("S"))) {
            words.set(preposition - 1, countedWord.substring(0, countedWord.length() - 1));
        }
        return new PutIntoCommand(
                joinRemainder(words.subList(0, preposition)),
                joinRemainder(words.subList(preposition + 1, words.size())),
                quantity);
    }

    /** The index of the last standalone {@code in}/{@code into} token, or {@code -1} — the {@code from} shape. */
    private static int lastPutPreposition(List<String> words) {
        int index = -1;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (word.equalsIgnoreCase("in") || word.equalsIgnoreCase("into")) {
                index = i;
            }
        }
        return index;
    }

    /** The words after a leading quantity, and the quantity itself. */
    @Value
    private static class Quantified {
        int quantity;
        List<String> words;
    }

    /** Whether the arguments open with an all-digits token followed by at least one more word. */
    private static boolean hasLeadingQuantity(List<String> args) {
        String first = args.getFirst();
        return args.size() > 1 && !first.isEmpty() && first.chars().allMatch(Character::isDigit);
    }

    /**
     * Splits off a leading quantity. The count has the shape of a menu number (a short positive integer); a
     * {@code 0} or an over-long number fits no command, so the line falls through to unknown, the shape being
     * the parser's question and the count's sufficiency the use case's. When more than one is asked for, the
     * last word loses one trailing {@code s}: "3 coins" designates "coin", which the singular description
     * "A copper coin." contains. Dropping a letter only widens a substring match ("glass" still matches as
     * "glas"); an irregular plural ("loaves") is not recognised.
     *
     * @return the quantity and the remaining words, or {@code null} when the count is not a positive number
     */
    private static Quantified quantified(List<String> args) {
        if (!isMenuNumber(args.getFirst())) {
            return null;
        }
        int quantity = Integer.parseInt(args.getFirst());
        List<String> words = new ArrayList<>(args.subList(1, args.size()));
        if (quantity > 1) {
            String last = words.getLast();
            if (last.length() > 1 && (last.endsWith("s") || last.endsWith("S"))) {
                words.set(words.size() - 1, last.substring(0, last.length() - 1));
            }
        }
        return new Quantified(quantity, words);
    }

    /** Whether a standalone {@code from} appears among the words. */
    private static boolean containsFrom(List<String> words) {
        return words.stream().anyMatch(word -> word.equalsIgnoreCase("from"));
    }

    /**
     * {@code talk}/{@code speak} with an optional leading preposition: drops a first {@code to}/{@code with}
     * token, then takes the rest as the multi-word target; nothing left ⇒ no command (unknown).
     */
    private static Command talkCommand(List<String> args) {
        List<String> target = args;
        if (!target.isEmpty()
                && (target.getFirst().equalsIgnoreCase("to") || target.getFirst().equalsIgnoreCase("with"))) {
            target = target.subList(1, target.size());
        }
        return target.isEmpty() ? null : new TalkCommand(joinRemainder(target));
    }

    /**
     * Joins the argument tokens back into one target phrase (whitespace collapsed to single spaces), dropping
     * one leading article — {@code the}, {@code a} or {@code an} — when something follows it:
     * {@code take the dagger} / {@code buy a room} designate "dagger" / "room". The article is grammar, not
     * designation: left in, it would defeat the domain's substring match against a short description that
     * begins "A …". A bare article is kept as the (nonsense) target it is, so the player is told nothing
     * matches rather than nothing was typed.
     */
    private static String joinRemainder(List<String> args) {
        List<String> target = args;
        if (target.size() > 1 && isArticle(target.getFirst())) {
            target = target.subList(1, target.size());
        }
        return String.join(" ", target);
    }

    /** Whether the token is one of the English articles the target phrase may begin with. */
    private static boolean isArticle(String token) {
        return token.equalsIgnoreCase("the") || token.equalsIgnoreCase("a") || token.equalsIgnoreCase("an");
    }

    /** A short, all-digits token that parses to a strictly positive int — a 1-based menu pick. */
    private static boolean isMenuNumber(String token) {
        if (token.isEmpty() || token.length() > 9 || !token.chars().allMatch(Character::isDigit)) {
            return false;
        }
        return Integer.parseInt(token) >= 1;
    }
}
