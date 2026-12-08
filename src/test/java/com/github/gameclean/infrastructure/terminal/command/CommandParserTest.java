package com.github.gameclean.infrastructure.terminal.command;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for the tokenizer + command registry. No Spring, no terminal — just string in, intent
 * out. Covers the registered verbs, synonyms, case- and whitespace-insensitivity, blank input, and
 * the unknown / wrong-arity fall-throughs.
 */
class CommandParserTest {

    private final CommandParser parser = new CommandParser();

    @Test
    void parses_bare_look_into_a_look_command() {
        assertThat(parser.parse("look")).contains(new LookCommand());
    }

    @Test
    void is_case_and_whitespace_insensitive() {
        assertThat(parser.parse("  LOOK  ")).contains(new LookCommand());
    }

    @Test
    void parses_look_with_a_target_into_an_examine_command() {
        assertThat(parser.parse("look dagger")).contains(new ExamineCommand("dagger"));
    }

    @Test
    void parses_examine_and_its_x_synonym_carrying_the_target() {
        assertThat(parser.parse("examine dagger")).contains(new ExamineCommand("dagger"));
        assertThat(parser.parse("x dagger")).contains(new ExamineCommand("dagger"));
    }

    @Test
    void takes_the_whole_remainder_as_a_multi_word_target() {
        assertThat(parser.parse("look rusty sword")).contains(new ExamineCommand("rusty sword"));
        assertThat(parser.parse("examine  rusty   sword")).contains(new ExamineCommand("rusty sword"));
    }

    @Test
    void bare_examine_without_a_target_is_unknown() {
        assertThat(parser.parse("examine")).contains(new UnknownCommand("examine"));
    }

    @Test
    void parses_take_and_its_get_synonym_carrying_the_target() {
        assertThat(parser.parse("take dagger")).contains(new TakeCommand("dagger"));
        assertThat(parser.parse("get rusty sword")).contains(new TakeCommand("rusty sword"));
    }

    @Test
    void take_with_a_from_splits_into_the_item_and_the_container_to_take_it_out_of() {
        assertThat(parser.parse("take ring from corpse")).contains(new TakeFromCommand("ring", "corpse"));
        assertThat(parser.parse("get silver ring FROM hooded wanderer"))
                .contains(new TakeFromCommand("silver ring", "hooded wanderer"));
        // The article is dropped on both halves, as for every described target.
        assertThat(parser.parse("take the ring from the corpse")).contains(new TakeFromCommand("ring", "corpse"));
        // The split is on the LAST standalone 'from'.
        assertThat(parser.parse("take letter from home from chest"))
                .contains(new TakeFromCommand("letter from home", "chest"));
    }

    @Test
    void take_with_a_from_missing_either_half_is_unknown() {
        assertThat(parser.parse("take from corpse")).contains(new UnknownCommand("take from corpse"));
        assertThat(parser.parse("take ring from")).contains(new UnknownCommand("take ring from"));
        assertThat(parser.parse("take from")).contains(new UnknownCommand("take from"));
    }

    @Test
    void parses_drop_and_its_put_synonym_carrying_the_target() {
        assertThat(parser.parse("drop dagger")).contains(new DropCommand("dagger"));
        assertThat(parser.parse("put rusty sword")).contains(new DropCommand("rusty sword"));
    }

