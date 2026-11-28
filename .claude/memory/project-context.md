# game-clean — project context

> **Charter — current facts, scannable index.**
> This file owns the **quick-reference** view of the project as it exists *today*:
> stack, top-level package layout, entry points, run/test commands, repo workflow,
> and any short fact tables (glossary, use-case index, profile table, key files)
> that earn their place by being scannable.
>
> - Update when a stack version changes, a new top-level package appears, a use
>   case is added or renamed, or a run/test command changes.
> - Do **not** put rationale, history, or architectural discussion here. Those
>   belong in `design-notes.md`.
> - Do **not** put recipes or long-form conventions here. Those belong in
>   `project-context-extended.md`.
> - Do **not** keep a per-issue changelog or "Recent Changes" log here. Change
>   history is git's job; memory holds the distilled current state. See
>   `session-wrap-up.md` §"Memory is not a changelog".

## What this is

Text-based RPG that showcases Clean DDD. Public repo on `github.com`
(`gushakov/game-clean`). Personal pet project, worked on sporadically.

## Stack (intended; not all wired yet)

| Concern | Choice |
|---|---|
| Runtime | Spring Boot (Java) |
| Build | Maven |
| Database | PostgreSQL via project `docker-compose.yaml` |
| Migrations | Flyway — **no ORM** |
| Persistence access | Spring Data JDBC + MapStruct (per persistence module) |
| Mapping | MapStruct |
| Id generation | Domain `Dice` rolls via `core/model/id/Ids` (`ItemId.mint(Dice)`) — no library, no port (was NanoID behind `IdGeneratorOperationsOutputPort`; reclassified to a domain capability, #53) |
| UX | JLine (terminal), `org.jline:jline` 4.1.3 aggregate jar — **decided** (see design-notes) |
| IT isolation | Testcontainers (`org.testcontainers:testcontainers-postgresql`, BOM-managed at 2.0.5 by Boot 4) — ephemeral Postgres per `mvn verify` |

## Repo workflow

- Public GitHub, remote `origin`, default branch `main`, integration branch `dev`.
- `.claude/` is versioned (machine-local `settings.local.json` excluded); keep
  committed content institution-neutral and free of machine setup.
- Standard flow otherwise: `claude/<issue>_*` branch from `dev`, PR `--base dev`.
- Release = PR `dev` → `main` (merge commit). **After each release is merged, back-merge
  `origin/main` into `dev` and push** — otherwise every GitHub merge commit shows up as
  "in `main`, not in `dev`" in branch comparisons, though the trees are identical. When
  `dev` has no new commits it is a plain fast-forward.

## Package layout (Clean DDD)

- `core/` — framework-free. `model/{aggregate}/` (aggregate roots + VOs, shared — `scene/`, `player/`
  (the `Player` aggregate — position + `HitPoints` + optimistic-locking `version` since #66 step 2),
  `item/`, `npc/` (the `Npc` aggregate + `NpcId`/`NpcTemplate`; carries a `hostile` stance + authored `attackChance` since #66 step 2, and a nullable opaque `corpseRef` authored handle since #93), `combat/` (the shared `HitPoints` gauge VO — current/max + clamp-at-zero damage, held by both `Npc` and `Player`), `spawn/` (the shared `SpawnRule` VO, used by item and npc templates), `calendar/`, `clock/`, `daytime/` (`DayPhase`/`DayPhaseSchedule` VOs + the `DayPhaseLog` singleton aggregate),
  `dice/` (the `Dice` domain capability — interface + `AbstractDice`/`SystemDice`/`SeededDice` impls — and the `Chance` VO it rolls; design-notes §4),
  `designation/` (the `Designatable` capability interface — the two facts the `select` dialogue asks of a candidate, implemented by `Item`; #67),
  `blackjack/` (the cards **generic subdomain** as pure VOs — `Suit`/`Rank`/`Card`/`Hand`/`Deck`/`BlackjackRound`/`RoundOutcome`; ArchUnit-confined to itself + `dice/` + the `model/` root + JDK/Lombok — a simulated module boundary, so the package can never name a `PlayerId`; #72),
  `id/` (the `Ids` helper — the model's single knower of the generated-id-body alphabet+length; `ItemId.mint(Dice)` rolls bodies through it, design-notes §2/§4/#53)) plus the `model/` root holding the always-valid construction gate's failure type
  `InvalidDomainObjectError` + the `DomainValidation` helper (constructors/factories throw it; behaviour-method
  arg guards stay plain `Objects.requireNonNull`/NPE — design-notes §2), `port/{operation}/` (output ports — `port/persistence/`, `port/transaction/`, `port/player/`,
  `port/corpse/` (the corpse-blueprint source port — `CorpseBlueprintSourceOperationsOutputPort.loadCorpseBlueprint(ref)` returning the **valid-out** `CorpseBlueprint` carrier + its own error; the first runtime consumer of authored world data, #93),
  `port/ware/` (the ware-template source port — `WareTemplateSourceOperationsOutputPort.loadWareTemplate(itemRef)` returning the **valid-out** `ItemTemplate` + its own error; the purchase-time consumer of authored world data, #119),
  `port/npccommands/` (the NPC command channel's driven port — `NpcCommandsOutputPort.dispatchStrike`/`dispatchWander`; the port methods ARE the core-side command vocabulary, #66),
  `port/seed/`, `port/calendar/` (calendar-source port + error), `port/daytime/`
  (day-phase-schedule source port + error), `port/clock/`
  (time-source port) — the seed package holds the seed-source port and the
  `GameSeed`/`*Entry` carriers it returns; the day-phase-log repository port lives in `port/persistence/` with the other repos), `usecase/{summarygoal}/` (use-case class + its input and presenter ports;
  a reusable **subcase** gets its own peer package, e.g. `usecase/orient/` and `usecase/select/` (the `AbstractSelectTargetSubcase<C, T>` Template-Method base — generic in coordinate *and* candidate, `T extends Designatable` — + its `SelectSceneItemSubcase`/`SelectInventoryItemSubcase`/`SelectContainedItemSubcase`/`SelectSceneNpcSubcase`/`SelectSceneOfferSubcase` concretes); `usecase/clock/` holds `AskForTime` + `SuspendGame` + `AnnounceTimeOfDay`; `usecase/guidance/` holds the presenter-only `Guidance` use case; `usecase/inventory/` holds `Take` + `Drop` (move an item between the ground and the player's keeping) + `TakeFrom` (take an item out of a container lying here, #107) + `Inventory` (list the keeping); `usecase/combat/` holds `FightNpc` (the multi-actor combat use case — the player strikes an NPC, and a provoked NPC strikes back via the secondary-actor `npcStrikesPlayer`, #66; a lethal player strike atomically replaces the NPC row with its minted corpse + rolled loot, #93); `usecase/npc/` holds `AnimateNpcs` (system-actor **read-only policy**: derives each NPC's action from persisted stance and dispatches it as a command, #66) + `Wander` (the executing interaction for a dispatched wander); `usecase/blackjack/` holds `PlayBlackjack` (play a hand against the dealer persona — the ephemeral conversation, #72); `usecase/parley/` holds `TalkToNpc` (the player talks to an NPC, who answers with an authored saying — the first non-violent NPC interaction, read-only, #104 — and a peaceful vendor also shows its wares as a numbered menu a bare number buys from, #121); `usecase/trade/` holds `BuyFromNpc` (the player buys a ware on offer from a peaceful vendor standing in their scene — coins counted in the buyer's keeping, paid by deleting them and minting the ware into the buyer's hands in one plain transaction, #119)).
- `infrastructure/` — adapters, Spring wiring. At the **root**: `GameCleanApplication` (entry point;
  here so component scanning never reaches `core`), `UseCaseConfig` (composition root), `BootSequence`
  (boot orchestrator), `GameConfigurationProperties` (single `game.*` config catalog — nested `World`,
  `Terminal`, `Player`, `Time`). Sub-packages:
  `infrastructure/persistence/{aggregate}/` (incl. `clock/`, `daytime/`, plus the shared `common/` — the embeddable shapes `HitPointsDbEntity`/`LocationDbEntity` + `ItemLocationKind` + `CompositeDbConverter`, the persistence-family MapStruct `default` pairs for `@Embedded` composites, #83), `infrastructure/mapping/` (layer-neutral MapStruct support — `ScalarConverter`, the shared single-scalar `default` converters (VO-ID↔`String` #77, `Chance`↔its `num/den` text #83) every DB-entity mapper `extends`; a sibling of `persistence` because VO↔`String` is generic scalar mapping, reusable by any future mapper family), `infrastructure/world/` (`GameSeedYamlReader` + `YamlGameSeedSource` + `GameSeeder`),
  `infrastructure/calendar/` (`CalendarYamlReader` + `YamlCalendarSource` — the latter implements **both** the calendar-source and day-phase-schedule-source ports over `calendar.yaml`), `infrastructure/clock/` (`SystemGameTimeSource`),
  `infrastructure/time/` (`GameClockTicker` — the scheduler-driven background metronome (a `SchedulingConfigurer`) driving `AnnounceTimeOfDay`; scheduling enabled on `BootSequence`), `infrastructure/npc/` (`NpcActivityTicker` — the second background metronome, driving the `AnimateNpcs` policy; plus `command/` — the NPC command channel: the sealed `NpcCommand` set (`StrikePlayer`/`WanderThrough`), `SpringNpcCommandDispatchAdapter`, the Spring Integration `DirectChannel` bean (`NpcCommandChannelConfig`), and `NpcCommandSession` — the `ConsoleSession` sibling subscribing to the channel and driving the executing interactions, #66),
  `infrastructure/transaction/` (Spring tx adapter + config), `infrastructure/terminal/` (JLine; sub-packaged
  by concern — root holds `ConsoleSession` driving loop + `TerminalConfig` resource wiring + `AffordanceContext`
  (session-lifetime conversational buffer holding one armed `Affordance`, #72/#79) + the **sealed** `Affordance`
  value (`SelectionAffordance` = kind + selection tokens + the player's typed quantity, #124; `EphemeralAffordance` = kind + opaque state envelope)
  + the `AffordanceKind` enum + `GameLifecycle` (session-lifetime **cross-thread** end-of-game latch:
  `endGame()` announces the game-over line + raises a `volatile` flag, `endRequested()` read by the loop — the
  first driven→driving back-channel a background actor writes; separate from `AffordanceContext`, #87);
  `command/` the sealed `Command` + `CommandParser`; `conversation/` the kind-routed dispatcher (`Conversation`
  with its per-dialogue `continuedBy(Command)` predicate + `AbstractSelectionConversation` Template-Method base +
  `Examine`/`Take`/`TakeFrom`/`Drop`/`Hit`/`Talk`/`Buy`/`BlackjackConversation`); `presenter/` the driven
  `Terminal*Presenter`s; `render/`
  `Console` (now with `printAbove` for async writes)/`CurrentSceneRenderer`/`OrientRenderer`/`ItemRenderer`/`NpcRenderer`/`OfferRenderer`/`BlackjackRenderer`/`CalendarRenderer`/`English`). No `infrastructure/id/` any more — id generation is a domain capability (`core/model/id/Ids` + `Dice`), the NanoID adapter and JNanoID dependency deleted (#53).
- Enforced by four ArchUnit guards: `core ↛ infrastructure`, `core.model ↛ core.port`,
  `@SpringBootApplication` resides in `infrastructure`, and `core` carries no Spring stereotypes.
  Three further rules in their own classes (production classes only): the blackjack subdomain boundary;
  `SubcaseMarkerGuardArchitectureTest` — every call to a `*SubcaseInputPort` method from a non-subcase sits
  lexically inside a `try` catching exactly `SubcaseAlreadyPresented` (#110; bite-proof in
  `SubcaseMarkerGuardRuleTest` over `SubcaseMarkerGuardFixtures`; design-notes §4); and
  `PresentationOutsideTransactionArchitectureTest` — a class holding the transaction port never calls a
  `*PresenterOutputPort` from a lambda nor references one as a method reference (#112; bite-proof in
  `PresentationOutsideTransactionRuleTest` over `PresentationOutsideTransactionFixtures`; design-notes §5).

## Status

Game initialization **complete** — one `InitializeGame` use case (world + player), seeded at startup end-to-end:

- **Domain** — `Scene` aggregate with `Exit`/`SceneId` (`core/model/scene/`); ArchUnit hexagonal guard.
- **Use case** — `InitializeGame` (`core/usecase/initialize/`): **no-arg** input port
  `systemInitializesGame()`, `InitializeGameUseCase`, co-located presenter port. It **pulls** the authored
  seed as Checkpoint 1 via `GameSeedSourceOperationsOutputPort`; the `GameSeed` + `*Entry` carriers it
  returns live in `core/port/seed/` (the output-port contract). Base presenter
  `ErrorHandlingPresenterOutputPort` in `core/port/`. Three **phases** (world → player → items) converging
  on one `presentGameInitialized`; a seed/world that fails stops the interaction before any write, and a
  seed-source failure is presented like a persistence fault (design-notes §3/§4/§6).
- **Ports** — `SceneRepositoryOperationsOutputPort` (persistence), `TransactionOperationsOutputPort`
  (tx), `GameSeedSourceOperationsOutputPort` (`core/port/seed/`, pulls the authored seed); each port owns an
  unchecked boundary error (`PersistenceOperationsError`, `TransactionOperationsError`,
  `GameSeedSourceOperationsError`) — every driven adapter wraps its framework's technical exceptions into one,
  so a use case never catches a raw Spring/JDBC/YAML type (design-notes §2/§3/§5).
- **Persistence** — Flyway schema (`scene`/`exit`), Spring Data JDBC `*DbEntity`s, MapStruct mapper, and
  `SpringSceneRepositoryAdapter` implementing the port (`infrastructure/persistence/scene/`). Local
  Postgres service + schema-only read-only MCP.
- **Transactions** — `SpringTransactionAdapter` + `TransactionConfig` (`infrastructure/transaction/`).
- **Game seeding** — `YamlGameSeedSource` (`infrastructure/world/`, driven adapter behind
  `GameSeedSourceOperationsOutputPort`) reads `world/scenes.yaml` via `GameSeedYamlReader` + the configured
  starting scene and returns the `GameSeed`. `GameSeeder` is now a **thin driving adapter**: pull the
  prototype `InitializeGameInputPort` (cargo-clean `getBean` idiom) and fire `systemInitializesGame()`, no
  return used. Presenter `LoggingInitializeGamePresenter` logs the outcome.
- **Composition root** — `UseCaseConfig` (`infrastructure/`).

Interactive terminal shell **complete** (issue #6) — one process, JLine owning the console:

- **Boot orchestration** — `BootSequence` (`infrastructure/`, a `@Configuration`) declares two
  `@Order`-ed `ApplicationRunner` beans — `@Order(1)` `gameSeeder.seed()`, `@Order(2)`
  `consoleSession.start()` — each an independent inward fire (no imperative `seed(); start();` body, which
  removes the return-of-control affordance the unidirectional rule forbids). Class-level
  `@ConditionalOnProperty(game.terminal.enabled)` gates both runners. Business sequencing lives inside the
  use case, not here (design-notes §6). Also carries `@EnableScheduling` (since #36): the enablement for the
  async `GameClockTicker`, gated with the rest of the interactive runtime — recurring driving adapters are
  not one-shot runners, so only their scheduling-enablement lives here.
- **Two adapters, one terminal** — `TerminalConfig` declares shared singleton `Terminal`/`LineReader`
  *resources*; the driving `ConsoleSession` (blocking `look`/`bye` loop; `look` loads `scn1` directly via
  the Spring Data repo + mapper — **spike**, bypassing the clean port) and the driven
  `TerminalScenePresenter` both inject them (`infrastructure/terminal/`).
- **Config catalog** — all `game.*` properties bound in `GameConfigurationProperties` (nested `World`,
  `Terminal`); enabled on `GameCleanApplication`.
- **Logging** — `logback-spring.xml` routes logs to `./logs` (no console appender) so JLine owns the
  terminal; banner off. `logback-test.xml` restores console logging for the build.
- **Run** — `.claude/scripts/run-app.sh` (discovers JDK 21+, runs the fat jar); `java -jar` only, never
  `spring-boot:run` (Maven would force a dumb terminal). Running the app seeds the `docker-compose` play
  DB, which is now **fully decoupled** from the ITs (Testcontainers — see below), so no volume reset is
  needed before `mvn verify`.

`Look` vertical + `Player` aggregate **complete** (issue #8) — the first player-facing use case:

- **Domain** — `Player` aggregate (`core/model/player/`): `PlayerId` (prefix `plr`) + `currentScene`
  (`SceneId` reference). Minimal — position only.
- **Use case** — `Look` (`core/usecase/explore/`): input port `look(String playerId)`, `LookUseCase`,
  co-located `LookPresenterOutputPort`. The first **read-only** use case — reads player → its scene →
  presents, **no transaction**; branch-and-present for missing player / dangling scene.
- **Ports** — new `PlayerRepositoryOperationsOutputPort` (`findPlayer`/`savePlayer`); `findScene(SceneId)`
  added to `SceneRepositoryOperationsOutputPort` (retires the spike's direct repo read).
- **Persistence** — Flyway `V2__create_player.sql` (`player`; no FK on `current_scene_id`), `PlayerDbEntity`,
  MapStruct mapper, Spring Data repo, `SpringPlayerRepositoryAdapter` (`infrastructure/persistence/player/`).
- **Player placement** — folded into `InitializeGame` as its second phase (creates the configured player
  `game.player.id` at `game.player.starting-scene-id`, once if absent, through the domain in a
  transaction). Was briefly a separate `CreatePlayer` use case / `PlayerSeeder`; merged in issue #10 —
  see design-notes §4/§6.
- **Command parsing** — `CommandParser` (tokenizer + verb registry) → `Command` intents
  (`LookCommand`/`QuitCommand`/`UnknownCommand`) in `infrastructure/terminal/`. `ConsoleSession` is now a
  thin controller (parse → dispatch → pull prototype `LookInputPort`); the use case drives the presenter.
  ANTLR deferred (design-notes §9).
- **Config** — `game.player.id` (`plr1`), `game.player.starting-scene-id` (`scn1`) in `GameConfigurationProperties`.

`Move` vertical **complete** (issue #14) — the first read-write player-facing use case (player moves through a
named exit into the target scene, then sees it):

- **Domain** — first behaviour on each aggregate (emergence): `Scene.exitNamed(String)` (case-insensitive,
  trimmed lookup) and `Player.moveTo(SceneId)` (immutable, returns a new `Player`).
- **Use case** — `Move` (`core/usecase/explore/`): input port `playerMovesThrough(String exitName)`,
  `MoveUseCase`, co-located `MovePresenterOutputPort`. Reads + validity checks outside a tx; one
  `doInTransaction` holds only the `savePlayer` write; the entered scene is presented as the statement after it.
  Branch-and-present for missing player / dangling current scene / no such exit / dangling exit target.
- **Shared presenter capability** — the two not-found outcomes (`presentPlayerNotFound` +
  `presentCurrentSceneNotFound`) live on `OrientPlayerPresenterOutputPort` (the `orient` subcase's port — see
  below; introduced here as `CurrentScenePresenterOutputPort`, since renamed/moved), which the concrete
  presenters implement **flat** beside each use case's own port (#81); `LookPresenterOutputPort` declares
  `presentScene`, `MovePresenterOutputPort` declares `presentSceneEntered` (distinct stripes, one shared
  `CurrentSceneRenderer`) + `presentNoSuchExit`/`presentTargetSceneNotFound` (design-notes §4: three axes of
  sharing + flat presenter ports).
- **Terminal** — `Console` styled-writer resource (§7 facade, declared in `TerminalConfig`) + shared
  `CurrentSceneRenderer`; two thin presenter beans `TerminalLookPresenter` / `TerminalMovePresenter`
  (replacing `TerminalScenePresenter`). `MoveCommand` + `move`/`go` verbs in `CommandParser`; `ConsoleSession`
  dispatches to a pulled prototype `MoveInputPort`.
- **Persistence** — `savePlayer` is now an **upsert** (`existsById ? update : insert`); `@Version`/optimistic
  locking deferred to the concurrency thread (design-notes §5).

`Examine` vertical **complete** (issue #43) — the project's first **multi-interaction** use case (`look <target>` /
`examine <target>` describe one item on the ground; ambiguous descriptions disambiguate via a numbered menu):

- **Domain** — `Item.matches(String)` SEFF (case-insensitive substring on short description; first behaviour on
  `Item`, plain-NPE arg guard per design-notes §2). Items only; `look <exit>` deferred until `Exit` grows a
  description.
- **Use case** — `Examine` (`core/usecase/explore/`): two interactions converging on one outcome
  (`presentItemDescription`) — `playerExaminesTarget(String)` (designate by description: orient → match → 0/1/N
  branch) and `playerExaminesChosenCandidate(int ordinal, List<String> offeredTokens)` (designate by choosing
  from the offer, the disambiguation completion). The selection interaction is **handed the offered tokens as a
  value** by the controller (dependency rejection) and **presents every selection outcome itself**
  (`presentNoSuchOption` / `presentItemNoLongerAvailable` / `presentItemDescription`; the empty-offer case
  became a wiring-precondition throw when the conversation dispatcher arrived — see the Take vertical),
  re-validating the chosen token against live scene state. By-identity resolution is **inlined** into that
  interaction (not a helper — keeps each checkpoint's present-and-return visible in one method); no driver
  designates by raw id yet (a future GUI row-click would get its own interaction). Read-only, no tx, like
  `look`. Disambiguation is a Cockburn **extension**; choosing-by-number is a **variation** of target
  designation (design-notes §4).
- **Conversational state** — `AffordanceContext` (`infrastructure/terminal/`, a session-lifetime resource
  declared in `TerminalConfig`): remembers the offered candidate **id tokens** in display order. It trades in
  **raw `String` tokens, not the `ItemId` model VO** — the driven presenter does the `getId().asString()` flatten
  when it arms it; the primary console adapter stays model-free per "primitives inward" (§6) (design-notes §4).
  Surface is `offer` / `currentOffer` / `clear` — a dumb store that resolves nothing and presents nothing. The
  **presenter** arms it as it renders the menu; the **controller** (`ConsoleSession`) only detects the selection
  intent, hands `currentOffer()` to the use case as a value, and abandons (clears) the offer on any other
  command. The use case owns the conversation — it resolves the pick and presents all outcomes; the controller
  decides and renders nothing (design-notes §4).
- **Presenter port re-split (ISP)** — `OrientPlayerPresenterOutputPort` shrank to the two not-found outcomes the
  subcase presents; `presentScene` moved down into a `CurrentScenePresenterOutputPort` (look/move) — since
  **deleted** under the flat-port rule (#81): each port declares its own scene outcome. Renderers mirror the
  split: `OrientRenderer` (not-founds, shared), `CurrentSceneRenderer` (scene only), `ItemRenderer` (examine
  outcomes) (design-notes §4).
- **Parsing** — `CommandParser` generalized to one factory per verb (returns command-or-null); `look`/`examine`/`x`
  take the line remainder as a multi-word target; a bare positive integer → `SelectCommand`. New `ExamineCommand`
  / `SelectCommand` in the sealed `Command` set.

`orient` subcase + ad-hoc presenter wiring **complete** (issue #16) — the project's first **subcase**,
factoring the shared `look`/`move` opening (resolve ambient player → resolve their current scene):

- **Subcase** — `core/usecase/orient/`: `OrientPlayerSubcaseInputPort.playerGetsBearings()`,
  `OrientPlayerSubcase`, the renamed/moved shared presenter port `OrientPlayerPresenterOutputPort` (was
  `explore/CurrentScenePresenterOutputPort`), and the `OrientPlayerResult` (player + scene) it returns. A
  **guarded prologue**: on a missing player / dangling current scene it presents the outcome and throws
  the marker `SubcaseAlreadyPresented` (`core/port/`); on success it *returns* `OrientPlayerResult`.
  `LookUseCase`/`MoveUseCase` delegate their opening to it and swallow the marker in a dedicated
  `catch (SubcaseAlreadyPresented)` ahead of `catch (Exception)` (design-notes §4: third subcase shape,
  Path-2-with-returned-results — promotion candidate for `subcases.md`).
- **Wiring** — presenters and subcases are now **`new`ed ad-hoc in `UseCaseConfig`** (no presenter is a
  `@Component` any more): each parent factory `new`s its presenter and shares that one instance with the
  subcase; applied to `InitializeGame` too (`new LoggingInitializeGamePresenter()`).
  `ErrorHandlingPresenterOutputPort` stays a single humble `presentError` (design-notes §6).
- **Tests** — `OrientPlayerSubcaseTest` covers the prologue outcomes; `Look`/`Move` unit tests mock the
  subcase; `InitializeGameIT` asserts persisted state (the presenter is no longer a mockable bean).

`Item` seeding vertical **complete** (issue #19) — items spawned into scenes at init, shown on the ground when
`look`/`move` present a scene (the project's first stochastic interaction and first runtime-generated id):

- **Domain** — `Item` aggregate (`core/model/item/`): `ItemId` (prefix `itm`; reconstitution ctor +
  `fromGeneratedBody` + `mint(Dice)` — the model mints its own ids by rolling dice, no id port), `location`
  (`SceneId` reference — items are their own aggregate, not held by `Scene`),
  short/full descriptions. Plus VOs `SpawnRule` (chance + maxTries + ≥1 candidate scene;
  `rollPlacements(Dice)`/`candidateScenesNotIn`), `ItemTemplate` (descriptions + rule; `instanceAt`,
  `spawnInto(Dice)`, `candidateScenesNotIn`). The probability VO `Chance`, the entropy source `Dice`, and the
  id-body minter `Ids` all live in the model (`core/model/dice/`, `core/model/id/`) — reclassified from output
  ports (#52 randomness, #53 id generation; design-notes §2/§4), so `SpawnRule`/`ItemTemplate` roll/pick/mint
  through a `Dice` rather than a `DoubleSupplier` and a `Supplier<ItemId>`.
  `Scene.exitsWithTargetNotIn` added for symmetry. (design-notes §2, §4, §10.)
- **Use case** — folded into `InitializeGame` as a **third phase** (world → player → items): input **pulled**
  as a `GameSeed` carrier (`core/port/seed/`: `SceneEntry`/`ItemEntry`/`SpawnEntry`) via
  `GameSeedSourceOperationsOutputPort`; spawn rolls (chance per try, uniform scene
  pick, semantics (a) = up to `max` tries) run outside the tx; a third `itemsAlreadySpawned` guard joins
  seed-if-empty/create-if-absent in the single transaction. `presentGameInitialized(scenes, playerId, items)`
  reports items spawned *this run*; new `presentItemSpawnSceneUnknown` stripe. (design-notes §4.)
- **Ports** — `ItemRepositoryOperationsOutputPort` (`findItemsInScene`/`saveItem`/`itemsAlreadySpawned`). Two
  ports that once lived here are gone: the spawn entropy `RandomnessOperationsOutputPort` (→ domain `Dice`, #52)
  and `IdGeneratorOperationsOutputPort.generateItemId()` (→ `ItemId.mint(Dice)` + `Ids`, #53). Both were the
  same realisation — once dice are domain, minting odds *and* identities reaches nowhere outside the hexagon.
- **Presentation** — items belong to the *presented* scene, fetched per use case (`look` current, `move`
  target), **not** in `orient`; `presentScene(Scene, List<Item>)` on the shared port, `CurrentSceneRenderer`
  appends an "On the ground:" list. (design-notes §4.)
- **Persistence / infra** — Flyway `V3__create_item.sql` (`item`; no FK on `scene_id`), `ItemDbEntity` +
  MapStruct mapper + Spring Data repo (`findBySceneId`) + `SpringItemRepositoryAdapter`. (The `JNanoIdGenerator`
  adapter and the JNanoID dependency that once minted ids were deleted in #53 — ids are now rolled in-model.)
  `SceneYamlReader` renamed `GameSeedYamlReader`
  (parses scenes + items, assembles `GameSeed`), now invoked by `YamlGameSeedSource` behind the seed port.

Calendar core model **complete** (issue #31) — time/date value objects + arithmetic only, no ports or
persistence (those arrived with the `now`/`time` vertical, #33):

- **Domain** — `core/model/calendar/`: `GameCalendar` (authored uniform radices — seconds/hour, hours/day,
  days/month — plus ordered `Weekday`/`Month` cycles; always-valid: positive radices, non-empty cycles,
  unique names), owning the mixed-radix `placeInstant(long)`, `monthOf(GameDate)`, the **continuous-week**
  `weekdayOf(GameDate)`, and `absoluteHourOf(long)` (the monotonic hour-since-epoch — un-wrapped companion to
  `placeInstant`'s cyclic `hourIndex`, used by the day-phase dedup) SEFFs. `GameDate` — pure 0-based positional tuple {year, monthIndex, dayIndex,
  hourIndex, secondOfHour}, non-negativity-only gate (`GameCalendar` is its sole factory — shape A).
  `Weekday`/`Month` — named VOs (non-blank name + description). Indices 0-based; ordinal/clock labeling left
  to a future renderer; `EPOCH_YEAR = 1000`. (design-notes §11.)
- **Deferred-then-realized in #33** (not as originally sketched — see design-notes §11): the originally
  wall-clock-leaning shape was reversed to **Model B**, so there is no persisted *real epoch*; instead a
  persisted accumulator (`GameClock`) plus a *session-elapsed* time-source port. The calendar is **not
  persisted** — loaded each boot via a port — so no `calendar:` seed carrier was added.

`now`/`time` command + Model B clock **complete** (issue #33) — the first time-facing interaction; game time
is **accumulated play-time** (advances only while playing; banked on `bye`, no ticker):

- **Domain** — `GameClock` aggregate (`core/model/clock/`): `accumulatedGameSeconds`, `elapsedWith(session)` =
  banked + session, `accumulate(session)` → new clock, `initial()` = 0 (design-notes §11; Model B).
- **Use cases** (`core/usecase/clock/`) — `AskForTime` (`playerChecksTheTime()`, read-only, no tx: load
  calendar + clock + session-elapsed → `placeInstant` → present) and `SuspendGame` (`playerLeavesTheGame()`,
  one `doInTransaction` banks the session, presents after commit). `InitializeGame` gained a fourth
  create-if-absent guard: **create-clock-at-zero** (no ordering precondition; design-notes §4/§11).
- **Ports** — `CalendarSourceOperationsOutputPort.loadCalendar()` (`core/port/calendar/`, returns a **valid**
  `GameCalendar` — load-each-boot, the §3 deviation + `CalendarSourceOperationsError`),
  `GameTimeSourceOutputPort.elapsedSessionSeconds()` (`core/port/clock/`),
  `GameClockRepositoryOperationsOutputPort` (`core/port/persistence/`, find/save, upsert).
- **Adapters** — `YamlCalendarSource` (`infrastructure/calendar/`, constructs+caches the calendar at boot, fail-fast)
  + `CalendarYamlReader`; `SystemGameTimeSource` (`infrastructure/clock/`, wall-clock since session start,
  injectable `Clock`); Flyway `V4__create_game_clock.sql` (singleton row) + `GameClockDbEntity` + MapStruct
  mapper + repo + `SpringGameClockRepositoryAdapter`.
- **Terminal** — `CalendarRenderer` (domain-aware) composing `Console` (styling) + `English` (pure
  ordinals/plurals grammar) — the three-layer presentation composition (design-notes §7); `now`/`time` verbs →
  `TimeCommand`; `bye` dispatches `SuspendGame` before breaking the loop. Presenters `new`ed by `UseCaseConfig`.
- **Config** — `game.time.calendar-location` (default `classpath:world/calendar.yaml`); authored
  `world/calendar.yaml` (radices + named cycles, **world content** not `game.*` config — design-notes §11).

Dawn/dusk announcements + background time ticker **complete** (issue #36) — the project's first asynchronous,
time-driven interaction and first parallel actor (Package B: "dumb metronome, smart use case"):

- **Domain** — `core/model/daytime/`: `DayPhase` (name + 0-based `hourOfDay` + ≥1 non-blank messages; owns the
  uniform `pickMessage(Dice)`, delegating to `Dice.pick` like `SpawnRule` rolls with a `Dice`), `DayPhaseSchedule` (distinct phase
  hours; `phaseBeginningAt(hourIndex)`), and `DayPhaseLog` — a **world-singleton aggregate** holding
  `announcedThroughHour` (the dedup watermark; `-1` = none, monotonic `announceThrough`/`isPending`) plus an
  optimistic-locking `version` carried **on the model** (opaque, excluded from value equality, carried through
  `announceThrough`; design-notes §5).
- **Use case** — `AnnounceTimeOfDay` (`core/usecase/clock/`): system-actor input port `systemObservesTimeOfDay()`,
  presenter port declares `presentDayPhaseBegan` + `presentNothingToAnnounce` + `presentGameNotInitialized`
  (per-port readiness declaration since the flat-port rule deleted `ClockReadinessPresenterOutputPort`, #81).
  Derives "now" like `AskForTime`; reads the log once (capturing its version) + random message pick **outside**
  the tx; one lock-aware `doInTransactionWithResult(action, onLockDetected)` holds the single **version-checked**
  save (no inside-tx re-read) and returns a private `AnnounceAttempt`; the presentation follows the block. A
  concurrent loss surfaces as `OptimisticLockingError` → the adapter returns `LOST` →
  `presentNothingToAnnounce`; a quiet observation also presents
  `presentNothingToAnnounce` (no tx); missing clock → `presentGameNotInitialized`
  (design-notes §5/§8 thread #3). `InitializeGame` gained a **5th create-if-absent guard** (seed
  `DayPhaseLog.initial()` beside the clock).
- **Ports** — `DayPhaseScheduleSourceOperationsOutputPort.loadDayPhases()` (`core/port/daytime/`, returns a
  **valid** `DayPhaseSchedule` — the §3 load-each-boot deviation, + `DayPhaseScheduleSourceOperationsError`);
  `DayPhaseLogRepositoryOperationsOutputPort` (`core/port/persistence/`, find/save); `OptimisticLockingError`
  (`core/port/concurrency/`, its **own neutral package** — raised by persistence, reacted to by the transaction
  port / use case, owned conceptually by the aggregate; not a subtype of either port error — a concurrent loss
  is an outcome, not a fault. Turned into a loss value by the lock-aware `doInTransactionWithResult(action,
  onLockDetected)`).
- **Adapters / infra** — `YamlCalendarSource` now implements **both** source ports (reads a `dayPhases:` block in
  `calendar.yaml` via `CalendarYamlReader.readDayPhases`, reconciles each phase hour against `hoursPerDay`
  fail-fast at boot); Flyway `V5__create_day_phase_log.sql` (singleton row, with a `version` column) +
  `DayPhaseLogDbEntity` (`@Version`) + MapStruct mapper + repo + `SpringDayPhaseLogRepositoryAdapter` (version-driven
  `repository.save` upsert — **no** `existsById`/`JdbcAggregateTemplate`, unlike the version-less clock adapter;
  wraps `OptimisticLockingFailureException` → `OptimisticLockingError`); `GameClockTicker` (`infrastructure/time/`, a
  `SchedulingConfigurer` registering a fixed-delay task that fires `AnnounceTimeOfDay`, pulling a fresh prototype
  per tick — carries **no** domain knowledge; reads the **bound, typed** `game.time.ticker.interval` `Duration`
  from the catalog, not a `${}` placeholder — `@Scheduled` placeholders don't see `@DefaultValue`s and reject
  the `5s` form; `@EnableScheduling` sits on the gated `BootSequence`, and Spring's lifecycle cancels scheduled
  tasks before the `Terminal` is destroyed, so `printAbove` never hits a closed terminal — no hand-rolled
  `SmartLifecycle`); `TerminalAnnounceTimeOfDayPresenter` announces via the new
  `Console.printAbove` (first async console write) and trace/warn-logs the quiet/not-ready/error outcomes.
- **Config** — `game.time.ticker.interval` (default `5s`, a `Duration`); authored `dayPhases:` (Dawn@6, Dusk@18)
  in `world/calendar.yaml`. Deferred: catch-up across boundaries skipped when the interval exceeds a game hour
  (detects only a phase at the *current* hour).

`Guidance` vertical **complete** (issues #45, #47) — player-orientation output; the console's last direct
write removed, so `ConsoleSession` now presents nothing itself:

- **Use case** — `Guidance` (`core/usecase/guidance/`): **presenter-only, no domain ports** (the project's
  thinnest). Two interactions, one player audience: player-actor `playerIssuesUnrecognizedCommand(String)` →
  `presentUnrecognizedCommand`, and system-actor `systemGreetsPlayer()` → `presentWelcome`. Abstract outcomes —
  no command vocabulary crosses into core. Near-empty use case is intentional ("controllers never present" +
  "a presenter port is mandated even with no human audience"); multi-actor in one use case is fine
  (design-notes §4, §9).
- **Presenter** — `TerminalGuidancePresenter` (`infrastructure/terminal/presenter/`) owns the curated command
  list in one shared constant (welcome + unrecognized-nudge can't drift); welcome cyan, nudge yellow.
- **Console as request-dispatcher** — `ConsoleSession.start()` no longer has `printLine` (deleted). The welcome
  is the loop's **turn-1 system request** (`greetPlayer(); continue;`), dispatched directly — **not** a
  `WelcomeCommand` in the parsed-intent `Command` set (the `Command` set stays = parser output; the parser
  never produces a welcome). `bye` is intercepted before the dispatch switch (it must `break` the loop). The
  loop is the internalized request-dispatcher; per turn, fire-and-forget holds with no exception
  (design-notes §9).

`Take` vertical **complete** (issue #55, PR1) — pick an item off the ground into the player's keeping; the
project's first contested-resource write and first multi-conversation terminal dispatch:

- **Domain** — sealed `Location` VO (`core/model/item/`): `OnGround(SceneId)` / `HeldBy(PlayerId)` cases
  (`@Value`), generalizing `Item.location` from a bare `SceneId` so location is mobile (ground ↔ held). `Item`
  gains `@With`, an opaque optimistic-locking `version` (excluded from id-equality, carried through copy-on-write),
  and `takenBy(PlayerId)` → `withLocation(new HeldBy(holder))` (plain-NPE guard). `ItemTemplate.instanceAt` builds
  `OnGround`. Holder is `PlayerId` until NPCs force a generalization (emergence). (design-notes §2.)
- **Use case** — `Take` (`core/usecase/inventory/` — a new summary goal, acquisition vs. `explore`'s perceive):
  two interactions converging on `presentItemTaken` — `playerTakesTarget(String)` and
  `playerTakesChosenCandidate(int, List<String>)`. Pure orchestration: `orient` → `select` (the scene-ground
  `SelectSceneItemSubcase`, reused) → `item.takenBy(player)` → one
  `doInTransactionWithResult(action, onLockDetected)` holding only `saveItem` and returning a private
  `TakeAttempt { TAKEN, GOT_AWAY }`; both presentations follow the block. No
  value-object-construction checkpoint (orient/select hand it valid objects). `TakePresenterOutputPort` extends
  `ErrorHandlingPresenterOutputPort` + `presentItemTaken(Item)` + `presentItemGotAway(ItemId)` (the distinct
  write-side lock-loss outcome; concrete presenter also implements the orient + select ports). (design-notes §4/§5.)
- **Concurrency** — `@Version` on `Item` (first contested-resource write): the lock-loss (`GOT_AWAY`) is the
  write-side twin of `select`'s read-side `presentItemNoLongerAvailable`. Mirrors `DayPhaseLog`: version on model +
  `@Version` on `ItemDbEntity`, version-driven `saveItem` (null/0 → insert so spawn still inserts; >0 →
  update-with-check), wrapping `OptimisticLockingFailureException → OptimisticLockingError`. (design-notes §5.)
- **Select ripple** — `presentNoPendingSelection` removed from `SelectTargetPresenterOutputPort`; the empty-offer
  branch becomes a throwing precondition guard (the dispatcher resumes only an armed conversation, so an empty
  offer reaching the subcase is a wiring fault, not a player outcome).
- **Persistence** — Flyway `V6__item_mobile_location_and_version.sql`: `scene_id → (location_kind, location_ref)`,
  backfill existing rows `GROUND`/version 1, add `version`. The pair now backs the embedded `LocationDbEntity`
  (`persistence/common/`, with `ItemLocationKind`); the `Location ↔ (kind, ref)` exhaustive-`switch` conversion
  lives in `CompositeDbConverter` (#83), leaving `ItemDbEntityMapper` annotation-free. Repo
  `findByLocationKindAndLocationRef` (name unchanged — now resolves via the embedded `location.kind`/`location.ref`
  path), adapter version-driven save.
- **Terminal — conversation dispatcher** (`take` is conversation #2, so it forces kind-routing — corrects the
  issue's "drop forces it"): `AffordanceKind{EXAMINE,TAKE}` enum; `AffordanceContext` now carries `(kind, tokens)`;
  `infrastructure/terminal/conversation/` holds `Conversation{kind(); resume(Command, offer)}` +
  `AbstractSelectionConversation` (Template Method, factors the `SelectCommand→ordinal` cast) +
  `ExamineConversation`/`TakeConversation`. `ConsoleSession` injects `List<Conversation>` (the container *is* the
  resumer map — no hand-maintained `kind→useCase` table), routes a `SelectCommand` to the conversation matching
  the armed kind (else folds into `guide`), and asserts at startup (`@PostConstruct`) that every `AffordanceKind`
  has a handler. New `TakeCommand` + `take`/`get` verbs; `TerminalTakePresenter` (arms kind `TAKE`); `ItemRenderer`
  gains `renderItemTaken`/`renderItemGotAway`. (design-notes §4/§9.)
- **Composition root** — `takeUseCase` prototype (shared presenter, as examine); singleton
  `examineConversation`/`takeConversation` beans.

`Drop` vertical **complete** (issue #55, PR2) — put a carried item down onto the current scene's ground; the
second inventory goal, and the second `select` provisioner that extracted the Template-Method base:

- **Domain** — `Item.droppedAt(SceneId)` → `withLocation(new OnGround(scene))`: the copy-on-write twin of
  `takenBy` (plain-NPE guard, version carried).
- **Select generalization** — `SelectTargetSubcaseInputPort<C>` is now **generic in its coordinate** (issue #55
  decision #6: one Cockburn goal = one port; provenance is a parameter, not a different goal);
  `AbstractSelectTargetSubcase<C>` holds the whole dialogue skeleton (`final` template methods) with one
  `provisionCandidates(C)` hook; concretes `SelectSceneItemSubcase` (`SceneId` → scene ground, `examine`/`take`)
  and `SelectInventoryItemSubcase` (`PlayerId` → player's keeping, `drop`). Candidate type stayed `Item` at
  this point (`<C, T>` deferred until a non-item selection exists — since cashed, #67 below). Shared outcome
  renamed provenance-neutral: `presentItemNoLongerHere` → `presentItemNoLongerAvailable` (presenters render
  ground- vs carry-flavored English; since renamed again type-neutral, #67). (design-notes §4.)
- **Use case** — `Drop` (`core/usecase/inventory/`): `playerDropsTarget(String)` +
  `playerDropsChosenCandidate(int, List<String>)` converging on `presentItemDropped(Item)`. The criss-cross
  mirror of take — selects by player, mutates by scene — over the same `orient`+`select` opening; no
  construction checkpoint. **Plain** `doInTransaction` (not the lock-aware overload): a held item is single-writer, so
  a lock loss is unreachable and propagates to the catch-all — the contested→handler (`take`) vs
  single-writer→propagate (`drop`) contrast, pinned by a unit test (design-notes §5).
- **Ports / persistence** — `findItemsHeldBy(PlayerId)` on the item port; the adapter reuses the existing
  `findByLocationKindAndLocationRef` derived query with kind `HELD`. **No Flyway migration** (V6 already carries
  location + version).
- **Terminal** — `DropCommand` + `drop`/`put` verbs (remainder-as-target); `AffordanceKind.DROP`;
  `TerminalDropPresenter` (arms DROP; carry-flavored English via new `ItemRenderer` variants);
  `DropConversation` — conversation #3, which *confirms* the kind-routed dispatcher (dispatcher and startup
  completeness assertion untouched). Composition root: `dropUseCase` prototype + `dropConversation` singleton.

`Inventory` vertical **complete** (issue #60) — the summary goal's one read (`inventory`/`i` lists the
player's keeping):

- **Use case** — `Inventory` (`core/usecase/inventory/`): `playerReviewsBelongings()` (no args, ambient
  player), read-only, no tx, no subcases. Opens by resolving the **player inline, not via `orient`** —
  inventory is grounded in the player alone, so the scene would be over-fetch and a dangling current-scene
  reference must not block it (outcome-sharing tracks the shared prologue, which inventory doesn't share).
  `InventoryPresenterOutputPort`: one success `presentCarriedItems(List<Item>)` (empty keeping = same
  outcome, phrased by the renderer — the `presentScene` empty-ground precedent) + its **own**
  `presentPlayerNotFound` (rendered via the shared `OrientRenderer` — shared rendering by composition, not
  port reuse). No new ports (`findItemsHeldBy` from drop).
- **Terminal** — `InventoryCommand` (marker) + `inventory`/`i` verbs; `TerminalInventoryPresenter` (one flat
  port, no `AffordanceContext`); `ItemRenderer.renderCarriedItems` (sorted list / "You are carrying
  nothing."); prototype bean in `UseCaseConfig`. Guidance's curated `AVAILABLE_COMMANDS` also caught up
  (`take`/`drop` had been missing) and gained `inventory`.

`NPC` step 1 vertical **complete** (issue #63) — authored NPCs: spawned at init, listed in the room,
autonomously wandering; the first realization of the `[thread #3]` "Player and NPCs act in parallel" premise.
**The autonomous-behaviour mechanics below were substantially revised by #66 step 2** (see the retaliation block):
`AnimateNpcs` is now a read-only policy that *dispatches* commands, and the wandering *execution* (with its
movement narration) moved to the new `Wander` use case — so this block's "loads NPCs, moves them, saves in one
transaction, narrates movements" description is historical.

- **Domain** — `Npc` aggregate (`core/model/npc/`): `NpcId` (prefix `npc`, `mint(Dice)`), `currentScene`
  (`SceneId` reference), short/full descriptions, `moveChance` (`Chance`), `moveTo(SceneId)` copy-on-write.
  **No `@Version`** — single-writer (only the ticker writes), deferred until the player can affect an NPC
  (design-notes §5). `NpcTemplate` (descriptions + `SpawnRule` + `moveChance`, `spawnInto(Dice)`). `SpawnRule`
  **relocated** `item/` → **`core/model/spawn/`** (its second consumer is NPC spawning; a neutral package
  avoids a bogus `npc → item` edge).
- **Use case — `AnimateNpcs`** (new summary goal `core/usecase/npc/`): system-actor `systemAdvancesNpcs()`,
  no security assertion, no `orient` reuse. Loads all NPCs; per NPC rolls `moveChance`; on a hit picks a
  random exit (`Dice.pick`) and `moveTo` the target (skips silently on no-exits / dangling target). Resolves
  the player's scene inline to filter *perceptible* movements (`PerceivedNpcMovement` + `MovementKind`
  DEPARTED/ARRIVED); one **plain** transaction saving moved NPCs; `presentNpcMovements`/`presentNothingHappened`
  after commit (quiet tick, empty world, off-stage move all present the quiet outcome). Co-located presenter.
- **InitializeGame** gained a fourth spawn phase (build → resolve-scenes → roll → `npcsAlreadySpawned`
  spawn-if-none guard, folded into the one transaction and `presentGameInitialized(scenes, playerId, items, npcs)`);
  new `presentNpcSpawnSceneUnknown` stripe.
- **Ports / persistence** — `NpcRepositoryOperationsOutputPort` (`findAllNpcs`/`findNpcsInScene`/`saveNpc`/
  `npcsAlreadySpawned`); Flyway `V7__create_npc.sql` (no FK; since evolved: V8 adds `(hit_points,
  max_hit_points)` + `version`, V10 collapses the move chance to one `move_chance` varchar), `NpcDbEntity`
  (`move_chance` as `num/den` text via `ScalarConverter`, hit points as embedded `HitPointsDbEntity` via
  `CompositeDbConverter`, #83), living-only derived queries (`findBy…HitPointsCurrentGreaterThan`),
  `SpringNpcRepositoryAdapter` (version-driven `save` since V8, mirroring the item adapter).
- **Room-listing ripple** — `presentScene(Scene, items, npcs)`; `look`/`move` fetch `findNpcsInScene` for the
  presented scene (current / target); `CurrentSceneRenderer` "Also here:" block.
- **Ticker / infra** — `NpcActivityTicker` (`infrastructure/npc/`, blind `SchedulingConfigurer`, second async
  writer/metronome; reads `game.npc.ticker.interval` default `10s`); `TerminalAnimateNpcsPresenter` +
  `NpcRenderer` (async `printAbove` narration); `game.npc.*` on `GameConfigurationProperties`.

`NPC` step 2 — retaliation via the command channel **complete** (issue #66) — combat becomes a persisted
*stance* the animate tick derives and *dispatches*, so the tick is a read-only policy and every NPC action rides
a command channel symmetric to the console (design-notes §8):

- **Domain** — `Npc` gains a `hostile` boolean (spawn default false) + `provoked()` and an authored
  `attackChance` (`Chance`, validity-gated like `moveChance`); `Player` gains `HitPoints` + an optimistic-locking
  `version` + `takeDamage`/`isDead` (the shared `combat/HitPoints` VO's second consumer). A struck-but-surviving
  NPC is provoked; a slain one is not.
- **`FightNpc`** (renamed from `Hit`, `core/usecase/combat/`) — the multi-actor combat use case. The player-actor
  `playerHitsTarget`/`playerHitsChosenCandidate` designation flow (over `orient` + `select`-NPC) is unchanged but
  now provokes the survivor. New secondary-actor `npcStrikesPlayer(npcId)`: re-validates at execution (NPC
  present+alive, player present+alive, co-located — else a quiet stripe), rolls a d10, lowers the player, and
  presents `presentNpcStruckPlayer`/`presentPlayerSlain` after commit (async, `printAbove`); a lost lock race is
  quiet. `TerminalHitPresenter` renamed `TerminalFightNpcPresenter`; the terminal `hit` verb / `HitCommand` /
  `HitConversation` / `AffordanceKind.HIT` are unchanged (delivery vocabulary).
- **`AnimateNpcs`** — now a **read-only policy**: one snapshot read, derive each NPC's decision
  (hostile + co-located + `attackChance` roll → strike; non-hostile + `moveChance` roll → wander with a
  policy-picked exit; a hostile NPC never wanders), batch-then-dispatch through `NpcCommandsOutputPort`, present
  one quiet stripe. No transaction, no writes; its executions narrate themselves.
- **`Wander`** (`core/usecase/npc/`) — the executing interaction for a dispatched wander; owns the
  perceptibility-filtered movement narration (`PerceivedNpcMovement`/`MovementKind` moved here from `AnimateNpcs`,
  now one movement per presentation).
- **Channel** — a synchronous Spring Integration `DirectChannel` (in-band; the polling loop is the retry
  mechanism, so no outbox; async later is a composition-root swap with port + adapters untouched). Driven port
  `NpcCommandsOutputPort` (its methods ARE the vocabulary); infra sealed `NpcCommand` set; dispatch adapter;
  `NpcCommandSession` subscribes and drives the executing use cases per command. A use case never calls a use
  case — one actor's decision crosses out a driven port and back in through a driving adapter.
- **Persistence / seed** — Flyway `V11` (npc `hostile` + `attack_chance` text) + `V12` (player embedded
  `(hit_points, max_hit_points)` + `version`); player save is now **version-driven** (optimistic locking no
  longer deferred — the counterstrike is the player's second writer); `NpcEntry`/`GameSeed` gain
  `attackChance`/`playerMaxHitPoints`; new `game.player.max-hit-points` config (default 30). `move` stays on the
  plain tx overload (a lock loss propagates to `presentError`) — pinned by a test.
- **Boot 4** — `spring-boot-starter-integration` resolves; Boot 4.0.6 pins Spring Integration 7.0.4; a bare
  `DirectChannel` needs no `@EnableIntegration` (see `spring-boot-4-notes.md`).
- **Deferred** — player-death consequences (a dead player is a quiet stripe today; ending/pausing the session is
  its own issue); stance clearing / pursuit / de-aggro; intrinsic-period cadence authoring.

`select` candidate-type generalization **complete** (issue #67) — the deferred `<C, T>` step, cashed as a pure
behavior-preserving refactor ahead of the `hit` vertical (#66, whose combat targets are the second candidate
kind), so `hit` lands with full disambiguation from day one:

- **Domain** — `Designatable` capability interface (`core/model/designation/`, the neutral-package precedent
  of `spawn/`): `matches(String fragment)` + `hasIdToken(String idToken)` (pure comparison against the id
  flatten). `Item` implements it (its `matches` promoted to the interface; `hasIdToken` = value-compare, no
  reconstitution).
- **Select** — `SelectTargetSubcaseInputPort<C, T extends Designatable>` and
  `AbstractSelectTargetSubcase<C, T>`: the skeleton is type-blind, with **two** type-bound hooks —
  `provisionCandidates(C)` (provenance) and the new eager `requireWellFormedToken(String)` (token shape: the
  concrete reconstitutes its candidate's id VO as a pure validity gate, preserving malformed-token-is-an-
  internal-fault *before any read*; folding it into per-candidate `hasIdToken` would mislabel the
  empty-candidates+malformed corner as a presented outcome). `SelectTargetPresenterOutputPort<T>` goes
  generic-in-T (deliberately unbounded — it demands nothing of `T`);
  `presentItemNoLongerAvailable(ItemId)` renamed type-neutral `presentTargetNoLongerAvailable(String idToken)`
  (carries the raw token — all the type-blind skeleton holds on that branch; renderers ignore it). Concretes
  re-typed `<SceneId, Item>` / `<PlayerId, Item>`; parents (`Examine`/`Take`/`Drop`) and presenters bind
  `Item`; terminal side (AffordanceContext, SelectCommand, conversation dispatcher) untouched — already
  string-token-based ("primitives inward" payoff). (design-notes §4.)

`Blackjack` mini-game vertical **complete** (issue #72) — the first **ephemeral conversation**: a
multi-interaction use case whose between-interaction state is a pure value riding the terminal session,
deliberately never persisted (abandonment = forfeit; the dealer sweeps the cards):

- **Domain** — `core/model/blackjack/` (see package layout above): `Hand.bestValue()` owns the soft-ace
  rule; `BlackjackRound` is a *position, not an entity* — `deal(Dice)` captures the shuffled deck so
  `playerDraws()`/`dealerPlaysOut()`/`settle()` are pure and the stand playout consumes **zero entropy**
  (capture-at-offer in a VO). `Dice` gained `shuffle(List)` (Fisher–Yates over `nextDraw()` in
  `AbstractDice`; `ScriptedDice` shuffles identity + scriptable `willShuffleToFront`). `Scene` gained
  `Set<MiniGame> miniGames` + `offers(MiniGame)` (`MiniGame` enum, `fromAuthoredName` gate — unknown
  authored name fails init as invalid parameters), authored per scene as a `mini-games:` comma list.
- **Use case** — `PlayBlackjack` (`core/usecase/blackjack/`, summary goal *amusement*; dealer is a persona
  executed by the system — no NPC): `playerSitsDownToPlay()` (orient prologue + `scene.offers(BLACKJACK)`
  grounding → deal; player natural settles immediately), `playerAsksDealerForHitCard(round)`,
  `playerRequestsToStand(round)` (synchronous dealer playout → dealer-busted/player-wins/dealer-wins/push),
  `playerExaminesGame(round)` (Cockburn **anytime extension** `*a`; also where an armed `play` folds). The
  round crosses the input port **as a value** relayed by the shell; a null/busted round is a
  wiring-precondition throw to the catch-all. **No persistence or transaction ports** — the thinnest
  orchestration after `Guidance`; unit tests need no repository mocks at all.
- **Terminal** — new commands: `PlayCommand` (`play`), `HitCardCommand` (bare `hit` and `hit me` — the
  parser splits the `hit` verb by token shape; `hit <target>` stays combat), `StandCommand`
  (`stand`/`stay`), `GameStandingCommand` (`game`/`table`). `AffordanceContext` holds one armed
  `Affordance` — an **opaque envelope** (`EphemeralAffordance`) the shell never reads, or a token offer
  (`SelectionAffordance`); the buffer is a pure holder `offer`/`arm`/`current`/`clear` (sealed split + slim,
  #79). `Conversation` gained
  `default continuedBy(Command)` (bare-number default) and `resume(Command, Affordance)`; the dispatcher
  gives the armed conversation **first crack** at each parsed line, else clears (abandonment — the forfeit
  for an ephemeral dialogue) and dispatches; stray table-talk verbs fold to guidance.
  `BlackjackConversation` (kind `BLACKJACK`) is the first verb-continued handler; the presenter owns the
  arming transcription (live outcomes arm/re-arm the round, terminal outcomes disarm — completion-disarm);
  `BlackjackRenderer` renders cards as plain English words (encoding-proof). Guidance's curated list
  gained `hit <target>` and `play`.
- **Persistence** — only the scene attribute: Flyway `V9__create_scene_mini_game.sql` (child table, the
  `exit` pattern), `MiniGameDbEntity` + second `@MappedCollection` on `SceneDbEntity`, MapStruct
  enum↔string through the `fromAuthoredName` gate (a corrupt stored name = wrapped integrity fault). The
  round itself is never stored. A pre-existing play DB never gains the authored mini-game
  (seed-if-empty) — reset the docker volume to re-seed.
- **Composition root / ArchUnit** — `playBlackjackUseCase` prototype (presenter shared with orient,
  `SystemDice`) + singleton `blackjackConversation`; new `BlackjackSubdomainArchitectureTest` (a
  *positive* dependency rule, so it analyzes production classes only via `ImportOption.DoNotIncludeTests`).

`Player death` game-over vertical **step 1 complete** (issue #87) — a slain player now ends the session
instead of lingering in a running world; **infra-only, no core/use-case/schema change** (death detection +
decision already existed from #66):

- **`GameLifecycle`** (`infrastructure/terminal/`, new resource declared in `TerminalConfig`) — a
  session-lifetime **cross-thread** end-of-game latch: `endGame()` announces "Game is over. Press Enter to
  quit." above the prompt + raises a `volatile` flag; `endRequested()` is read by the console loop. Holds the
  single-sourced "announce + latch" step so any future death cause reuses it. Kept **separate** from
  `AffordanceContext` (opposite thread/lifecycle/routing contracts — design-notes §9).
- **`TerminalFightNpcPresenter.presentPlayerSlain`** now renders the lethal blow then calls
  `gameLifecycle.endGame()` — the death analog of arming an affordance (presenter propagates the terminal
  outcome to session state; it does not decide or break).
- **`ConsoleSession`** — after `readLine`, before parsing, checks `gameLifecycle.endRequested()`; if set,
  discards the (void) keystroke and ends via the existing `leaveGame()` (`SuspendGame` banks the time), then
  `break`. `bye` and death converge on one terminal path — design-notes §9 (the driven→driving back-channel).
- **Deferred** (this step is "present + quit" only): boot with an already-dead player, stopping the tickers,
  and **revive/respawn + NPC de-aggro** (a persisted `hostile` NPC would attack a fresh incarnation — the
  natural home is a future revive use case that resets the player *and* de-aggros the world; #66/#87 non-goal).
  The #66 `isDead()` quiet-stripe guard stays as defense-in-depth. New DB / manual HP+`hostile` reset for now.

`Containers` vertical **complete** (issue #90) — items that hold other items: authored containment seeded
at init, `examine` reveals a container's contents, and `take` refuses anchored items (a portable container
is an explicit authored fact):

- **Domain** — `Location` gains its predicted third sealed case `Inside(ItemId container)`: containment is
  a location fact on the *contained* item; the container owns no collection ("the contents of C" is a
  query, like scene ground and player keeping). `Item` gains two false-default capability booleans —
  `container` (may hold items) and `anchored` (fixed in place; `take` refuses). **No `Container` subtype.**
  `ItemTemplate` gains both flags, an **optional** spawn rule (`null` = contained-only, never on the
  ground), `instanceInside`, and `spawnInside(Dice, Chance, ItemId)` — one roll, the odds handed in as a
  value (they are the container's authored fact, not the contained template's).
- **Seed / init** — `ContainsEntry` (authoring ref + chance) + `ItemEntry.container` / `portable`
  (nullable `Boolean` — absence must stay visible) / `contains`; reader parses `container:`/`portable:`/
  `contains:`. `InitializeGame`: the gate builds containment odds up front, rejects `contains` on a
  non-container, and resolves portability (`anchored = portable != null ? !portable : container` — plain
  items portable, containers anchored unless authored `portable: true`); new inter-template checkpoint
  `presentItemContainmentTargetInvalid` (every `contains` ref must resolve to a **non-container** authored
  item — no authored nesting, which also closes the template-cycle/unbounded-recursion hazard); fill rolls
  run per spawned container instance, inside the existing spawn-if-none guard (no new tx shape).
  **Cardinality routes are independent**: `spawn.max` bounds only its own rule's ground tries; containment
  rolls never debit the contained template's rule (semantics pinned in the `scenes.yaml` items comment).
- **Persistence** — Flyway V13 (`item.container`) + V14 (`item.anchored`); the V6
  `(location_kind, location_ref)` pair absorbed the new case as `CONTAINED` + container-id ref with **no
  location DDL** — `CompositeDbConverter`'s exhaustive switches extended (the compile-error-on-new-case
  guarantee fired as designed); `findItemsInside(ItemId)` on the item port over the same derived query.
  Ground listing excludes contained items for free (kind-filtered).
- **Examine / Take** — `ExamineUseCase` holds its first persistence port (the containment query); the
  reveal is two stripes decided in the use case on the domain fact — `presentContainerContents(item,
  contents)` (empty = "It is empty.") vs `presentItemDescription` — so the presenter renders without
  inspecting. `Take` gains the refusal stripe `presentItemAnchored` at the head of the shared write tail,
  before any transaction; anchored items stay designatable (the player tries and is told).
- **Worlds** — `scenes.yaml`: oak chest in scn1 (contains itm1 @ 1/45; `portable` unauthored → anchored,
  so `take chest` is refused); `scenes2.yaml`: barnacled sea chest (`portable: true`) always holding the
  contained-only whale tooth — the guaranteed container test surface (`examine chest` / `take chest`).

`NPC corpse` vertical **complete** (issue #93) — a slain NPC leaves a corpse: an anchored container item
minted where it fell, holding rolled loot; the death drop is the third placement route (ground spawn,
containment fill, death drop):

- **Domain** — `Npc`/`NpcTemplate` gain a nullable opaque `corpseRef` (the first authored handle persisted on
  an aggregate — a plain `String`, non-blank-if-present, copied onto spawned instances; deliberately not an ID
  VO, design-notes §2); `ItemTemplate.spawnsOnGround()` names the no-spawn-rule fact.
- **Authoring** — a corpse template is an ordinary `items:` entry: `container: true`, **no** `spawn:` rule,
  optional `contains:` loot (rolled once per slaying); anchored by the container polarity default. NPCs
  reference it via an optional `corpse: <ref>` (absent = leaves no corpse). `scenes.yaml`: the wanderer's
  corpse may hold the silver ring (1/2); `scenes2.yaml`: fishwife → corpse certainly holding a gutting-knife,
  lamplighter → empty corpse, watchman → no corpse.
- **Gate** — new `InitializeGame` checkpoint 12 (13 since #115 inserted the lock checkpoint): every `corpse:` ref must resolve to an authored container
  without a ground-spawn rule → `presentNpcCorpseRefInvalid(Map<npcRef, corpseRef>)`. Runs every boot, which
  is what makes the runtime port valid-by-provenance. (The pre-decided assembly extraction stayed deferred —
  a new authored *rule* is not a new authored *kind*, design-notes §2.)
- **Port / adapter** — `core/port/corpse/`: `loadCorpseBlueprint(ref)` returns the valid-out `CorpseBlueprint`
  (corpse `ItemTemplate` + `(ItemTemplate, Chance)` loot pairs; templates carry no ground-spawn rule);
  `YamlGameSeedSource` implements it as its second port (the `YamlCalendarSource` precedent), serving the
  death-time pull from the lazily memoized one-parse-per-run `GameSeed` snapshot both ports share (#95 — the
  blueprint is assembled from the very parse the boot gate validated) and throwing
  `CorpseBlueprintSourceOperationsError` on drift (edited-seed vs persisted ref — an integrity fault,
  design-notes §3, incl. the adapter-cache litmus note).
- **FightNpc slay branch** — blueprint pull + loot rolls outside the tx; one transaction holds the
  **version-checked `deleteNpc`** (the codebase's first delete — Spring Data JDBC `delete(aggregate)` honors
  `@Version`, so a lost race still presents `presentNpcGotAway`) + the corpse/loot `saveItem`s;
  `presentNpcSlain(npc, Optional<Item> corpse)` folds the corpse into the slain stripe (loot never crosses —
  hidden until examined). A blueprint failure fails the whole strike to `presentError` (no half-death).
- **Persistence** — Flyway `V15__npc_corpse_ref.sql` (nullable `corpse_ref` varchar); mapper maps it by name.
  **Known consequence** (pinned in `NpcRoundTripIT` + port javadoc): all NPCs slain → `npcsAlreadySpawned()`
  false → the next boot re-spawns fresh instances; corpses accumulate (design-notes §5).

`Talk` vertical **complete** (issue #104) — the player talks to an NPC, who answers with one of its authored
sayings; the first non-violent NPC interaction, and the project's first vertical built **unsupervised**
(feature choice, content, code and trial all by the AI collaborator, reviewed only at the PR — design-notes §13):

- **Domain** — `Npc.sayings` (immutable `List<String>`, each non-blank; authored absence = empty list, the
  `corpseRef`/`Scene.miniGames` precedent) + `hasSayings()` + `pickSaying(Dice)` (uniform pick, the
  `DayPhase.pickMessage` twin; on a silent NPC a plain precondition throw, not a domain outcome). `NpcTemplate`
  carries and copies the list; `NpcEntry.sayings` + an optional `sayings:` sequence per `npcs:` entry.
- **Use case** — `TalkToNpc` (`core/usecase/parley/` — a new summary goal: talking with the inhabitants, distinct
  from `combat` and the system-actor `npc/`): `playerTalksToTarget(String)` + `playerTalksToChosenCandidate(int,
  List<String>)` over the shared `orient` + `select`-NPC opening (the third `SelectSceneNpcSubcase` consumer after
  `hit`). **Read-only, no tx, no persistence port of its own**; holds a `Dice`. Three stripes (four since #121,
  which inserts the wares stripe after the refusal) decided in the use case on domain facts, in fixed order: `presentNpcRefusesToTalk` (hostile — the combat stance outranks the
  lines), `presentNpcHasNothingToSay` (peaceful, nothing authored), `presentNpcSays(npc, saying)`.
- **Persistence** — Flyway `V16__create_npc_saying.sql`: child table `npc_saying(npc_id, idx, text)` owned by
  the npc aggregate (the `exit`/`scene_mini_game` pattern); `@MappedCollection(idColumn, keyColumn = "idx")
  List<NpcSayingDbEntity>` on `NpcDbEntity` so authored order survives; two `default` element converters on the
  mapper. Pre-existing rows simply have no sayings.
- **Terminal** — `TalkCommand` + `talk`/`speak` verbs (remainder as target; a leading `to`/`with` dropped);
  `AffordanceKind.TALK`; `TalkConversation` (bare-number resume); `TerminalTalkToNpcPresenter` (orient + select-NPC
  + talk ports, flat); `NpcRenderer` speech renderings (green); guidance list gains `talk <target>`. The live
  trial also made the shared target-joining helper drop a leading `the` for **every** described target
  (`talk to the wanderer`, `take the dagger`): the article is grammar, not designation, and it was defeating the
  substring match against short descriptions that begin "A …".
- **Content** — `scenes.yaml`: three cryptic lines for the hooded wanderer; `scenes2.yaml`: four for the fishwife,
  three for the lamplighter, none for the harbor-watchman (the silent surface). All three spawn with certainty.
- **Deferred** — authored hostile lines (one generic refusal today); dialogue with state (topics, replies); talk
  affecting the NPC (calming/provoking); a target-less `talk` when one NPC is present.

`TakeFrom` vertical **complete** (issue #107) — `take <item> from <container>`: the player takes loot out of a
corpse or the contents out of a chest; the contained items' second consumer after `examine`, and the first
command naming **two** targets:

- **Use case** — `TakeFrom` (`core/usecase/inventory/`, its own use case beside `Take`):
  `playerTakesTargetFrom(itemTarget, containerTarget)` + `playerTakesChosenContent(int, List<String>)`. The
  container fragment is a **filter, not a second dialogue**: the use case resolves it inline (ground items of
  the current scene, `isContainer() && matches`) with one outcome of its own, `presentNoSuchContainer`; every
  matching container is searched and only the *item* is ever disambiguated — one menu, no scope token. The
  menu pick re-validates against **every** ground container here (reachability, not the original fragment).
  Write tail as `Take`'s: anchored gate on the **item taken, never the container** (a corpse is anchored and
  is what one takes from), `takenBy`, one lock-aware `doInTransactionWithResult` → `presentItemGotAway` on a
  lost race (contested, like a ground take), else `presentItemTakenFrom(item, container)`, both after the block.
  Only the contained
  item's row is written. (design-notes §4/§5.)
- **Select** — `SelectContainedItemSubcase<List<ItemId>, Item>`: the fourth concrete; coordinate = the set of
  containers to look in, candidates = the union of their contents (`findItemsInside` per container).
- **No domain change, no DDL, no new port method** — `Location.Inside` (#90) and the location-agnostic
  `takenBy` already carried it.
- **Terminal** — `TakeFromCommand(itemTarget, containerTarget)`: `take`/`get` split on the **last** standalone
  `from` (a half-empty `from` is unknown); `AffordanceKind.TAKE_FROM`; `TakeFromConversation`;
  `TerminalTakeFromPresenter` (orient + select + own port, flat; container-flavored English); `ItemRenderer`
  gains `renderItemTakenFrom` (short descriptions recast mid-sentence), `renderNoSuchContainer`,
  `renderNoSuchContainedTarget`, `renderItemNoLongerContained`; guidance list entry.
- **Deferred** — taking from a **held** container (the carried sea chest), `drop` into a container, a
  container-annotated menu ("ring (in the corpse)"). The container side of the race needs no guard (see
  design-notes §5).

`Locked exits` vertical **complete** (issue #115, inn scenario phase 1 of 4) — an exit may carry a lock,
passed only by a player carrying an item that opens it; NPCs carry nothing and never pass one:

- **Domain** — `Lock` VO (`core/model/scene/`: non-blank opaque `ref` + optional non-blank `description`,
  equality by value); `Exit` gains a nullable `lock` (+ `hasLock()`; a 2-arg ctor for ordinary exits, `@Builder`
  on the 3-arg one so MapStruct builds through it); `Scene.exitsWithoutLock()` (declaration order). `Item` /
  `ItemTemplate` gain a nullable opaque `opens` handle (the `corpseRef` precedent, copied template → instance) and
  `Item.opens(Lock)` SEFF (null lock = plain NPE). **The lock is derived, never stored state** — no
  locked/unlocked field, no verb; `Scene` is still write-once. `item` imports `scene`, never the reverse.
- **`Move`** — after `presentNoSuchExit`, a locked exit reads `findItemsHeldBy(player)` (only then; directly held
  items only) and refuses with `presentExitLocked(Exit)` (no tx, no write) when nothing opens it — decided before
  the dangling-target check. A pass presents `presentSceneEntered(scene, items, npcs, Optional<Item> openedWith)`
  (first matching key; empty through an open exit). Plain tx overload unchanged.
- **NPCs** — `AnimateNpcs` picks the wander exit among `exitsWithoutLock()` (none = no wander); `Wander`
  re-validates and treats a locked named exit as the quiet stripe, no write.
- **Seed / gate** — `ExitEntry.lock`/`lockedDescription`, `ItemEntry.opens` (reader keys `lock:`,
  `lockedDescription:`, `opens:`). The scene gate builds the `Lock`; a `lockedDescription` without a `lock` is
  invalid parameters. New inter-template checkpoint 9 (after containment targets, before spawn rolls): every
  `opens` must name a lock declared on some authored exit → `presentItemOpensUnknownLock(Map<itemRef, lockRef>)`.
  A lock no item opens is valid (a sealed door).
- **Persistence** — Flyway `V17__exit_lock.sql` (`exit.lock_ref`, `exit.locked_description`, nullable) + `V18__item_opens.sql`
  (`item.opens`, nullable), no backfill. `ExitDbEntity` embeds `@Embedded.Nullable LockDbEntity`
  (`persistence/common/`); `CompositeDbConverter` gains the `Lock` pair, which `SceneDbEntityMapper` now extends —
  no `expression`. A corrupt stored lock (blank ref) fails reconstitution → wrapped integrity fault.
- **Terminal** — `TerminalMovePresenter.presentExitLocked` prints the authored description or "The way <exit> is
  locked."; a pass with a key prints `ItemRenderer.renderWayOpenedWith` ("You open the way with …") before the
  scene. No new command, affordance or parser change.
- **Content** — `scenes.yaml`: courtyard `west` → `scn5` The Crooked Lantern (inn common room) → `up` (lock
  `guest-room`, with refusal line) → `scn6` Guest Room → `down` (open). `itm6` brass key (`opens: guest-room`) —
  **temporary** certain ground spawn on the inn floor, later superseded by the keeper's sale (#119 removed the
  spawn). `npc2` stout
  innkeeper, certain spawn in `scn5`, `moveChance: 0/1`, room sayings. A play DB seeded before this change needs
  its volume reset to gain the new scenes. `scenes2.yaml` untouched.

`Wares authoring` vertical **complete** (issue #117, inn scenario phase 2 of 4) — coins are currency and
NPCs carry offers. Its consumers arrived with #119 (the `buy` verb counts and spends coins, selects wares and
mints them) and #121 (`talk` shows a peaceful vendor's wares). Decided in the issue; the only open choice taken
here was leaving `scenes2.yaml` (the harbour world, referenced by no test) unauthored (it gained a market with
#121 — see that block):

- **Domain** — `Offer` VO (`core/model/npc/`: non-blank `ref`/`name`/`itemRef`, `price ≥ 1`; equality by
  value). The per-NPC uniqueness rule lives on the VO as a package-private static
  `Offer.requireUniqueRefs(List<Offer>)`, run by **both** owners (`Npc`, `NpcTemplate`); `itemRef` stays an
  **opaque authored handle** (the `corpseRef` precedent — no row behind it, the delivered item does not exist
  until a purchase mints it, #119). `Npc`/`NpcTemplate` gain `List<Offer> offers` (empty on authored absence, copied
  template → instance, ride the copy-on-write like the sayings) and no behaviour method — deliberately no
  `hasOffers()`, since no use case read wares at the time (its consumers, #119 and #121, read them through
  `standingOffers()`, so there is still none). `Item`/`ItemTemplate` gain `boolean currency`: **one
  currency, no denominations**, so every currency item is one coin whatever its template. Invariant, gated in
  **both** types: a currency item is neither a `container` (a purse's contents would ride along uncounted) nor
  `anchored` (bolted-down money cannot be paid).
- **`ItemTemplate` ctor collapse** — one `@Builder` ctor validating all seven params
  (`shortDescription`, `fullDescription`, `container`, `anchored`, `currency`, `opens`, `spawnRule`); both
  positional overloads **deleted** (a 5th same-typed boolean was the trigger — positional booleans are
  silently swappable). All call sites migrated to the builder. `NpcTemplate` keeps its positional ctor with
  `offers` appended as the 9th param. Carriers append new fields last (`ItemEntry.currency` after `opens`,
  `NpcEntry.offers` after `sayings`) for the same no-adjacent-same-typed-params reason.
- **Seed / gate** — reader keys `currency:` (`asBoolean`, absence → `false`: unlike `portable` there is no
  kind-sensitive default to preserve) and `offers:` → new `OfferEntry(id, name, price, item)`; `price` via
  `asInt(…, "npc offer price")`, so a **missing/non-numeric price is a malformed file** (the `hitPoints`
  precedent, fail fast) while `price < 1` is the `Offer` gate's **invalid parameters**. New inter-template
  **checkpoint 14** (after corpse refs, **before** the NPC spawn roll): an offered item must resolve and be
  neither a container nor anchored → `presentNpcOfferItemInvalid(Map<npcRef, List<itemRef>>)` (the
  containment-target shape: every offence of an NPC in one presentation). The NPC spawn roll is now 15 and the
  transaction 16. Entry-shape violations (duplicate handle, price < 1, missing `item:`) surface at checkpoint
  11 as invalid parameters. An offered item **may** carry its own ground spawn — the routes are independent.
- **Persistence** — `V19__item_currency.sql` (`item.currency boolean not null default false`) +
  `V20__create_npc_offer.sql` (`npc_offer(npc_id, idx, ref, name, price, item_ref)`, PK `(npc_id, idx)`,
  `unique (npc_id, ref)`, no backfill — no offers is a valid NPC). No CHECK on `price` (the
  `npc.max_hit_points` precedent: the lower bound is the domain gate's). `NpcOfferDbEntity` +
  `@MappedCollection(idColumn = "npc_id", keyColumn = "idx")` on `NpcDbEntity.offers` — the `npc_saying`
  pattern, so a catalogue reads in authored order; the mapper converts elements with two `default` methods (no
  `expression`), which re-runs the `Offer` gate on the way back → a corrupt stored row is an integrity fault of
  the read, never a presented outcome.
- **Corpse-loot gap closed** — `YamlGameSeedSource.toTemplate` is now a builder carrying `opens` **and**
  `currency`: the blueprint drops the ground-spawn rule but never an instance-copied fact (a key minted as
  loot that opened nothing was the phase-1 bug).
- **Content** — `scenes.yaml`: `itm3` is now **one** copper coin (`currency: true`, was "a handful of coins" —
  a handful would be one coin); `npc2` (the innkeeper) offers `room` — "A room for the night." — for **2**
  coins, delivering `itm6` (the guest-room key, which at the time also lay on the inn floor — #119 removed
  that spawn). Header comments document both new keys.
- **Deferred** — an authored pitch line (offer rendering itself landed in #121), `buy <ware> from <vendor>`, a bare `buy`
  listing wares, stock/sold-out, coins travelling to the vendor, coins inside held containers, denominations,
  a `Price` VO, offer kinds. A play DB seeded before this change needs its volume reset to gain the coin and offer.

`Buy ware` vertical **complete** (issue #119, inn scenario phase 3 of 4) — `buy <ware>` / `rent <ware>` pays
coins from the buyer's keeping and mints the ware into their hands. All decided in the issue:

- **Domain** — `StandingOffer` VO (`core/model/npc/`: vendor `Npc` + `Offer`, both required; `@Value`,
  equality by value; the composite `idToken()` = `vendorId:offerRef`). Designation speaks of the
  **ware** alone — `matches` is case-insensitive substring on the offer's `name` (never the vendor's
  description, never the item ref); `hasIdToken` re-confirms the remembered token against live state; the
  static `requireWellFormedToken` is the shape gate the select concrete fires **before any read** (split at
  the FIRST `:`; missing separator, blank half, malformed `NpcId` → `InvalidDomainObjectError`).
  `Npc.standingOffers()` — one pair per offer, authored order, ignoring `hostile` (refusing a hostile vendor
  is the consumer's reading, the way `pickSaying` knows nothing of the talk refusal).
  `ItemTemplate.instanceHeldBy(ItemId, PlayerId)` — the hands counterpart of `spawnInto` (the use case mints
  the id through `Dice`).
- **Ports** — `deleteItem(Item)` joins the item repository port (**version-checked**, the `deleteNpc` twin:
  the adapter deletes the mapped entity, `OptimisticLockingError` caught first). New `core/port/ware/`:
  `loadWareTemplate(itemRef)` + its own error (the corpse-port shape); `YamlGameSeedSource` serves it as its
  **third port** off the shared memoized seed, rejecting unknown / container / anchored refs (anchored
  resolved exactly as `toTemplate` resolves it) and never double-wrapping its own error.
- **Select** — `SelectSceneOfferSubcase extends AbstractSelectTargetSubcase<SceneId, StandingOffer>`:
  provisions `findNpcsInScene` filtered `!isHostile()` flat-mapped through `Npc::standingOffers` (the port
  already returns living NPCs only); its token gate delegates to `StandingOffer.requireWellFormedToken`. A
  menu pick whose vendor turned hostile or left the scene resolves to nothing → `presentTargetNoLongerAvailable`.
- **Use case** (`core/usecase/trade/`) — `BuyFromNpc`: orient prologue + ware select, then the tail:
  `findItemsHeldBy` → currency filter → sort ascending by flattened id → the **first `price` coins** pay.
  Shortfall presents `presentNotEnoughCoins(ware, coinsHeld)` with no template pull, no mint, no transaction.
  Otherwise the ware template loads, the ware mints via `instanceHeldBy`, and **one plain**
  `doInTransaction(false, …)` deletes the coins then saves the ware; `presentWareBought` is the statement
  after the block. No lock-aware overload and **no lock-loss outcome**: a held coin is single-writer, so an
  `OptimisticLockingError` is a wiring surprise riding to `presentError`. **No repeat-sale guard** — an offer
  is a standing authored fact: pay again, buy again.
- **Terminal** — `buy`/`rent` synonyms → `BuyCommand`; `joinRemainder` generalized to drop a leading
  `the`/`a`/`an` for **every** described target when something follows (take/drop/examine/hit/talk gained
  `a`/`an` too; a lone article stays the target). `AffordanceKind.BUY` + `BuyConversation`; `OfferRenderer`
  (the ware twin of `NpcRenderer`) owns the bought / shortfall / menu / no-such-ware lines (the last one
  "Nobody here offers '<target>'."); `TerminalBuyFromNpcPresenter` composes `OrientRenderer` + `OfferRenderer`
  and implements the three flat presenter ports, ordering the ambiguity menu by offer name then `idToken()`
  once so the displayed order cannot drift from the remembered one. Guidance gains `'buy <ware>'`.
- **World** — `itm6` (the key) loses its ground spawn: the keeper's offer is its only route. `itm3` spawns
  `chance: 1/1`, `max: 3` in `scn1` (deterministic coins for the scripted run). **No migration, no DDL**; a
  play DB seeded before the change needs its volume reset. `InitializeGameIT` now pins: no key exists, three
  coins on the `scn1` ground.

`Talk shows wares` vertical **complete** (issue #121, inn scenario phase 4 of 4) — `talk <npc>` to a peaceful
NPC with offers shows its line (if any) and then its wares as a numbered list; a bare number buys through the
existing purchase. Talk reveals standing facts: no state, no write, no read of the player's coins. All decided in
the issue:

- **Use case** — `TalkToNpcPresenterOutputPort.presentNpcShowsWares(Npc, Optional<String> saying,
  List<StandingOffer> wares)`. `TalkToNpcUseCase.talkToResolvedNpc` now has **four** stripes, in order: hostile →
  `presentNpcRefusesToTalk` (a hostile vendor shows nothing); `standingOffers()` non-empty →
  `presentNpcShowsWares` (saying picked with the dice only when `hasSayings()`, else empty with no roll; wares in
  authored order); no sayings → `presentNpcHasNothingToSay`; else `presentNpcSays`. Fields, interactions and
  catches unchanged; no new port, no model member; `parley` imports nothing from `trade`.
- **Terminal** — `OfferRenderer.renderWares(vendor, wares)` ("<vendor> offers:", numbered "<name> — N coins",
  "Type the number to buy."); `TerminalTalkToNpcPresenter` gains `OfferRenderer` (after `NpcRenderer`) and, in
  `presentNpcShowsWares`, renders the saying if present, the wares, then arms `AffordanceKind.BUY` with each
  ware's `idToken()` in the order shown (no sorting). The existing dispatcher routes the number to
  `BuyConversation` → `playerBuysChosenCandidate`, which re-validates against the live scene. The first menu armed
  by one summary goal (parley) and resumed by another (trade). A `TALK` menu resumed onto a vendor re-arms as
  `BUY` (the resume does not clear; `offer` replaces).
- **No migration, no DDL, no seed-carrier change**; `scenes.yaml` header comments only. Every ArchUnit rule
  unchanged.
- **`scenes2.yaml` market** (the disambiguation surface) — `scn11` Lantern Alley, east of the Fish Market (from
  the start: `go north`, `go east`). Five certain coins (`itm15`, `currency: true`) on its ground; two peaceful,
  never-wandering vendors: `npc4` widowed bread-vendor (no sayings — rye loaf 2, herring 1) and `npc5` one-eyed
  candle-vendor (sayings — ship's bread 1, tallow candle 1, beeswax candle 3); wares `itm16`–`itm20`, no spawn.
  Surfaces: `talk vendor` (NPC menu → pick → that vendor's ware menu), `talk widow` (wares, no line),
  `buy bread` (cross-vendor menu), `buy candle` (same-vendor menu), `buy herring` (single match).

The **inn scenario is complete** end to end (#115 locked exits, #117 wares authoring, #119 buy, #121 talk shows
wares): talk to the innkeeper, fetch the coins, pay two, receive the key, pass the locked stair.

`Countable items` **PR1 complete** (issue #124) — instances of a countable kind list as one line with a count and
are designated as one candidate (`take coin` over three coins takes one, no menu of identical lines). PR2
(`take N` / `drop N`) follows below:

- **Domain** — `Item` / `ItemTemplate` gain a nullable opaque `kindRef` (the seed entry's authoring id, copied
  template → instance — the `opens` precedent; a plain `String`, compared, never resolved) and a false-default
  `countable` flag. Shared gate `Item.requireValidKind`: a present handle is non-blank, countable ⇒ kind present,
  countable ⇒ not a container. New `ItemPile` VO (`core/model/item/`): **derived, never stored** — `pilesOf(items)`
  groups countables by kind, every other item is a pile of one (first-appearance order); members held in id order;
  `pick(n)` (first n by id; a count outside `1..size()` is a plain `IllegalArgumentException`, the shortfall being
  the interaction's question), `representative()`, `size()`, `idToken()` (`kind:<handle>` for a countable pile,
  else the item id) + static `requireWellFormedToken`. Implements `Designatable` (matches the shared short
  description).
- **Select** — `SelectSceneItemSubcase` / `SelectInventoryItemSubcase` / `SelectContainedItemSubcase` bind
  `T = ItemPile` (provision `ItemPile.pilesOf(...)`, token gate `ItemPile.requireWellFormedToken`). Take, Drop and
  TakeFrom hand over `pile.pick(1).get(0)`; Examine reveals `pile.representative()`. Their own presenter ports
  keep `Item` / `ItemId`.
- **Presentation** — `presentScene`, `presentSceneEntered`, `presentCarriedItems` and `presentContainerContents`
  take `List<ItemPile>`. `ItemRenderer.pileLine` ("A copper coin. (3 total)") serves the ground, the keeping, a
  container's contents and the disambiguation menu; the four item presenters arm menus with `pile.idToken()`.
- **Seed / persistence** — reader key `countable:` (absent = false) → `ItemEntry.countable`, placed between `spawn`
  and `opens` so no two booleans are adjacent in the positional carrier; the gate and `YamlGameSeedSource.toTemplate`
  both set `kindRef(entry.getId())`, so loot and bought wares pile with their kind. `V21__item_kind_and_countable.sql`;
  `ItemDbEntity` maps both columns by name.
- **Content** — `itm3` (copper coin, `scenes.yaml`) and `itm15` (green-crusted coin, `scenes2.yaml`) are countable;
  the `scenes.yaml` header documents the key. A play DB seeded before V21 keeps kindless coins — reset the volume.

`Countable items` **PR2 complete** (issue #124) — `take 3 coins` / `drop 2 coins`: a quantity on the two
inventory verbs, over the PR1 `ItemPile`. No model change, no migration, no new port:

- **Parser** — a leading all-digit token followed by more words is the quantity, with the `isMenuNumber` shape
  (positive, ≤ 9 digits); `0` or an over-long number ⇒ unknown. With a count above 1 the last word loses one
  trailing `s` (`3 coins` designates `coin`; irregular plurals unsupported). Quantity + `from` ⇒ unknown
  (`take N … from …` deferred, never silently one). `take 3` alone keeps `3` as the target; `take the 2 coins`
  is not recognised (the number must be the first word). `TakeCommand`/`DropCommand` carry `quantity` (1-arg
  constructors default to 1).
- **Input ports** — `playerTakesTarget(String, int)` / `playerTakesChosenCandidate(int, List<String>, int)`, Drop
  likewise (signatures replaced, no overloads).
- **Use cases** — Take: anchored refusal → shortfall `presentNotThatMany(ItemPile, int requested)` → one lock-aware
  block holding N versioned saves (`pile.pick(n)`, first n by id), all or nothing; any loss ⇒
  `presentItemGotAway(representative id)`; success `presentItemsTaken(List<Item>)` (replaces `presentItemTaken`).
  Drop: shortfall → plain `doInTransaction` with N saves → `presentItemsDropped(List<Item>)`; the propagation pin
  extended to N. No new throw in the use case: a count < 1 hits `ItemPile.pick`'s precondition → `presentError`.
  A non-countable is a pile of one, so `take 2 dagger` is a shortfall.
- **Menu path** — the count survives a disambiguation menu through the dispatcher slot on `AffordanceContext`
  (see the conversation-dispatcher entry in `project-context-extended.md`; design-notes §9).
- **Terminal** — `ItemRenderer.renderItemsTaken`/`renderItemsDropped` (one item reads as before; several:
  "You take 3 copper coins."), `renderNotThatManyHere` ("There are only 3 copper coins here.") /
  `renderNotThatManyCarried` ("You are carrying only 3 copper coins."); `English.nounPhrase` (drops the full stop
  and one leading article) composes with `English.quantity`. Guidance lists `take [n] <target>` /
  `drop [n] <target>`.
- **Deferred** — `take N … from …`, `take all coin`, authored plurals for irregular nouns.

Tests: 746 unit (Surefire, DB-free) + 37 integration (`*IT`, Failsafe, **ephemeral Testcontainers
Postgres** via `AbstractPostgresIT` + `@ServiceConnection` — isolated from the `docker-compose` play DB
and from prior runs; issue #17). Not yet: `look <exit>` (awaits an `Exit` description), `examine`
over carried items (needs a composite ground∪keeping provisioner), **container capacity** (the first
genuine container↔contents invariant — its consumer, take-from, now exists; design-notes §2),
**player revive/respawn + NPC de-aggro**
(#87 step 1 ended the session on death; boot-with-dead-player and reviving a fresh incarnation without a
still-`hostile` NPC attacking it are the deferred next slice), **corpse decay** (corpses accumulate
forever — a future decay ticker is a natural `[thread #3]` customer), the outbox **event spine** (both
tickers still poll; NPC retaliation is a persisted *stance* polled by the tick, not an event — corpse
minting stayed inline in #93 because it must be atomic with the death; the spine's first customer stays a
discrete fact wanting *decoupling*, like accumulating on-death effects or witness propagation), blackjack
stakes (the trigger that would mint the round aggregate — see design-notes §9).
