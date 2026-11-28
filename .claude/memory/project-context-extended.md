# game-clean — extended context

> **Charter — deep reference for current facts, recipes, conventions.**
> This file owns the **on-demand deep reference** for what exists today: domain
> model overview, use-case inventory, infrastructure adapters, persistence /
> security / frontend / test specifics, code conventions (Lombok shape, mapper
> wiring, naming patterns), end-to-end recipes, and recorded methodology
> deviations.
>
> - Update when a convention changes, a pattern is added, a new adapter family
>   appears, or a recipe needs revising.
> - Facts only. Rationale ("why we chose X over Y") belongs in `design-notes.md`.
> - Quick-reference one-liners belong in `project-context.md`, not here.

## Persistence (Spring Data JDBC + MapStruct + Flyway, no ORM)

Established by the scenes persistence spike, repeated for each aggregate. Lives under
`infrastructure/persistence/{aggregate}/` (`scene/`, `player/`, `item/`, `npc/`, `clock/`, `daytime/`).

- **DB entities** — `*DbEntity` (e.g. `SceneDbEntity`, `ExitDbEntity`): plain Lombok
  `@Data` holders, single no-arg constructor (so Spring Data JDBC + MapStruct both bind
  cleanly). Spring Data JDBC annotations: `@Table`, `@Id`, explicit `@Column("snake_case")`
  (the default naming leaves camelCase unquoted → folded lowercase, so be explicit). Owned
  children map via `@MappedCollection(idColumn = "...")` on the parent (the child carries no
  back-reference field).
- **Repository** — `*SpringDataRepository extends CrudRepository<*DbEntity, String>`. Infra
  plumbing, *not* a domain port; the use case depends on the `*OutputPort` whose adapter (added
  with the use case) delegates here.