    @Test
    void parses_put_with_an_in_or_into_as_the_two_fragment_put_into_intent() {
        assertThat(parser.parse("put ring in chest")).contains(new PutIntoCommand("ring", "chest"));
        assertThat(parser.parse("put silver ring into oak chest"))
                .contains(new PutIntoCommand("silver ring", "oak chest"));
        // The articles are dropped on both halves, as for every described target.
        assertThat(parser.parse("put the ring into the chest")).contains(new PutIntoCommand("ring", "chest"));
        // The split is on the LAST standalone preposition — the 'take … from' shape.
        assertThat(parser.parse("put map in chest in corner")).contains(new PutIntoCommand("map in chest", "corner"));
        // A counted put into — the counted form 'take … from' refuses, because putting N of a kind in is stacking's own use.
        assertThat(parser.parse("put 3 gold into chest")).contains(new PutIntoCommand("gold", "chest", 3));
        assertThat(parser.parse("put 2 copper coins into oak chest"))
                .contains(new PutIntoCommand("copper coin", "oak chest", 2));
        // The count designates the item: the plural ending is shed from the word before the preposition, never the container's.
        assertThat(parser.parse("put 2 copper coins into oak chests"))
                .contains(new PutIntoCommand("copper coin", "oak chests", 2));
        // 'in'/'into' as a verb survive the split: only standalone preposition tokens split.
        assertThat(parser.parse("put coin in the chest")).contains(new PutIntoCommand("coin", "chest"));
    }

    @Test
    void put_with_a_preposition_missing_either_half_is_unknown() {
        assertThat(parser.parse("put into chest")).contains(new UnknownCommand("put into chest"));
        assertThat(parser.parse("put ring into")).contains(new UnknownCommand("put ring into"));
        assertThat(parser.parse("put into")).contains(new UnknownCommand("put into"));
        assertThat(parser.parse("put 2 into chest")).contains(new UnknownCommand("put 2 into chest"));
    }

    @Test
    void a_take_or_drop_without_a_typed_quantity_asks_for_one() {
        assertThat(parser.parse("take coin")).contains(new TakeCommand("coin", 1));
        assertThat(parser.parse("drop coin")).contains(new DropCommand("coin", 1));
    }

    @Test
    void a_leading_number_before_a_target_is_the_quantity_and_the_plural_ending_is_dropped() {
        assertThat(parser.parse("take 3 coins")).contains(new TakeCommand("coin", 3));
        assertThat(parser.parse("get 2 copper coins")).contains(new TakeCommand("copper coin", 2));
        assertThat(parser.parse("drop 2 coins")).contains(new DropCommand("coin", 2));
        assertThat(parser.parse("put 2 COINS")).contains(new DropCommand("COIN", 2));
        // A singular target after the number is kept as typed.
        assertThat(parser.parse("take 3 coin")).contains(new TakeCommand("coin", 3));
        // The article after the number is dropped like any leading article.
        assertThat(parser.parse("take 2 the coins")).contains(new TakeCommand("coin", 2));
    }

    @Test
    void a_quantity_of_one_keeps_the_target_as_typed() {
        assertThat(parser.parse("take 1 glass")).contains(new TakeCommand("glass", 1));
    }

    @Test
    void a_zero_or_over_long_quantity_is_unknown() {
        assertThat(parser.parse("take 0 coins")).contains(new UnknownCommand("take 0 coins"));
        assertThat(parser.parse("drop 0 coins")).contains(new UnknownCommand("drop 0 coins"));
        assertThat(parser.parse("take 1234567890 coins")).contains(new UnknownCommand("take 1234567890 coins"));
    }

    @Test
    void a_lone_number_after_take_is_a_target_not_a_quantity() {
        assertThat(parser.parse("take 3")).contains(new TakeCommand("3", 1));
    }

    @Test
    void a_quantity_with_a_from_is_unknown_rather_than_silently_taking_one() {
        assertThat(parser.parse("take 3 coins from corpse")).contains(new UnknownCommand("take 3 coins from corpse"));
    }

    @Test
    void bare_take_or_drop_without_a_target_is_unknown() {
        assertThat(parser.parse("take")).contains(new UnknownCommand("take"));
        assertThat(parser.parse("drop")).contains(new UnknownCommand("drop"));
    }

    @Test
    void parses_inventory_and_its_i_synonym() {
        assertThat(parser.parse("inventory")).contains(new InventoryCommand());
        assertThat(parser.parse("i")).contains(new InventoryCommand());
    }

    @Test
    void inventory_with_an_argument_is_unknown() {
        assertThat(parser.parse("inventory dagger")).contains(new UnknownCommand("inventory dagger"));
        assertThat(parser.parse("i dagger")).contains(new UnknownCommand("i dagger"));
    }

    @Test
    void parses_a_bare_positive_integer_into_a_select_command() {
        assertThat(parser.parse("2")).contains(new SelectCommand(2));
        assertThat(parser.parse("  10 ")).contains(new SelectCommand(10));
    }

    @Test
    void zero_and_non_numeric_are_not_selections() {
        // 0 is not a 1-based menu pick; it is not a verb either, so it falls through to unknown.
        assertThat(parser.parse("0")).contains(new UnknownCommand("0"));
        assertThat(parser.parse("-1")).contains(new UnknownCommand("-1"));
        assertThat(parser.parse("2 3")).contains(new UnknownCommand("2 3"));
    }

    @Test
    void parses_move_and_its_go_synonym_carrying_the_exit_name() {
        assertThat(parser.parse("move east")).contains(new MoveCommand("east"));
        assertThat(parser.parse("go east")).contains(new MoveCommand("east"));
    }

    @Test
    void move_without_an_exit_is_unknown_this_round() {
        // 'move' takes exactly one argument; bare 'move' fails the arity check.
        assertThat(parser.parse("move")).contains(new UnknownCommand("move"));
    }

    @Test
    void hit_splits_by_token_shape_between_combat_and_card_talk() {
        // A remainder designates an NPC to strike (multi-word, like 'take')...
        assertThat(parser.parse("hit goblin")).contains(new HitCommand("goblin"));
        assertThat(parser.parse("hit hooded wanderer")).contains(new HitCommand("hooded wanderer"));
        // ...while bare 'hit' and the idiomatic 'hit me' ask the dealer for a card.
        assertThat(parser.parse("hit")).contains(new HitCardCommand());
        assertThat(parser.parse("hit me")).contains(new HitCardCommand());
        assertThat(parser.parse("hit ME")).contains(new HitCardCommand());
    }

    @Test
    void parses_play_without_an_argument() {
        assertThat(parser.parse("play")).contains(new PlayCommand());
        assertThat(parser.parse("play blackjack")).contains(new UnknownCommand("play blackjack"));
    }

    @Test
    void parses_stand_and_its_stay_synonym() {
        assertThat(parser.parse("stand")).contains(new StandCommand());
        assertThat(parser.parse("stay")).contains(new StandCommand());
        assertThat(parser.parse("stand up")).contains(new UnknownCommand("stand up"));
    }

    @Test
    void parses_game_and_its_table_synonym() {
        assertThat(parser.parse("game")).contains(new GameStandingCommand());
        assertThat(parser.parse("table")).contains(new GameStandingCommand());
    }

    @Test
    void parses_now_and_its_time_synonym_into_a_time_command() {
        assertThat(parser.parse("now")).contains(new TimeCommand());
        assertThat(parser.parse("time")).contains(new TimeCommand());
    }

    @Test
    void parses_bye_and_quit_into_a_quit_command() {
        assertThat(parser.parse("bye")).contains(new QuitCommand());
        assertThat(parser.parse("quit")).contains(new QuitCommand());
    }

    @Test
    void blank_input_yields_no_command() {
        assertThat(parser.parse("")).isEmpty();
        assertThat(parser.parse("   ")).isEmpty();
        assertThat(parser.parse(null)).isEmpty();
    }

    @Test
    void an_unknown_verb_becomes_an_unknown_command_carrying_the_input() {
        assertThat(parser.parse("dance")).contains(new UnknownCommand("dance"));
    }

    @Test
    void a_known_verb_with_unexpected_arity_is_unknown_this_round() {
        // 'move' takes exactly one exit token; two arguments fit no factory form.
        Optional<Command> parsed = parser.parse("move east west");
        assertThat(parsed).contains(new UnknownCommand("move east west"));
    }