- **Mapper** — `*DbEntityMapper` (MapStruct, `componentModel = "spring"`). Domain ↔ DbEntity. Every VO
  conversion rides one of two shared `default`-method interfaces the mapper `extends`, selected by MapStruct
  on source + target type (no `@Mapping` unless names mismatch, **zero `expression`s** anywhere, #83):
  `ScalarConverter` (`infrastructure/mapping/`, layer-neutral) for single-scalar text forms (id VOs,
  `Chance` as `num/den`), and `CompositeDbConverter` (`infrastructure/persistence/common/`) for `@Embedded`
  composites (`HitPointsDbEntity`; `LocationDbEntity`, the sealed VO's `(kind, ref)` encoding with the
  exhaustive `switch` inside the converter; `LockDbEntity`, an exit's nullable lock — embedded in an owned
  child entity, `@Embedded.Nullable`, both columns null = no lock). A VO with a convenience constructor beside
  its canonical one (`Exit`) puts `@Builder` on the canonical constructor: MapStruct then builds through the
  builder instead of failing on ambiguous constructors. Re-wrapping runs the VO's own validation. Builds the domain
  aggregate through its Lombok builder — requires `lombok-mapstruct-binding` in the annotation-processor
  path (order: lombok → binding → mapstruct). Gotcha: restructuring a DB-entity property ripples into
  derived-query method names (embedded fields are reached by path, e.g. `…HitPointsCurrent…`).
- **Writes vs reads** — two write paths by whether the aggregate carries a Spring Data `@Version`.
  *Version-less* aggregates (`Scene`, `Player`, `GameClock`) write via `JdbcAggregateTemplate.insert`
  (assigned String ids would otherwise be treated as updates). *Versioned* aggregates (`DayPhaseLog`, `Item`,
  `Npc` since V8) write via plain `repository.save`, which decides insert-vs-update from the version (0 →
  insert; >0 → update-with-optimistic-check) and so needs neither `existsById` nor `JdbcAggregateTemplate`. Reads via the
  repository. (Spring Data JDBC increments the version on insert, so a freshly saved versioned row is at 1 —
  design-notes §5.)
- **Exception translation** — each adapter method wraps Spring's `DataAccessException` into
  `PersistenceOperationsError`. The catch is **narrow** (`DataAccessException`, not `Exception`), so a stray
  programming bug rides raw to the use case's catch-all instead of being mislabelled a persistence fault. The
  **read** methods (`findScene`/`findPlayer`/`findItemsInScene`/`findItemsHeldBy`) catch `DataAccessException |
  InvalidDomainObjectError`: a corrupt stored row fails the validating constructors during reconstitution, and
  that is an *integrity fault* of the port (the store is valid by provenance), so it too becomes a
  `PersistenceOperationsError` — never a domain-input invalidity (design-notes §2/§3).
- **Schema (Flyway)** — migrations in `src/main/resources/db/migration/`: `V1` scene + exit, `V2` player,
  `V3` item, `V4` game_clock, `V5` day_phase_log (with a `version` column), `V6` item mobile location
  (`scene_id` → `(location_kind, location_ref)`) + `version`, `V7` npc (`current_scene_id` + a move-chance
  pair; no FK), `V8` npc hit points (`(hit_points, max_hit_points)`) + `version`, `V9` scene mini-game child
  table, `V10` npc move chance collapsed to one `move_chance` varchar (`num/den` text + shape CHECK, backfilled
  from the V7 pair), `V11` npc `hostile` boolean + `attack_chance` varchar (`num/den` text + shape CHECK, #66),
  `V12` player `(hit_points, max_hit_points)` embedded pool + `version` (#66 — an NPC counterstrike makes the
  player a second writer), `V13` item `container`, `V14` item `anchored` (#90), `V15` npc `corpse_ref` (#93),
  `V16` `npc_saying` child table (#104), `V17` exit `(lock_ref, locked_description)` nullable (#115 — the embedded
  `LockDbEntity`), `V18` item `opens` nullable (#115), `V19` item `currency` boolean not null default false
   (#117), `V20` `npc_offer` child table `(npc_id, idx)` PK + `unique (npc_id, ref)` (#117 — the `npc_saying`
   pattern applied to wares; no CHECK on `price`, the `npc.max_hit_points` precedent: its lower bound is the
   domain gate's), `V21` item `kind_ref` varchar(64) nullable + `countable` boolean not null default false (#124 —
   no backfill: the authoring handle was never stored, so older rows stay kindless and list one by one; the
   countable invariant is the domain gate's, no CHECK). A composite PK on an owned child
  `(scene_id, name)` enforces a domain uniqueness invariant at the DB level. A merged migration is immutable
  (fix forward with a new `Vxx`); `V6` is the first to *alter* an existing table. Cross-aggregate references (`exit.target_scene_id`, `player.current_scene_id`)
  carry **no FK** — resolution is a use-case rule yielding a domain outcome, not an FK violation.
- **Player family** (`infrastructure/persistence/player/`) — now mirrors the **npc** family (versioned) rather
  than the version-less scene family (since #66): `PlayerDbEntity` (`@Table("player")`, `@Column("current_scene_id")`,
  an `@Embedded.Nullable HitPointsDbEntity` over `(hit_points, max_hit_points)`, and `@Version`),
  `PlayerDbEntityMapper` (extends `ScalarConverter` + `CompositeDbConverter` — id/scene ↔ String, hit points ↔
  the embedded shape), `PlayerSpringDataRepository`, `SpringPlayerRepositoryAdapter` implementing
  `PlayerRepositoryOperationsOutputPort` — the **version-driven `save`** (replacing the old
  `existsById`/`aggregateTemplate` upsert; wraps `OptimisticLockingFailureException → OptimisticLockingError` so
  a move losing to a counterstrike is reacted to); `findPlayer` catches `DataAccessException |
  InvalidDomainObjectError` (a corrupt row is an integrity fault). The adapter no longer holds
  `JdbcAggregateTemplate`.
- **Npc family** (`infrastructure/persistence/npc/`) — `NpcDbEntity` (`@Table("npc")`, `current_scene_id`,
  a `move_chance` and an `attack_chance` varchar each holding `num/den` text (#66), a `hostile` boolean (#66),
  an `@Embedded.Nullable HitPointsDbEntity` over `(hit_points, max_hit_points)`, and `@Version` since V8),
  `NpcDbEntityMapper` (extends `ScalarConverter` + `CompositeDbConverter`; `moveChance`/`attackChance`/`hostile`
  map by name, only the `currentScene ↔ currentSceneId` name mismatch is declared),
  `NpcSpringDataRepository` (living-only derived queries traversing the embedded path —
  `findByCurrentSceneIdAndHitPointsCurrentGreaterThan` / `findByHitPointsCurrentGreaterThan`; `findById` +
  `count` from `CrudRepository`), `SpringNpcRepositoryAdapter` implementing `NpcRepositoryOperationsOutputPort`
  — the **version-driven `save`** (mirrors the item adapter; wraps `OptimisticLockingFailureException →
  OptimisticLockingError`); reads catch `DataAccessException | InvalidDomainObjectError` (a corrupt row is an
  integrity fault). `findNpc(NpcId)` loads a single living NPC (`findById` + filter `!isDead()`) for the
  counterstrike execution. **Owned children are lists** keyed by an `idx` column so authored order survives
  (`sayings` V16, `offers` V20); their element ↔ VO conversion rides two `default` methods on the mapper
  (`toOffer` / `toOfferEntity`, no `@Mapping`, no `expression`) — which re-runs the VO's own gate on the way
  back, so a stored row the domain would refuse is a `PersistenceOperationsError` integrity fault of the read.

### Test layering — Surefire (unit) vs Failsafe (integration)

- **Unit tests** = `*Test`, run by Surefire in the `test` phase, **DB-free** (domain + use cases
  with mocked ports). The model and ArchUnit tests are here. (Live counts: `project-context.md`.)
- **Integration tests** = `*IT`, run by Failsafe in the `verify` phase (Failsafe execution is
  wired explicitly in `pom.xml`), against an **ephemeral Testcontainers Postgres owned by the test
  run** — `@DataJdbcTest` + `@AutoConfigureTestDatabase(replace = NONE)` for the slices,
  `@SpringBootTest` for the two commit-observing ITs. Every IT extends
  `infrastructure/AbstractPostgresIT`, which starts one **singleton** `PostgreSQLContainer`
  (`postgres:15.12`, matching `docker-compose.yaml`) and wires the datasource via Boot's
  `@ServiceConnection` — no hardcoded `localhost:5432`, no datasource in
  `src/test/resources/application.yaml`. `@DataJdbcTest` rolls back each test; the two
  `@SpringBootTest` ITs commit and clean up in `@AfterEach` (kept as intra-run order-independence
  insurance). Flyway migrates the fresh container at context startup. Slice tests live under
  `infrastructure/...` so they find `@SpringBootApplication`.
- So `mvn test` stays DB-free; `mvn verify` needs only **Docker** up (it no longer uses the
  `docker-compose` play DB — see the Testcontainers isolation note below). Each `mvn verify` gets a
  pristine container, so the old "reset the volume first" ritual is retired (issue #17).

## Transactions (explicit demarcation, no blanket `@Transactional`)

`core/port/transaction/TransactionOperationsOutputPort` — lean 3-method canon over plain
`Runnable`/`Supplier`: `doInTransaction(readOnly, …)`, `doInTransactionWithResult(readOnly, …)`, and the
lock-aware `doInTransactionWithResult(action, onLockDetected)` (+ no-readOnly `default` overloads). Usage
rule: validation and reads run **outside** the transaction; only persistence (later, event dispatch) runs
**inside**; the presentation is the **statement after the block** (branching on what a result-returning
block settled — a use-case-private enum or value type), never inside it. There is **no after-commit or
after-rollback hook**. Failure is expressed by **throwing** (unchecked) — caught at the use case's outermost
checkpoint; there is deliberately no `rollback()`.

- Adapter — `infrastructure/transaction/SpringTransactionAdapter` (plain Lombok class, not
  component-scanned), backed by Spring `TransactionTemplate` (`TransactionSynchronizationManager` only to
  refuse a lock-aware block joined to an active tx). **No cache coupling** (project has no cache);
  the methodology's `CacheInvalidationOnRollback` seam is added only when a cache appears.
- The lock-aware overload catches `OptimisticLockingError` around the template (already rolled back) and
  returns the caller's loss value; a `null` loss value is rejected, and a block joined to an active
  transaction is refused with `TransactionOperationsError`. The outermost-refusal test drives a minimal real
  `AbstractPlatformTransactionManager` — a **mocked** `PlatformTransactionManager` never marks a transaction
  active. Use case tests stub the port through `core/usecase/TransactionPortStubs` (one stub per overload,
  shared by success and error paths).
- Demarcation faults have their own currency — a begin/commit/unexpected-rollback failure surfaces as a Spring
  `TransactionException`, which the two `doInTransaction*` methods catch **narrowly** (`TransactionException`,
  never `Exception`) and wrap into `core/port/transaction/TransactionOperationsError` (unchecked, mirroring
  `PersistenceOperationsError`). Narrow on purpose: the action running inside already throws
  `PersistenceOperationsError`, so a broad catch would double-wrap it and swallow the rollback trigger — the
  inverse of the persistence read adapter's deliberately wider catch (design-notes §5).
- Wiring — `infrastructure/transaction/TransactionConfig` declares both `TransactionTemplate` beans
  (read-write `@Primary` + `@Qualifier("read-only")`) and the adapter as an explicit `@Bean`.
- Deliberately **leaner than `cargo-clean`'s** legacy adapter: dropped its `*WithResult`
  after-commit/rollback variants (broken `AtomicReference` timing), its `rollback()`, and its
  `CacheManager` coupling. Rationale in design-notes §5 (Explicit transaction demarcation).
- Tested by `TransactionOperationsIT` (`@SpringBootTest`, ephemeral Testcontainers Postgres, no
  test-managed rollback) — **not** a `@DataJdbcTest` slice, because commit/rollback must be observable.

## Use cases, composition root, and the startup seeder

Established by the `ConstructWorld` vertical, now the `InitializeGame` use case (`core/usecase/initialize/`).

- **Use case shape** — input port (`{Name}InputPort`, all interactions `void`), framework-free
  `{Name}UseCase` (`@RequiredArgsConstructor`, `@FieldDefaults(makeFinal, PRIVATE)`, ports as
  `presenter` + `*Ops` fields), and a co-located `{Name}PresenterOutputPort extends
  ErrorHandlingPresenterOutputPort` (base lives in `core/port/`). Input crosses as primitives, never
  domain types: a *driving* command adapter pushes a bare value when it is a single value
  (`Look`/`look(String playerId)` — no DTO) or `*Entry` DTOs when it has structure; `InitializeGame`
  instead takes **no argument** and **pulls** its `GameSeed`/`*Entry` carriers from
  `GameSeedSourceOperationsOutputPort` (those DTOs live in `core/port/seed/`, the output-port contract,
  not the use-case package — design-notes §3). Either way, value objects are constructed inside the use
  case, never by adapters.
- **Read-only use cases take no transaction.** `Look` (`core/usecase/explore/`) reads through the
  persistence ports and presents directly — no `TransactionOperationsOutputPort` collaborator at all. Outcomes (missing player, dangling current scene) are reached by
  branch-and-present, the error catch-all by the outermost `try`. Summary-goal package `explore/`
  (looking around; later `look <target>` / `move`).
- **Subcase (shared, reusable interaction logic)** — `core/usecase/orient/` holds the project's first
  subcase: `OrientPlayerSubcaseInputPort.playerGetsBearings()` / `OrientPlayerSubcase`, a **guarded
  prologue** reused by `look`/`move` (resolve ambient player → resolve their current scene). Its own
  presenter port `OrientPlayerPresenterOutputPort` is **flat** — it extends nothing and no parent port extends
  it; the concrete presenter implements it beside the parent's own port (#81), and the parent is handed one
  presenter instance the subcase shares. On a missing player / dangling current scene
  it presents the outcome and throws the marker `SubcaseAlreadyPresented` (`core/port/`); on success it
  *returns* `OrientPlayerResult` (player + scene). Parents delegate their opening and swallow the marker in
  a dedicated `catch (SubcaseAlreadyPresented)` ahead of the catch-all — enforced by
  `SubcaseMarkerGuardArchitectureTest` (#110), whose guard is lexical: **call a subcase port directly in the
  interaction method's `try`**, never from a lambda or a private helper (reported even when a guarded `try`
  invokes it), and keep the `SubcaseInputPort` suffix, by which the rule recognizes ports. Tested directly
  (`OrientPlayerSubcaseTest`); parent unit tests mock the subcase (design-notes §4). The second subcase
  family, `core/usecase/select/`, owns the target-disambiguation dialogue: `AbstractSelectTargetSubcase<C, T extends Designatable>`
  (one-level Template Method, generic in its coordinate *and* candidate type, #67; `final` template methods,
  two type-bound hooks — `provisionCandidates(C)` and the eager `requireWellFormedToken(String)`) with concretes
  `SelectSceneItemSubcase` (`SceneId` → scene ground; `examine`/`take`), `SelectInventoryItemSubcase`
  (`PlayerId` → player's keeping; `drop`), `SelectContainedItemSubcase` (`List<ItemId>` → the union of those
  containers' contents; `take … from …`, whose parent resolves the container set itself, #107) and
  `SelectSceneNpcSubcase` (`SceneId` → living NPCs in the scene;
  `hit`/`talk`), each holding its repository port and provisioning its own candidates — parents pass only the
  coordinate. Its `SelectTargetPresenterOutputPort<T>` stays ⟂ the orient port (flat composition on one concrete
  presenter), and its outcomes are named provenance- and type-neutrally
  (`presentTargetNoLongerAvailable(String idToken)`) with per-presenter English (design-notes §4).
- **Composition root** — `infrastructure/UseCaseConfig` declares each use case `@Bean
  @Scope(PROTOTYPE)`, return-typed to the **input port interface** (impl hidden from the container),
  assembled with explicit `new` (no Spring stereotype on core classes). **Presenters and subcases are
  `new`ed inside the factory, not injected as beans** (no presenter is a `@Component`): the factory `new`s
  its presenter and passes that one instance to both the use case and any subcase it drives — `InitializeGame`
  included (`new LoggingInitializeGamePresenter()`). Trade-off + testing corollary (a presenter is not
  bean-swappable → unit tests mock it, ITs assert persisted state) in design-notes §6.
- **Loading a prototype use case from an adapter** — inject the Spring `ApplicationContext` and call
  `appContext.getBean(XxxInputPort.class)` at the start of each interaction (cargo-clean
  `BookingController` idiom; rationale/trade-off in design-notes §6). A singleton adapter
  fetches per interaction, never holds the prototype (that would defeat the scope).
- **Persistence adapter** — `Spring{Aggregate}RepositoryAdapter` (`@Component`): emptiness via
  `repository.count() == 0`, writes via `JdbcAggregateTemplate.insert(mapper.toDbEntity(...))` (insert
  — ids are assigned); Spring `DataAccessException` wrapped in `PersistenceOperationsError`, reads also
  wrapping a reconstitution `InvalidDomainObjectError` as an integrity fault (see Persistence above).
- **Game seeding** — split into a *driven source adapter* and a *thin driving adapter*.
  `infrastructure/world/YamlGameSeedSource` implements **three** ports over one lazily memoized seed snapshot:
  `GameSeedSourceOperationsOutputPort` (it reads
  `world/scenes.yaml` via `GameSeedYamlReader` + the configured starting scene and returns the `GameSeed`,
  wrapping any `IOException` in `GameSeedSourceOperationsError` (presented, not fail-fast). The use case
  *pulls* that as Checkpoint 1), `CorpseBlueprintSourceOperationsOutputPort` (#93) and
  `WareTemplateSourceOperationsOutputPort` (#119) — each pull re-validates its kind-specific rules
  (blueprint: container without a ground-spawn rule; ware: neither container nor anchored) and surfaces faults
  in its own port-error currency, never double-wrapped. `infrastructure/world/GameSeeder` (plain singleton, *not* an
  `ApplicationRunner`) is now logic-free: it fires `InitializeGame` via `seed()` (one `getBean` prototype
  pull, no return used). Idempotent (the use case's seed-if-empty / create-if-absent / spawn-if-none
  guards), so it is invoked unconditionally by `BootSequence`'s ordered runner on every interactive boot.
  Replaces the former `WorldSeeder` + `PlayerSeeder` pair; the world→player→items order is internal to the
  use case (design-notes §3/§4/§6). Presenter `LoggingInitializeGamePresenter` logs the outcome to file.

## Boot orchestration, config catalog, and the terminal shell

Established by the JLine entry-point work (issue #6).

- **`BootSequence`** (`infrastructure/`, a `@Configuration`) declares two `@Order`-ed `ApplicationRunner`
  beans — `@Order(1)` fires `gameSeeder.seed()`, `@Order(2)` fires `consoleSession.start()` — co-located so
  the order is one readable declaration. **No imperative `seed(); start();` body**: each runner is an
  independent inward fire, which removes the return-of-control site an outcome-dependent branch could creep
  into (unidirectional flow > imperative visibility; design-notes §6). Boot-time *ordering* of driving
  adapters is a composition-root concern; *business sequencing* (world→player→items) is not — it lives
  inside `InitializeGame`. Class-level `@ConditionalOnProperty(game.terminal.enabled)` gates both runners,
  so test slices get neither — they never seed implicitly, block on a console, or grab a system terminal.
  (`@Order` on `ApplicationRunner` beans is unchanged on Boot 4 — see `spring-boot-4-notes.md`.)
- **Two adapters, one terminal** — `TerminalConfig` declares the JLine `Terminal` + `LineReader` as
  shared singleton *infrastructure resources* (`@Bean(destroyMethod = "close")` on the terminal), guarded
  by `game.terminal.enabled`. The driving `ConsoleSession` and the driven `TerminalScenePresenter` both
  inject them; sharing a *resource* (not an *adapter*) keeps the two on opposite hexagon sides without a
  doctrine breach (design-notes §7).
- **Command parsing + the controller seam** (issue #8, retiring the spike) — `CommandParser` (tokenizer +
  verb registry, `infrastructure/terminal/`) turns a line into a `Command` intent
  (`LookCommand`/`QuitCommand`/`UnknownCommand` — infrastructure-local, never crosses into core).
  `ConsoleSession` is now a thin **controller**: read → `parse` → dispatch (`QuitCommand` breaks the loop;
  `LookCommand` pulls a prototype `LookInputPort` via `getBean` and calls `look(game.player.id)`;
  `UnknownCommand` echoes a hint). The `Look` use case drives `TerminalScenePresenter` (now implementing
  `LookPresenterOutputPort`), so the console no longer touches the presenter. ANTLR deferred — rationale
  in design-notes §9. Adding a command/synonym = one `register(...)` line in `CommandParser`.
- **Conversation dispatcher** (`infrastructure/terminal/conversation/`, issues #55/#72) — continuing a
  multi-step dialogue is routed by *kind*, not hardwired. `AffordanceContext` holds one armed **sealed**
  `Affordance` (`AffordanceKind getKind()`), one carrier per family (#79): selection dialogues arm a
  `SelectionAffordance(kind, List<String> tokens, int quantity)` via `offer(kind, tokens)` — the quantity is the
  one field the core did not compute: `ConsoleSession` stamps the player's typed count with
  `rememberTypedQuantity(n)` before dispatching `take N`/`drop N`, `offer` copies it in, `clear()` resets it to 1,
  and `AbstractSelectionConversation.resumeWith(ordinal, offer, quantity)` relays it (only `Take`/`Drop` use it;
  #124); an ephemeral dialogue (blackjack)
  arms an `EphemeralAffordance(kind, Object payload)` — an **opaque envelope** written by the driven presenter,
  never read by the shell — via `arm(kind, payload)`. The XOR is structural (not a half-empty record); `kind` is
  a pure routing key. A
  `Conversation { kind(); default continuedBy(Command); resume(Command, Affordance) }` handler per dialogue is
  `new`ed in `UseCaseConfig`; `ConsoleSession` injects `List<Conversation>` — the **container is the resumer
  map** — asserts at startup that every `AffordanceKind` has a handler, and gives the armed conversation
  **first crack** at each parsed line through its `continuedBy` predicate (default: a bare-number
  `SelectCommand`, suiting the selection family on `AbstractSelectionConversation`); a refused line clears the
  affordance (abandonment — the forfeit for an ephemeral dialogue) and dispatches normally. Handlers:
  `Examine`/`Take`/`TakeFrom`/`Drop`/`Hit`/`Talk`/`BuyConversation` (Template-Method base; `TakeFrom` has its own
  `AffordanceKind.TAKE_FROM` because its resume re-validates against containers, not the ground) and `BlackjackConversation` (implements
  `Conversation` directly — the first *verb-continued* dialogue: `hit`/`hit me`, `stand`/`stay`,
  `game`/`table`, plus `play` folding to the anytime table view; it casts the payload back to
  `BlackjackRound`, the `SelectCommand` cast's twin). Each handler pulls a fresh prototype use case per
  resume (`getBean`). An affordance kind names the *resuming* conversation, not the arming use case: the `BUY`
  menu is armed both by an ambiguous `buy` and by `talk` to a peaceful vendor showing its wares
  (`TerminalTalkToNpcPresenter.presentNpcShowsWares`, #121), and a `TALK` menu resumed onto a vendor re-arms as
  `BUY` — the dispatcher never clears after a resume, and `offer` replaces the armed affordance. Emergence ledger: kind-routing at the second number-continued dialogue (`take`),
  confirmed by the third (`drop`); `continuedBy` moved onto the handler at the first non-number continuation
  (`blackjack`), exactly as reserved. Rationale: design-notes §9.
- **`GameConfigurationProperties`** (`infrastructure/`) — the single catalog of every `game.*` property,
  nested static classes per group (`World.seedLocation`, `Terminal.enabled`). Constructor-bound, Lombok,
  `@DefaultValue` (bare on nested groups). Enabled via `@EnableConfigurationProperties` on
  `GameCleanApplication`. Caveat: `@ConditionalOnProperty` guards still read `game.terminal.enabled` raw
  from the `Environment` (a condition can't consult a bound bean), so that key is bound here *and* named
  in the guards.
- **Logging** — `src/main/resources/logback-spring.xml` sends all logs to `./logs/game-clean.log` with
  **no console appender** (JLine owns the console); `spring.main.banner-mode=off`.
  `src/test/resources/logback-test.xml` restores console logging for the build (takes precedence on the
  test classpath). `logs/` is git-ignored.
- **Test seam** — `InitializeGameIT` (`@SpringBootTest`, terminal off) drives the `InitializeGame` use
  case through the composition root by firing the no-arg `systemInitializesGame()` — the use case now
  *pulls* the seed itself through the real `YamlGameSeedSource`, so the test no longer reads entries — and
  asserts the **persisted state** (the presenter is `new`ed, not a mockable bean) over two runs to prove
  idempotency. `BootSequenceTest` (unit) pins each `@Order`-ed runner firing only its own adapter and that
  seeding's `@Order` precedes the console's (read by reflection). `InitializeGameUseCaseTest` additionally
  covers the seed-source failure path (stubbed to throw → `presentError`).

## The NPC command channel (policy → command → executing interaction)

Established by NPC retaliation (#66 step 2). One actor's decided action reaches another interaction without a
use case ever calling a use case: it goes **out** through a driven port and back **in** through a driving
adapter — the sanctioned bridge between interactions (design-notes §8). The pipeline, end to end:

1. **Decide (read-only policy).** `AnimateNpcs` reads one snapshot and derives each NPC's action (strike /
   wander / nothing), owning all the dice. It writes nothing.
2. **Dispatch (driven port).** It calls `NpcCommandsOutputPort.dispatchStrike(NpcId)` /
   `dispatchWander(NpcId, exit)` — the port methods *are* the core-side command vocabulary (no message type in
   core, the outbound twin of a presenter port).
3. **Adapt out.** `SpringNpcCommandDispatchAdapter` (`infrastructure/npc/command/`) builds an infra
   `NpcCommand` record (`StrikePlayer`/`WanderThrough` — the sealed set mirroring the terminal's `Command`
   set), flattens `NpcId → asString()`, and `channel.send(MessageBuilder.withPayload(cmd).build())`.
4. **Channel.** `NpcCommandChannelConfig` declares a Spring Integration `DirectChannel` bean
   (`npcCommandChannel`) — **synchronous, in-band**: `send()` runs the subscriber inline on the ticker thread
   and returns only after the executing interaction completes. Gated by `game.terminal.enabled` with the rest
   of the interactive runtime.
5. **Adapt in (driving adapter).** `NpcCommandSession` (the `ConsoleSession` sibling) subscribes at
   `@PostConstruct`, exhaustive-`switch`es the received `NpcCommand`, and pulls a fresh prototype executing use
   case per command (`FightNpc.npcStrikesPlayer` / `Wander.npcWandersThrough`). No decisions, renders nothing.
6. **Execute.** The executing use case re-validates at execution (L2 — the player may have moved/died between
   decision and blow), writes in its own narrow transaction, and narrates its own outcome via `printAbove`.

**Why synchronous, no outbox:** durability follows the message's *source*. A command derived from persisted
stance, re-derived every tick, costs one round if lost — the polling loop is the retry mechanism. Going async
is a composition-root swap (a queue/executor channel) with the port and both adapters untouched; that is the
argument for taking the Spring Integration dependency rather than hand-rolling one. **Dependency:**
`spring-boot-starter-integration` (Boot 4.0.6 pins Spring Integration 7.0.4); a bare `DirectChannel` used
manually needs no `@EnableIntegration` (see `spring-boot-4-notes.md`).

## Recipe — running and driving the terminal app

Launch in a **real terminal** with `.claude/scripts/run-app.sh` (discovers a JDK 21+ via
`GAME_CLEAN_JAVA`, `JAVA_HOME`, an IntelliJ-managed JDK, or PATH, and runs the fat jar; it also
`unset`s any inherited `SPRING_CONFIG_ADDITIONAL_LOCATION`, whose value some shells path-mangle into a
non-existent dir and fail startup). Build the jar first if absent: `mvn -DskipTests package`.

The app reads from a TTY; to drive it without one (Claude sessions, CI smoke checks), **script and
*pace* stdin** into the launcher:

```
{ printf 'look\n'; sleep 3; printf 'bye\n'; } | .claude/scripts/run-app.sh 2>&1 | tail -n 20
```

- **Non-TTY ⇒ JLine dumb terminal.** ANSI styling is stripped and cursor choreography is absent, so
  this verifies output **content and ordering**, not visual rendering. The redraw-preserves-your-input
  nicety stays a human-at-a-real-terminal check.
- **Pace the input** (interleaved `sleep`) to let time-based / async `printAbove` events fire.
- **Movement is `go <exit>` / `move <exit>`** — a bare direction (`north`) is an unrecognized command.
- **Start from a fresh play DB** for a scripted scenario: seeding is idempotent and world-wide, so a DB seeded
  earlier (or seeded from the other world) keeps its old spawns. `docker compose down -v && docker compose up -d`
  (wipes all play state), then launch — add `--world scenes2.yaml` for the harbour world. Em dashes print as `�`
  in the dumb terminal; that is the non-TTY encoding, not a renderer bug. Items spawned before a new item fact
  existed never gain it (e.g. coins seeded before V21 have no kind, so they list one per line rather than as
  "A copper coin. (3 total)") — another reason to reset.
- **Never via Maven** — `mvn spring-boot:run` / `exec:java` make Maven own stdin/stdout ⇒ forced dumb mode.
- Use this for **adapter smoke checks** and the wall-clock / concurrency exploration of thread `#3`; test
  game *logic* via JUnit on the use-case layer. See the testability stance in `design-notes.md`.

> **Testcontainers isolation (issue #17) — the play DB and the test DB are now fully decoupled.**
> `*IT`s run against an ephemeral Testcontainers Postgres (`AbstractPostgresIT`), **not** the
> `docker-compose` `gameclean-db`. So `run-app.sh` seeding `scn1`–`scn4` into the compose DB no longer
> affects `mvn verify` at all, and each verify run gets a pristine container — the former "reset the
> volume before verifying" ritual is gone. The compose DB stays purely for *playing* the game
> (`run-app.sh`) and for schema inspection via the read-only MCP; it is no longer where tests write.
> `mvn verify` needs **Docker** running (Testcontainers reaches the daemon directly); a transient
> "Could not find a valid Docker environment" at container start surfaces as a `NoClassDefFoundError:
> Could not initialize class AbstractPostgresIT` across all ITs (the static-singleton init failing) —
> retry, it is a daemon-connectivity flake, not a test failure.

> **Note — exit order.** Spring Data JDBC returns the `@MappedCollection` exits unordered (no `ORDER BY`).
> `TerminalScenePresenter` therefore **sorts exit names alphabetically at render time** — exit ordering is
> a *presentation* concern, kept out of the domain and the adapter. (Resolved the spike's
> non-determinism; `look scn1` now shows `Exits: east, north`.)

## Recipe — leak-scan `.claude/` before publishing

`.claude/` is versioned on a public repo; only `settings.local.json` is git-ignored
(it holds machine-local absolute paths, the username and the JDK location). Before
any commit/push that touches `.claude/`, confirm the publishable content is clean:

```
# The path/tooling fragments are literal and generic; replace each <placeholder>
# with your own machine/institution string. Do NOT write those real strings into
# this file — describe them as categories, or the scan would flag (and republish)
# its own recipe.
grep -rniE 'C:/Users|/c/Users|\.jdks|<local-username>|<institution>|<internal-host>|<internal-tooling>' \
  .claude --exclude=settings.local.json     # expect: no matches
git check-ignore .claude/settings.local.json  # must still print the path
```

- Clean scan **and** `settings.local.json` still ignored ⇒ safe to commit.
- The public repo handle (`<owner>/game-clean`) is fine — it is the repo's own
  identity, not a leak.

## Recipe — local Postgres + read-only MCP (schema inspection)

`docker-compose.yaml` runs a single Postgres service (`gameclean-db`, db `gamecleandb`,
`postgres`/`postgres`, port 5432). On *first* container creation it executes
`.claude/init-pg-readonly.sql`, minting a `claude_readonly` SELECT-only role.

```
docker compose up -d     # first run executes the init script (mints claude_readonly)
docker compose down -v   # drop the volume to re-run init on the next up
```

`.mcp.json` registers a project-scoped `postgres` MCP server using the read-only role. A global
PreToolUse hook restricts `mcp__postgres__query` to schema-only SELECTs (`information_schema` /
`pg_catalog` / `pg_*` / `flyway_schema_history`) and blocks all DDL/DML. Use it to inspect
Flyway migration results — never to read or mutate business data.

- The init script runs **only on first init** (empty data volume); recreate the volume to re-run.
- `claude_readonly` doesn't exist until that first init — bring the DB up before the MCP connects.

## Code conventions (as established)

- Domain entities/VOs: immutable, always-valid. **Construction** is the validity gate: validating
  constructors/factories throw the single named `InvalidDomainObjectError` (`core/model/`) via the
  `DomainValidation` helper (`requireNonNull`, …) — no commons-lang3. **Behaviour-method** argument guards stay
  plain `Objects.requireNonNull`/NPE (a null collaborator to a side-effect-free method is a caller bug, not
  invalid domain input — design-notes §2). Equality by id for aggregate roots
  (`@EqualsAndHashCode(onlyExplicitlyIncluded = true)` + `@Include` on the id), by value for VOs. `@Builder` on
  the validating constructor, never on the class; copy-on-write via `@With` (routes through the same
  constructor), as on `Item`.
- **ID VOs (`SceneId`/`PlayerId`/`ItemId`/`NpcId`) expose a semantic projection, not a representation
  getter.** The wrapped `String` getter is suppressed (`@Getter(AccessLevel.NONE)`); callers ask for a text
  form via `asString()` (kept distinct from Lombok's debug `toString()`), and construct via the `of(String)`
  static factory (ctor private; runtime-minted ids keep `mint(Dice)`/`fromGeneratedBody`). `ScalarConverter`
  (`infrastructure/mapping/`) is the **sole** representation-knower — `id.asString()` / `XId.of(v)` — so no
  other site couples to "the wrapped field is a `String`". Surviving `x.getId().asString()` chains in presenters
  are a deliberate LoD stance, not an oversight (#77; rationale + the Demeter line in design-notes §3, cf. §10).
  `Chance` joins the `asString()`/`of(String)` pattern with its canonical `num/den` text (#83) but *keeps* its
  getters — numerator/denominator are domain values, not a hidden representation.
- **No explicit `private final` on fields — Lombok sets the modifiers.** Every class elides the redundant
  modifiers: VOs via `@Value` (which implies them), and every other class (aggregates, adapters, renderers,
  use cases, presenters, `ConsoleSession`, `CommandParser`, config) via a class-level
  `@FieldDefaults(makeFinal = true, level = AccessLevel.PRIVATE)`. Fields are declared bare (`Console console;`);
  `private static final` constants keep their explicit modifiers (`@FieldDefaults` only touches instance
  fields). A genuinely mutable field would carry `@NonFinal` — none currently do.
- Output ports throw an **unchecked** `*OperationsError` (`extends RuntimeException`), caught at the
  use case's single outermost checkpoint. Unchecked so persistence actions compose as plain
  `Runnable`/`Supplier` inside the transaction port and a thrown error triggers Spring's
  rollback-on-runtime (see Transactions below; rationale in design-notes §5).
- Input crosses the boundary as primitives / `*Entry` DTOs; Value Objects are constructed
  **inside** the use case, never by adapters.
- **Boundary currency (driven vs driving).** Driven (output) ports trade in **domain models** — the
  adapter hides its own `*DbEntity`/DTO and owns the mapping (persistence is the exemplar). Driving
  command adapters carry primitives / `*Entry` DTOs, leaving VO construction to the use case. **Third
  shape (the realized caveat):** an *untrusted-external source* pulled like persistence — the
  `GameSeedSourceOperationsOutputPort` over YAML — is a **driven port that returns an invalid-capable
  carrier** (`GameSeed`/`*Entry`), *not* a model, precisely because validation is deferred to the
  use-case gate; the ACL still owns the foreign→domain sourcing, but returns the carrier. The
  boundary-currency rule (invalid-capable carrier inward, valid model outward) is unchanged — the carrier
  just arrives as a return value. Rationale: design-notes §3 (boundary currency, *The parked caveat, realized*).
  The discriminator behind all three shapes is **provenance, not hexagon side**: valid-by-provenance data
  (persistence) returns a model and a failed reconstitution is an *integrity fault* wrapped into the port's
  error; untrusted-external data (the YAML seed) returns an invalid-capable carrier and invalidity flows as a
  *presented outcome*. The carrier type and the failure currency are one decision. Correspondingly, **every
  driven port owns an unchecked `*OperationsError`** (`PersistenceOperationsError`,
  `TransactionOperationsError`, `GameSeedSourceOperationsError`) and its adapter wraps its framework's technical
  exceptions into it — the catch *width* set by whether the callee is already translated (persistence widens to
  also catch a reconstitution `InvalidDomainObjectError`; the transaction adapter narrows to `TransactionException`
  only). Rationale: design-notes §2/§3/§5.