    @Test
    void talk_and_speak_take_the_remainder_as_the_target_dropping_a_leading_preposition() {
        assertThat(parser.parse("talk wanderer")).contains(new TalkCommand("wanderer"));
        assertThat(parser.parse("talk hooded wanderer")).contains(new TalkCommand("hooded wanderer"));
        assertThat(parser.parse("speak fishwife")).contains(new TalkCommand("fishwife"));
        // An idiomatic 'to'/'with' is grammar, not designation — dropped, and so is the article after it.
        assertThat(parser.parse("talk to the wanderer")).contains(new TalkCommand("wanderer"));
        assertThat(parser.parse("talk to wanderer")).contains(new TalkCommand("wanderer"));
        assertThat(parser.parse("speak with lamplighter")).contains(new TalkCommand("lamplighter"));
        // The verb and the preposition are case-insensitive; the target keeps its case (matching is the domain's).
        assertThat(parser.parse("TALK TO Wanderer")).contains(new TalkCommand("Wanderer"));
    }

    @Test
    void a_leading_article_is_dropped_from_every_described_target_when_something_follows_it() {
        // "the" is grammar, not designation — across the target verbs, not just talk.
        assertThat(parser.parse("take the rusty dagger")).contains(new TakeCommand("rusty dagger"));
        assertThat(parser.parse("look the chest")).contains(new ExamineCommand("chest"));
        assertThat(parser.parse("hit The wanderer")).contains(new HitCommand("wanderer"));
        assertThat(parser.parse("drop the ring")).contains(new DropCommand("ring"));
        // A bare "the" stays the (nonsense) target it is — nothing follows it to designate.
        assertThat(parser.parse("take the")).contains(new TakeCommand("the"));
    }

    @Test
    void parses_buy_and_its_rent_synonym_carrying_the_ware_target() {
        // The verbs are plain synonyms — you rent a room and buy a key — and the article is grammar, not
        // designation, dropped whenever something follows it (shared joinRemainder with take/hit/talk).
        assertThat(parser.parse("buy room")).contains(new BuyCommand("room"));
        assertThat(parser.parse("rent room")).contains(new BuyCommand("room"));
        assertThat(parser.parse("rent a room")).contains(new BuyCommand("room"));
        assertThat(parser.parse("buy the room")).contains(new BuyCommand("room"));
        assertThat(parser.parse("buy an apple")).contains(new BuyCommand("apple"));
        assertThat(parser.parse("BUY A Room")).contains(new BuyCommand("Room"));
        // A multi-word fragment survives whole — designation is a substring match, not a single word.
        assertThat(parser.parse("buy yesterday's stew")).contains(new BuyCommand("yesterday's stew"));
    }

    @Test
    void bare_buy_or_rent_names_no_ware_and_is_unknown() {
        // No bare 'buy' listing: without a ware the verb is grammar without content, unknown like bare 'take'.
        assertThat(parser.parse("buy")).contains(new UnknownCommand("buy"));
        assertThat(parser.parse("rent")).contains(new UnknownCommand("rent"));
        // And the lone article stays the (nonsense) target it is — nothing follows it to designate.
        assertThat(parser.parse("buy a")).contains(new BuyCommand("a"));
    }

    @Test
    void an_indefinite_article_is_dropped_like_the_definite_one() {
        // The generalization of the article rule reaches the other verbs too, in both genders.
        assertThat(parser.parse("take a dagger")).contains(new TakeCommand("dagger"));
        assertThat(parser.parse("take an apple")).contains(new TakeCommand("apple"));
        assertThat(parser.parse("drop the ring")).contains(new DropCommand("ring"));
    }

    @Test
    void bare_talk_or_a_bare_preposition_names_no_one_and_is_unknown() {
        assertThat(parser.parse("talk")).contains(new UnknownCommand("talk"));
        assertThat(parser.parse("talk to")).contains(new UnknownCommand("talk to"));
        assertThat(parser.parse("speak with")).contains(new UnknownCommand("speak with"));
    }
}
