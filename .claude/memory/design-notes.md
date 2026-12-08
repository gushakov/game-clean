# game-clean — design notes

> **Charter — a Clean DDD doctrine reference, taught through game-clean.**
> This file is the project's *textbook*: the architectural and doctrinal theory of
> Clean DDD, worked out against a real codebase. The accent is on **trade-offs,
> decision rationale, and pragmatic deviations from doctrine** — the *why* and the
> *why-not*, never the *what* and never the *when*.
>
> - **Organize by doctrinal theme, not by date.** There is no decision log here, and
>   no dated entries. When a session produces new reasoning, fold it into the
>   relevant theme below (or open a new one) — do **not** append a `YYYY-MM-DD —`
>   bullet. Git owns history; this file owns the distilled doctrine.
> - **Reasoning, not record.** Cut transcripts, build-cycle war stories, test counts,
>   and "this session we…" framing. For each point state: the principle, the tension
>   it creates, how game-clean resolves it, and any deviation with its justification.
> - **Facts live elsewhere.** What something is, where it lives, which class owns it →
>   `project-context.md` / `project-context-extended.md`. If you catch yourself
>   writing a fact table or a file inventory here, move it and cross-link instead.
> - **Tie back to the open threads.** The four research questions below are the
>   project's reason for existing; mark where a doctrine point feeds one with
>   `[thread #N]`.
> - Promotion markers on a doctrine point progress *flagged not promoted* → *logged as
>   `[active]` in the methodology log* → *promoted out of this project*. The log, not this
>   file, owns the dates.
> - Boot-4-vs-3 gotchas → `spring-boot-4-notes.md`. Recipes / conventions →
>   `project-context-extended.md`.

## Why this project exists

A rich, playful domain (RPG) chosen specifically to stress-test Clean DDD's
interaction-first design beyond the usual business-app examples. A text game's
turn-by-turn loop of a Player and NPCs acting on shared state maps naturally onto
use cases as first-class interaction artifacts. The project is a teaching/showcase
vehicle for the community, not a product — which is *why* this file is written as
doctrine rather than as a worklog.

## Open threads (the research questions driving the project)

Open questions, not decisions — revisited as the model grows. The doctrine sections
below cite these where they produce new evidence.

1. **Emergence of value objects and aggregates.** How do VOs and aggregate
   boundaries actually *surface* from the interactions, rather than being designed up
   front?
2. **Granularity of output ports.** How does output-port granularity evolve as the
   interactions get richer — when does one port split into several?
3. **Transactional demarcation under concurrency.** How does transaction-boundary
   design take form when Player and NPCs act in parallel on shared state? The thread
   the author is most curious about.
4. **Subcases for shared logic.** When and how must subcases (helpers vs terminal
   subcases) be introduced to factor logic shared across use cases?
5. **The methodology as the human-AI alignment layer.** The rationale for Clean DDD —
   letting *humans* align code with the problem space through explicit use cases over
   DDD models — appears to be the very rationale that makes an *LLM* collaborator
   effective on this codebase. Where exactly does the doctrine convert semantic
   correctness into syntactic/structural checkability, and where does it still lean
   on human dialectic and executable tests? (Surfaced by the containers vertical, #90;
   doctrine in §13.)

---

# Doctrine, as applied in game-clean

Each section states a Clean DDD principle and then shows the trade-off game-clean
hit and how it was resolved — including where we knowingly departed from the
"textbook" answer and why.

## 1. Layering and the dependency rule

**Principle.** Two rings: `core/` (model, ports, use cases) is framework-free;
`infrastructure/` (adapters, Spring wiring, composition root) depends inward on the
core and never the reverse. The Cockburn vocabulary maps onto code: a *summary goal*
is a sub-package under `core/usecase/`, a *user goal* is a use-case **class** (not a
sub-package), an *interaction* is a method. Three distinct homes — aggregates/VOs in
`core/model/{aggregate}/` (shared by all use cases, never nested under the usecase
tree), output ports in `core/port/{operation}/`, and the presenter port co-located
with its use case.

**Make the boundary structural, not a matter of discipline.** The dependency rule is
enforced by ArchUnit, so a violation fails the build rather than relying on
reviewer vigilance: `core ↛ infrastructure` (the headline boundary) and
`core.model ↛ core.port` (the model depends on *no* other layer, not even ports — see
§2).

**The dependency rule is a *proxy* — relocation can satisfy it while defeating it.** `[thread #4]`
`core ↛ infrastructure` is a *mechanical* check standing in for a *semantic* invariant: **the core must
not be shaped by a delivery mechanism.** The two come apart the moment someone moves an infra type (a
parser `Command`, the terminal's `AffordanceContext`) *into* `core` to make a forbidden edge compile —
the build goes green while the invariant is *defeated*. So an edge that relocation makes legal is the tell
that the **type is misfiled**, not that the coupling was harmless. The honest test is not "does it import
infra" but **"would this type still make sense if a second adapter existed?"**: `ItemId`/`SceneId`/`Player`
survive any driver (core); `Command`/`SelectCommand(ordinal)`/`AffordanceContext` are meaningful only to a
line-oriented terminal (infra). The async ticker is the standing proof — it drives a use case with *no*
`Command` at all, so the core's input ports are already device-neutral, and importing a command vocabulary
would break that. (Surfaced rejecting a *core* `Conversation` interface for the conversation dispatcher,
§9.) (Promotion candidate — logged as `[active]` in the methodology log, not yet promoted: *the dependency rule proxies "the core is not shaped by
any delivery mechanism"; an edge that relocation makes legal means the type is misfiled — test by "would
it survive a second adapter?"*)

**The framework must never scan the core.** `@SpringBootApplication` roots component
scanning at its *own* package, so the entry point's location is load-bearing: placed
at the project root it would scan `core` too. It therefore lives in
`infrastructure`, confining the scan and all autoconfiguration to the outer ring.
Because "where the file sits" is too fragile a guarantee for something this
important, two further ArchUnit rules make it an invariant: the
`@SpringBootApplication` class must reside in `infrastructure`, and `core` must carry
no Spring stereotype annotations (`@Component` & everything meta-annotated with it).
The entry point's javadoc also points at the boot orchestrator (§6) — the first place
a developer looks should not hide where startup actually happens.

**Build inside-out.** Domain → ports → use case (unit-tested against mocked ports) →
persistence adapter → driving adapter → composition root. The core is provable before
any database exists, which is the whole point of the dependency rule.

## 2. The always-valid model, and where validation lives

**Principle.** Domain entities and VOs are immutable and *always-valid*: a constructor
either yields a fully-legal object or throws. The throw is a single named domain type,
`InvalidDomainObjectError` (in `core/model/`), raised through the small `DomainValidation`
helper rather than a raw `NullPointerException`/`IllegalArgumentException`; equality is by id
for aggregate roots, by value for VOs. (Exact Lombok shape → `project-context-extended.md`.)

**Why a *named* construction failure — and what it deliberately does not cover.** The
always-valid model makes construction *the* validity gate, so the gate's failure deserves a
domain-meaningful type, not a JDK exception each caller must remember to translate. This
**reverses an earlier "validation is JDK-only" stance**: every constructor and static factory
now throws `InvalidDomainObjectError`, and the use-case gate catches *that one type* —
`InitializeGame`'s three construction checkpoints went from
`catch (IllegalArgumentException | NullPointerException)` to `catch (InvalidDomainObjectError)`.
The payoff is the §6 principle applied to validation — *remove the affordance* (an untranslated
JDK exception leaking past the gate) rather than forbid the misuse — plus a sharper catch: a
stray `NullPointerException` bug inside a construction block now falls through to `presentError`
instead of being mislabelled "invalid parameters". The boundary is drawn on purpose:
**construction throws the named type; behaviour-method argument guards stay plain
`Objects.requireNonNull`/NPE** (`Scene.exitsWithTargetNotIn`, `SpawnRule.rollPlacements`,
`ItemTemplate.spawnInto`), because a null collaborator handed to a side-effect-free function is
a *caller* programming error, not invalid domain *input*. Two failure categories, two signals.

**Reconstitution failure is an integrity fault — wrapped, not shared with the input gate.** `[thread #2]`
The persistence mappers rebuild VOs and aggregates through the same validating constructors, so a corrupt
stored row fails *there*, throwing `InvalidDomainObjectError`. The question is what that failure *means*, and
the driven-adapter exception-wrapping work (the driven-side twin of this section's named-error move) settled
it: a corrupt row is an **integrity fault of the persistence port** — the store, *valid by provenance* (§3),
handed back something unbuildable — and is emphatically *not* the same thing as a human authoring a blank
name. So the read-path adapter catch is `catch (DataAccessException | InvalidDomainObjectError) →
PersistenceOperationsError`: an *unreadable* row and a *corrupt* row are one category — "the repository could
not deliver a valid aggregate" — wrapped into the port's own currency, while a stray bug (a
non-`DataAccessException` runtime) rides raw to the use case's catch-all, un-mislabelled.

This **un-defers a parked option**, and the un-defer is the lesson. We had earlier *shared* the one gate —
let a corrupt row ride to `presentError` as a raw `InvalidDomainObjectError` — and weighed "rewrap reads into a
distinct `PersistenceOperationsError`" only to defer it on two grounds, both now answered. *"The wrap is not a
one-liner"* — it **is** (`| InvalidDomainObjectError`, because the failure surfaces out of the
MapStruct-generated `toDomain` *whole*, not constructor-by-constructor). *"No real need to tell the two apart"*
— the labeling analysis **is** the need: lumping an integrity fault together with a *presented* input outcome
under one `InvalidDomainObjectError` is the more dangerous conflation, and would let a future use case that
wraps a read in an `InvalidDomainObjectError` gate mislabel a corrupt row as invalid authored input. Both types
stay unchecked, like `PersistenceOperationsError` (§5), so either composes through the transaction template and
triggers rollback on the rare construction that runs inside one. (Promotion candidate, flagged not promoted:
*a reconstitution failure is an integrity fault, wrapped into the persistence port's currency — never the
input gate's type*.)

**The "single source of truth" conundrum — its first resolution, then its dissolution.** An always-valid id
VO appears to need to validate the very character pattern an id *generator* emits, and two drifting copies of
the pattern are unacceptable. The first resolution **untangled the two concerns the pattern conflates.** The
*prefix* (e.g. `scn`) is a domain concern — it says which kind of identity this is — so the model owns it. The
*body alphabet and length* are an encoding artifact of the generation scheme, **not** a domain invariant; the
model validates **prefix + structure only** (non-empty, single token, no whitespace) and never the charset,
because "always-valid" constrains *domain* state and the charset is not a domain rule. Reinforced by authored
seed ids being *logical short keys* (`scn1`), deliberately distinct in body from generated ids — the model
could not own a single body-format even if it wanted to.

The original framing then said the *generator adapter* owns the alphabet privately, because "the dependency
rule forbids the model from knowing the generator." **That premise is now gone (#53): the model mints its own
ids by rolling its own `Dice` — there is no external generator for it to be forbidden from knowing.** Once
randomness became a domain `Dice` (§4), an id minted from dice reaches nowhere outside the hexagon, so the id
*output port* was the remaining inconsistency and was deleted. The split *survives the dissolution* but both
halves now live inside the model: the **prefix** on each id VO (`ItemId`), the **body encoding** (alphabet +
length) in a single `Ids` helper (`core/model/id/`) — the in-hexagon successor of the generator adapter, and
the one knower of the alphabet. So "exactly one knower, no drift" holds *verbatim*; the knower simply moved
from the adapter to `Ids`. It is arguably **cleaner**: there is no longer a hexagon boundary to split the
prefix from the alphabet across — the prefix/alphabet split the §2 conundrum invented to cross the boundary
safely is now an *intra-model* cohesion choice, not a boundary device. The validation rule is unchanged
(prefix + structure only, so authored `scn1`/`itm1` still pass); the alphabet is a *generation* concern owned
by `Ids`, never a *validation* rule — generation ≠ validation, still. The parked alternatives all fall away:
(a) a shared `IdFormat` consumed inward by an external generator is moot — `Ids` *is* the in-core minter, not a
contract handed outward; (b) validating authored-id format in the YAML adapter is still held in reserve. (The
NanoID dependency is gone with the adapter: NanoID *was* "roll a uniform RNG N times over an alphabet," which
is exactly what `Ids.randomBody(Dice)` now does in the model — identical algorithm, identical probabilistic
uniqueness, one fewer dependency.) (Promotion candidate, flagged not promoted: *when a domain `Dice` exists,
identity minting is a domain concern too — an `Ids` helper fed the dice replaces the id output port; the
single-knower-of-the-encoding invariant is preserved by relocating the knower into the model, not by hiding it
behind a port.*)

**The remaining hazard, parked by emergence.** A pure dice-rolled id carries only *probabilistic* uniqueness —
exactly as NanoID always did, so nothing regressed. But the deleted port's contract had reserved a future
("sufficient entropy, *or a sequence* — its private choice") that was the natural seam to evolve uniqueness
(collision-retry, a monotonic sequence) *without the model knowing*. Folding minting into the model gives that
up: a future collision-*checked* scheme would need the model to consult the store (a port) or would
re-introduce a generator port. Today this is moot — init-time spawn-if-none against an empty world, no
collision surface — so by emergence we don't keep the seam on speculation. The concrete trigger to revisit:
**runtime minting against a populated store** (`take`, drops, NPC spawns) *if* probabilistic uniqueness ever
stops being enough. A welcome mind-change then, not a regret now.

**Emergence over speculation.** `[thread #1]` Aggregates and VOs are taken only as far
as the *current* interactions demand. `Scene`/`Exit`/`SceneId` were modelled to the
depth `look`/`move` require and no further; a speculative exit-visibility (`show`) field
and a speculative probability VO were both resisted. The model grows when an interaction
forces it to, not when we imagine it might. The `Player` aggregate is the cleanest proof:
when `look` finally forced it into existence it was minted with a *single* field — its
current position (a `SceneId` reference) — because that is all `look` reads. No inventory,
stats, or name appeared on speculation; they wait for the interaction that demands them.

**Items: the speculation finally cashed in — three VOs and a generator, each pulled by one vertical.**
`[thread #1]` Adding *items found on the ground* forced exactly the model the earlier interactions had
refused to invent, and each piece arrived with a concrete demand behind it, not on a hunch. The **probability
VO** this section had parked became `Chance` the moment spawning needed odds. `SpawnRule` (chance + tries +
≥1 candidate scene) and `ItemTemplate` (descriptions + rule) followed — and `ItemTemplate` is the sharp
case: it exists not for tidiness but because a blank description must fail the validity gate *regardless of
how the random spawn rolls fall*; validating it on the template, up front, closes a gap where an invalid
item might otherwise never be exercised. **Runtime-generated identity** also arrived here: item *instances*
are the first identity the system itself mints (authored/configured ids like `scn1`, `plr1` are never
generated; one template spawns several instances, each needing a distinct id). It first landed as an *id
output port* (NanoID adapter, the body alphabet private to it) — then, once `Dice` existed, was pulled inside
the hexagon (#53): `ItemId.mint(Dice)` composes the prefix with a body rolled by `Ids` (the model's one
knower of the alphabet). Either way the prefix lives in the VO and the alphabet has exactly one knower, so
nothing drifts — the move only changed *which side of the boundary* that knower sits on (see the dissolution
above). That also retires parked alternative (a): authored ids are not generated-shape, so a shared
`IdFormat` still earns nothing.

**The item aggregate boundary — by identity, not containment.** `[thread #1]` `[thread #3]` An item is its
*own* aggregate, not a child of `Scene`. The test is invariants: there is no scene↔item consistency rule that
must hold inside one transaction (a scene is not made invalid by what lies on its floor), and an item's
location is mobile — on the ground now, in a player's or NPC's possession once `take` arrives. So `Item`
references *where it is* by `SceneId`, exactly as `Player` references `currentScene` and `Exit` its target;
"the items in a scene" is a *query* against that reference, never a collection the scene holds. Containing
items inside `Scene` would both invent a false invariant and force every pickup to rewrite the whole scene
aggregate — the contention seed of `[thread #3]`. Minted minimal, like `Player`: id, location, two
descriptions, nothing speculative.

**`take` cashes the "mobile location" prediction — a sealed `Location` VO, not a nullable holder.** `[thread #1]`
`[thread #3]` The boundary above *predicted* this ("on the ground now, in a player's possession once `take`
arrives"), and `take` collected: `Item.location` generalized from a bare `SceneId` to a sealed `Location` —
`OnGround(SceneId)` | `HeldBy(PlayerId)`. The *shape* is the always-valid discipline answering a modelling fork.
A nullable `holder` beside the `SceneId` would split **one** concept — where the item is — across two fields
bound by an exactly-one-set rule the constructor must police; the sealed VO makes that XOR **structurally
impossible** (one case or the other, never both, never neither), and a pattern-matching `switch` over the two is
exhaustively compiler-checked, so the future third case (inside a container, a corpse) cannot be silently
forgotten at a mutate or persist site. The holder stays a `PlayerId` until NPCs force the generalization — the
same emergence beat that kept `Player` to one field. The rejected third option — an inventory *list* on
`Player` — is the **containment** error this very section argued against for `Scene`↔`Item`, seen from the
other side: it would invent a false `Player`↔`Item` invariant and rewrite the whole player aggregate per
pickup. (Promotion candidate, flagged not promoted: *model a value with a closed set of mutually-exclusive
shapes as a sealed type, not co-existing nullable fields plus an XOR guard — the type makes the invariant
structural and the exhaustive `switch` makes the next case unforgettable.*)

**Combat cashes the last two deferrals on `Npc` — a health VO and the version — each exactly when its trigger
arrived.** `[thread #1]` `[thread #3]` The `hit` strike forced `HitPoints` (current + max) into existence: a
health *pool* with a clamp-at-zero rule and a dead predicate is *behaviour*, so it is a VO in a neutral
`combat/` package (the `dice/`/`designation/` precedent), not a bare int on `Npc`. `max` earns its place not on
speculation but because spawning must author *some* pool and full-health-at-spawn makes `current == max` — the
same "one field, because that is all the interaction reads" beat as `Player`, one concept richer. The
optimistic-locking `version`, whose absence `Npc` had *documented* as deferred until a second writer exists,
arrived in the same slice: the player's strike is that second writer alongside the wandering ticker, so the
field appears now, cashing the promise verbatim — the `take` (contested, versioned) vs `drop` (single-writer,
plain) contrast among items, replayed for NPCs. Neither was invented ahead of the interaction that reads it;
both are the §2 discipline holding under a genuinely new pressure — a live adversary, not just a second command.

**Containers cash the sealed VO's predicted third case — and the aggregate-boundary test holds a third
time.** `[thread #1]` `[thread #3]` The `Location` javadoc had named "inside a container" as the anticipated
third case, and the containers vertical collected: `Inside(ItemId container)` joined the sealed set and the
promised guarantee fired *literally* — `CompositeDbConverter`'s exhaustive switch stopped compiling until the
new case was handled, and the V6 `(kind, ref)` encoding absorbed it with no location DDL (only the capability
column was new). The deeper decision was what a container *is*: **not** a `Container extends Item` subtype and
**not** an owner of contents. Once containment is a location fact on the *contained* item, a subtype has
nothing left to own — every boundary (the select generics, presenter ports, the one `item` table, `@With`
copy-on-write) trades in `Item`, so a subtype would cost a discriminator plus downcasts and buy nothing. And
the aggregate-boundary test that kept items out of `Scene` and `Player` holds a third time: no
container↔contents invariant needs one transaction today, so the container carries only a false-default
`container` capability boolean and "the contents of C" is a kind-filtered query. The flagged trigger to
reopen the boundary is **capacity** ("at most N inside") — the first *genuine* such invariant this model has
met: unenforceable as a pure query without racing, it would force either version-bumping the container per
insert (contention) or accepting the race — a `[thread #3]` study waiting for its interaction. Two boundary
inversions round it out. *Authoring is container-centric, the model contained-centric*: the seed says "the
chest may hold a dagger, odds 1/45" (rolled once per spawned container instance), the model has the dagger
point at its chest; the gate translates, exactly as scene YAML authors exits the use case resolves
cross-aggregate — and a contains ref must resolve to a **non-container** (no authored nesting), which is also
the acyclicity guard, since a template-level contains cycle would mint instances without bound at fill time.
*Cardinality routes are independent*: `spawn.max` bounds only its own rule's ground tries and containment
rolls never debit the contained template — cardinality is authored where the placement is authored, and a
cross-route population cap would import an ordering artifact (whether the chest gets its dagger depending on
how the ground tries happened to fall). On the reveal side, `examine` presents a container as its *own*
outcome stripe: the use case branches on `isContainer()` and fetches the contents, so the presenter never
inspects an item to tell "empty container" ("It is empty.") from "not a container" (silence) — deciding vs
rendering. (Promotion candidate, flagged not promoted: *a container is a capability flag plus a location case
on the contained item — never a subtype, never an owned collection; the first real container↔contents
invariant (capacity) is the trigger to revisit the aggregate boundary.*)

**A transportable container is an authored fact — and the boolean's polarity is chosen by the builder, not
the author.** `[thread #1]` Taking a chest "just worked" the moment `take` met the containers vertical —
contents ride along by reference, the payoff of by-identity containment — which was delightful but
*implicit*. Making it explicit split one fact into two well-chosen names. Author-side it is the positive
`portable:` with kind-sensitive defaults — a plain item is portable unless authored `portable: false`, a
container is anchored unless authored `portable: true` — so the fun capability is opt-in, never an accident;
the seed carrier keeps absence visible (a nullable `Boolean`, not a defaulted primitive) because the gate
must tell authored-false from unauthored. Model-side the resolved fact is stored *inverted* as `anchored`
(false = carryable): under a constructor-level `@Builder` the unset default must be the safe common case, or
every existing fixture and future builder call silently flips meaning — the same reason `container` and
`hostile` are false-default booleans. One concept, two names, one sanctioned translation point (the gate),
the `mini-games` → `MiniGame` precedent. The refusal itself is the use case's checkpoint: `take` branches on
the domain fact and presents its own stripe (`presentItemAnchored`) before any transaction opens, while the
mutators stay mechanism, not policy — `takenBy` carries no anchored guard, matching `examine`'s
`isContainer()` branch. The model states facts; interactions decide outcomes. (Promotion candidate, flagged
not promoted: *when authoring vocabulary and model polarity disagree about a boolean's natural default, let
the authoring side speak positively with kind-sensitive defaults and the model store the false-default
inverse; the seed gate is the one translation point, and the carrier keeps authored-absence visible as
null.*)

**The corpse cashes a third placement route — and the first authored handle enters the model as a handle,
never dressed up as an identity.** `[thread #1]` The containers vertical had already created "no `spawn:`
rule = placed by another route" for contained-only items; the corpse (#93) generalizes it: an NPC slain in
combat leaves an anchored container item minted where it fell, so placement routes are now ground spawn,
containment fill, and the *death drop* — and a corpse is *no new model concept at all*, just an ordinary item
template whose capability flags happen to compose perfectly (container to hold the loot; the
anchored-by-default polarity makes a corpse un-takeable without authoring a word). The genuinely new thing is
`Npc.corpseRef`: authored handles had been deliberately non-identities confined to the gate, and one now
persists on an aggregate. It stays a plain, opaque, nullable `String` — not a `CorpseRef` VO — because it
names no existing instance (nothing exists to identify until the death mints it), the model can resolve
nothing through it (resolution is a port concern at death time), and its only invariant is
non-blank-if-present; an ID VO here would dress a foreign key in domain clothes. On the presentation side the
corpse *folds into* `presentNpcSlain(npc, Optional<Item> corpse)` as data on the one stripe rather than
earning a second stripe — the deliberate contrast with `examine`'s two-stripe container reveal: slaying is
*one* outcome with an authored-absence datum (the use case still decided, by choosing what to pass), whereas
reveal-contents vs describe-item are two different goals of examining. Only the corpse crosses to the
presenter, never the rolled loot — what lies on the body stays unspoken until examined.

**The anticipated `InitializeGame` extraction trigger was dodged, not fired — a new authored *rule* is not a
new authored *kind*.** `[thread #4]` The assembly extraction had been parked with "trigger: the next authored
content kind" (§4), and the corpse looked like that kind arriving. It wasn't: corpse authoring rides the
existing item kind (a corpse template passes the item gate untouched) and adds one *cross-kind reference
checkpoint* — npc `corpse:` must resolve to an authored container without a spawn rule — exactly the shape of
the containment-target check, not a replication of the per-kind (construction gate → resolve-spawn-scenes →
roll) triple. One map-returning helper plus one presenter stripe; the triple count stayed at two, so the
extraction stays deferred and the trigger stays armed for a kind that actually replicates it. The discipline
worth keeping: re-derive whether a pre-decided refactor's *named trigger* actually fired, rather than firing
it on surface resemblance.

**`ItemTemplate` is Evans' FACTORY riding a knowledge-level object — and the always-valid gate changes what
the pattern must carry.** `[thread #1]` The identification, made precise: not GoF Factory Method — nothing
defers creation to subclasses, and nothing ever substitutes for a kind — but Evans' FACTORY in his own
first-choice placement, factory methods on a domain object closely involved in the creation. Within the class
the methods split into two ranks. `instanceAt`/`instanceInside` are the textbook half: encapsulated assembly,
no client touches `Item.builder()`, the construction knowledge lives with its owner. `spawnInto`/`spawnInside`
are *more* than factories: a GoF factory never decides *whether* to create — it is told to — while these roll
the rule or the odds first; policy fused with assembly, rightly, because rule and recipe share an owner ("the
authored kind owns how it populates the world" is ubiquitous language, and the method placement is that
sentence compiled). The canonical temptation — an `ItemSpawnService` deciding, an `ItemFactory` assembling,
templates as data read by both — is the anemic reflex in miniature: it separates the recipe from the only
behaviour that uses it. The deeper identification: the template is a **knowledge level** (Fowler's *Analysis
Patterns*; Johnson & Woolf's *Type Object*) — template as knowledge level, `Item` instances as operational
level, the factory methods as the arrow between them. Game development converged on template/instance as
*the* item-system pattern independently of DDD — external validation that this is domain structure, not
architecture ceremony. One deliberate deviation from Type Object proper: the canonical pattern keeps an
instance→type reference (instance holds a template id plus deltas); ours **copies and severs** ("instances
hold their own state and do not reference the template") because templates are transient authoring-time
artifacts, never persisted — and the cost, seed edits not propagating to persisted instances, is precisely
the seed/world *drift* the corpse-blueprint contract (§3) names as an integrity-fault category. Two burdens
the canonical pattern carries fall away here. **Identity acquisition:** Vernon's `repository.nextIdentity()`
idiom drags factories toward infrastructure — the historical reason factories drift out of the domain layer;
`ItemId.mint(dice)` keeps minting in-model, so the #52/#53 dice reclassification is *why* this factory could
stay in the model at all. **Invariant enforcement:** Evans assigns factories birth-time invariant duty
("create entire aggregates as a piece, enforcing their invariants") because ORM-era constructors had to stay
open for hydration; under always-valid construction the factory is relieved — `instanceWith` routes through
`Item`'s validating builder, so even a buggy factory cannot mint an invalid instance. The factory contributes
semantics and convenience; safety lives one level down, in the gate. Creation and reconstitution stay split
exactly as Evans wants: templates create, the MapStruct mappers reconstitute — §3's provenance doctrine
applied to object birth. The tie forward: if `ItemTemplate` is the model's factory layer, the corpse
blueprint (§3) is a *composition of factories* whose one missing behaviour is the composition rule currently
in `mintRemains` — its graduation, if the evidence arrives, completes a factory hierarchy the model already
owns, one method's delta. A naming caution for the showcase: "textbook Factory pattern" invites the GoF
substitutability connotation (factories mocked, swapped by DI), which is the one piece of textbook that does
not apply; the honest label is *factory methods on a knowledge-level domain object*. (Promotion candidate,
flagged not promoted: *a knowledge-level object owning its factory methods is the rich-model form of Evans'
FACTORY — policy and assembly fuse when rule and recipe share an owner; always-valid construction relieves
the factory of invariant duty and a domain entropy capability relieves it of identity acquisition, the two
burdens that historically dragged factories out of the model.*)

**Countable items are a derived pile, not a stored quantity (#124).** `[thread #1]` `[thread #3]` "Three
coins" could be one row with `quantity = 3` or three rows grouped at read time. The quantity column looks
cheaper and is not. It turns every partial take into a split (decrement one row, insert another) and every
drop onto an existing pile into a merge, a write shape with no precedent here and a merge that needs a detector
of its own (two drops racing to merge into one ground row). It makes every taker of any coin contend on one
version, a false contention: two players taking different coins would collide. And it would rewrite the
purchase, which pays by version-checked deletion of coin rows, the coin being its own double-spend detector
(§5). Keeping each coin its own aggregate leaves all three facts as they were: `ItemPile.pilesOf` groups at
read time, nothing ever writes a pile, and a take of N coins is N ordinary versioned saves. What makes a kind
countable is fungibility, not sameness of description: its instances carry no individuating state, so the
system may hand over any N (the first by id, the purchase precedent). Two identical daggers stay two lines,
because nothing says a dagger is interchangeable. The invariant joins currency's at the gate: a countable item
names its kind and is never a container, since a pile of purses would hide what each holds. (Promotion
candidate, flagged not promoted: *when instances are interchangeable, model the aggregate as one instance and
derive the group at read time; a stored quantity buys a split/merge write shape and false contention, and
gives up the per-instance detectors the rest of the model already relies on.*)

## 3. Boundary currency: invalid-capable carrier in, valid model out

This is the sharpest boundary lesson the project has produced so far, and it touches
`[thread #2]` (it fixes a port's *type vocabulary*, independent of how many ports exist).

**The apparent asymmetry.** Two adapters look parallel but behave differently: the
persistence port serves and accepts domain `Scene` models (hiding its `*DbEntity` and
mapping inside the adapter), while the YAML seed reader returns `*Entry` DTOs of
primitives and defers model construction to the use case. Why isn't one of them "wrong"?

**It dissolves once each adapter sits on its correct side of the hexagon.** Persistence is
a **driven** (output) port. The YAML seed is a **driving** (input) adapter feeding the use
case's input port — a peer of the future terminal command adapter, *not* of the persistence
port. Compared like-for-like (driven↔driven, driving↔driving) the symmetry is intact.
(**Revised** — the seed's classification was later flipped from *driving* to *pulled driven*;
see *The parked caveat, realized* at the end of this section. The boundary-currency rule below
is unaffected: only the seed's hexagon side changed, not what crosses it.)

**And the asymmetry is *required* by the always-valid invariant, not a stylistic wart.**
Input data *may be invalid* — human-authored YAML can carry a blank name, a dangling exit
target, a bad prefix — so it needs a carrier that *can hold invalid state* long enough to
reach the validation gate and be rejected there as a domain error. An always-valid `Scene`
cannot be that carrier: its constructor throws *before* the gate is reached. So a
possibly-invalid `*Entry` DTO is **forced** on the input side. Output data, by contrast, is
*valid by provenance* (the domain wrote it), so the model is the natural type; re-wrapping
through the VO constructors on read is a defensive corruption check, not a first-time gate.
The rule, in one line: **invalid-capable carrier inward, valid model outward.**

**Consequences.**
- Persistence is the **exemplar** of a driven port — reconstituting aggregates *is* the
  DDD repository's job — not a special case. "A driven adapter returns a valid model graph
  and hides its own DTO" is the default to strive for.
- The driving side carries primitives and constructs VOs *in the use case*, never in the
  adapter. A corollary surfaced with `look`: the carrier is a **DTO only when the input has
  structure to carry**. `ConstructWorld` takes `SceneEntry` because a scene is a record of
  fields; `look`'s entire input is one id, so it crosses as a bare `String playerId` and
  *no `*Entry` type exists*. The principle is "primitives inward," not "a DTO per use case" —
  the DTO is what you reach for when the primitives are plural and shaped.
- All validation lands at **one gate**: intra-aggregate (VO / `Scene` constructors) and
  inter-aggregate (the two-pass exit-target resolution, §4) both inside the use case,
  rather than split across infra and core.

**Testability is the clincher.** With the `*Entry` carrier crossing the boundary you can unit-test
the use case against a blank-named scene or a dangling target and assert the domain error, because the
DTO can *represent* that bad state. A `List<Scene>`-returning seed port couldn't even construct the bad
fixture — the gate would be untestable at the use-case level. (This leverage is independent of the
seed's hexagon side: after the flip to a pulled driven port, the same bad fixture is supplied by
*stubbing the source port* — see *The parked caveat, realized*.)

**The parked caveat, realized — the seed became a *pulled* driven port.** This caveat once read
"the one place 'driven ports return models' gets real tension is a driven port sourcing *untrusted
external* data (a future `WeatherOutputPort` — external like YAML, yet pulled like persistence); the
seed *sidesteps* this by being **pushed** (driving)." That sidestep was reversed, and the reversal is
*more* faithful, not less. The authored seed is now **pulled** by `InitializeGame` through
`GameSeedSourceOperationsOutputPort` as its first checkpoint, with the YAML machinery behind the
adapter. The tell that the original "seed is driving, peer of the terminal" reading was wrong: the
seed file does not *initiate* anything. The human at the terminal initiates (`look`); the seed is a
*resource the system fetches* to fulfil a startup goal it was already told to pursue — and "fetched,
not initiating" is exactly what a driven port models. This also makes the use case truly *drive* the
interaction: loading the world is the use case's own first step, not logic stranded in a seeder adapter
outside it.

What it realizes is a **third boundary shape**, distinct from both §3 poles: a *driven port that
returns an invalid-capable carrier* (`GameSeed` / the `*Entry` DTOs), **not** a valid model.
Persistence returns valid models because its data is valid *by provenance*; this port sources untrusted
authored data whose validation is *deliberately deferred* to the use-case gate, so an always-valid
model cannot be its return type — the constructor would throw before the gate. The boundary-currency
rule is untouched (**invalid-capable carrier inward, valid model outward**): the carrier merely arrives
as a *return value* now, not a pushed argument. DDD's ACL answer for untrusted sources still applies in
spirit — the adapter owns the foreign→domain *sourcing* — but it returns the carrier, not a model,
because rejecting bad authored input *as a presented outcome* is the whole point. Two §3 dividends
survive the flip intact: the **single validity gate** (VOs built only in the use case) and the
**testability clincher** — the bad-fixture test now *stubs the source port* to return a blank-named
scene instead of passing it as an argument, equally expressible. The cost: §3's clean
driven-returns-models / driving-pushes-DTOs symmetry now carries a documented exception — which is
exactly the kind of finding this showcase exists to surface. The decisive consequence elsewhere: with
the seed pulled *inside* the use case, a seed-source failure is **presented** (caught at the outermost
checkpoint), uniform with a persistence fault, rather than failing startup from an adapter — see §6.

**Provenance is the real discriminator — and the failure currency falls out of it.** `[thread #2]` Stepping
back from the three shapes above, the line that actually decides *valid model out vs invalid-capable carrier*
is **not** driven-vs-driving (the seed is driven yet returns a carrier) but the **provenance / trust of the
data**. The driven-adapter exception-wrapping work made this precise by asking one question of each port —
*what does a failure to produce a valid domain object mean here?* — and the answers split cleanly:
- **Valid-by-provenance (persistence).** The domain wrote this row through the gate; reconstitution is a
  defensive corruption check, and a row that fails it is an **integrity fault**, never a presented outcome
  (nobody shows a player "your saved scene has a blank name"). So the **model** is the natural return type, and
  a reconstitution failure is wrapped into the port's `PersistenceOperationsError` (§2) — distinct from any
  domain-input invalidity.
- **Untrusted-external (the YAML seed).** Invalidity here *is* a first-class, **presented** domain outcome the
  use case must test and branch on. So the carrier must be able to *hold* invalid state, construction is
  deferred to the use-case gate, and invalidity flows as a *domain outcome* — never wrapped as an infra fault.

So the dichotomy is not a stylistic wart you tolerate but a **consequence**: the carrier type and the failure
currency are the *same decision seen twice*, both read off provenance. The one residual asymmetry — a
persistence adapter must *have an opinion* about a reconstitution failure, while the YAML adapter has none
because it never constructs — is not a leak: owning "I couldn't reconstitute a valid aggregate" is the same
job as "reconstitute the aggregate," i.e. the repository pattern earning its keep. We did consider relegating
persistence mapping to the use case (returning flat DTOs, hand-built into models like the seed's `*Entry`) to
*remove* the adapter's construction step and so dissolve the exception-labeling tension — and **rejected it**:
it guts the repository pattern, forces hand-rolled graph reassembly per aggregate with no MapStruct, and the
§3 testability dividend that *justifies* the carrier on the input side is **absent** here (corrupt persisted
data is never a presented outcome to test against). The labeling fidelity that refactor would buy costs **one
line** of union catch instead (§2). (Promotion candidate, flagged: *provenance, not hexagon side, decides the
boundary currency; the carrier type and the failure currency are one decision*.)

**How the currency is spent: every VO↔column conversion rides a shared converter interface selected by
source + target type — the `expression` escape hatch was earned, then dissolved.** `[thread #2]` (#69, #83)
On the valid-by-provenance side above, "reconstitute the model" is MapStruct's job. The first analysis (#69)
found *two regimes*: single-field wrapper VOs converted 1:1 by type selection, while composite VOs flattening
into several sibling columns had no type-based entry and so *earned* `expression` helpers (multi-source maps
*parameters* not sibling properties; constructor/`@ObjectFactory` name-matching fails). #83 dissolved that
second regime — not by finding a better mechanism, but by removing the *shape* that demanded it, once per
composite, in opposite directions:
- **`Chance` stopped being two columns.** Its `num/den` fraction has a canonical one-scalar text form (the very
  rendering the authored YAML uses), so it gained the id VOs' `asString()`/`of(String)` pair and now persists as
  a single varchar — a true scalar↔scalar conversion that joins the wrapper VOs in `ScalarConverter`. The
  discriminator for whether a composite may collapse this way: **queryability decides column shape** — chance
  arithmetic never happens in SQL, while hit-point comparisons plausibly do, so `HitPoints` kept its two int
  columns.
- **`HitPoints` kept its columns but gained a type.** `HitPointsDbEntity` (`@Embedded` — several columns of the
  owner's *own* table, the methodology's audit-metadata precedent) is exactly the target type MapStruct's
  selection needed; the pair of explicit `default` converters lives in **`CompositeDbConverter`**
  (`infrastructure.persistence.common`), and the mapper maps the pool by name. The interface is deliberately
  *not* beside `ScalarConverter` in the layer-neutral `infrastructure.mapping`: that package is neutral because
  `String` is neutral, whereas an embeddable is a Spring-Data persistence shape no view-model mapper would
  target — hoisting it there would quietly break #77's rationale.
- **Sum-shapes embed by their encoding.** A sealed VO (`Item.Location`) cannot embed *structurally*, but its
  flattened `(kind, ref)` encoding is a plain product, and `LocationDbEntity` embeds it. The exhaustive
  `switch` — the reason the fan-out was once "kept in its own mapper" — keeps its compile-error-on-new-case
  guarantee *inside the converter*; what the old reasoning conflated was the switch (non-negotiable, survives)
  with the missing selection type (which the embeddable supplies). The forward direction got *safer*: kind and
  ref are one atomic switch instead of two separate switches that had to silently agree.

Two boundaries hold the design honest. **Explicit pairs, never MapStruct's implicit nested-bean mapping:** the
reconstitution must visibly run the VO's validating constructor/factory, so a corrupt stored pair or malformed
ref fails as a domain error for the reading adapter to wrap as an integrity fault (§2). **MapStruct, never
Spring Data JDBC custom converters** (`@ReadingConverter`/`@WritingConverter` were examined for `Chance` and
rejected): registering conversions with the framework would create a second conversion regime beside the
MapStruct one and move reconstitution failures inside the framework's row mapping, away from the adapter catch
that owns the integrity-fault wrapping. The derived-query gotcha from #69 generalizes: restructuring a DB-entity
property ripples into **derived-query method names**, now through embedded property *paths*
(`findBy…CurrentHitPointsGreaterThan`→`findBy…HitPointsCurrentGreaterThan`), though a name can survive by
spelling coincidence — `findByLocationKindAndLocationRef` parses identically against the flat properties it was
written for and the embedded `location.kind`/`location.ref` path it now resolves through. (Promotion candidate,
flagged not promoted: *an `@Embedded` DB shape gives a composite VO the target type MapStruct's source+target
selection needs, dissolving `expression` reconstitution; products embed directly, sealed sums embed via their
flattened encoding with the exhaustive switch intact inside the shared converter; scalar-text forms collapse to
one column instead when the columns are never queried individually.*)

**Deferred by emergence — the generalized gauge shape.** A `PointsDbEntity` reused via `@Embedded(prefix =
"hit_")` for every capped-pool stat the game will grow (luck, armor, …) was designed and *deliberately not
built*: it has exactly one consumer today, costs a column rename (`max_hit_points → hit_max_points`, since the
prefix prepends to every column), and per-VO converter pairs are needed regardless — the shared shape would save
one three-line class per pool while betting that the pools' structural coincidence holds. The domain side is the
sharper reason to wait: future pools will individuate on *behavior* (luck is spent, armor absorbs) as distinct
VOs whose *structure* merely coincides, and persistence may generalize on structure only when that coincidence
is evidenced, not guessed. Trigger to revisit: the second gauge-like VO actually arriving. (There is no
canonical mathematical name for the *(current, max)* pair — the clamped arithmetic is *saturation arithmetic*,
clamp-at-zero subtraction is *truncated subtraction / monus* on ℕ; the game-design term is **gauge**.)

**IDs expose a semantic projection, not a structural accessor — and the converter becomes the *sole*
representation-knower.** `[thread #2]` (#77) The converter-regimes note above left the wrapper VOs exposing their
`String` via Lombok's `getValue()`. That getter is a *structural* accessor — it asserts "my internal field **is**
a `String`, here it is," so every caller binds to the **representation identity**. Replaced by an explicit
*semantic projection* `asString()`, which asserts only "a canonical text form **can be produced**." The second
is a strictly weaker, more stable commitment: if `SceneId#value` ever became a composite or a `UUID`,
`asString()`'s *signature* is untouched and only its body (plus the one converter) adapts, whereas
`getValue():String` would have to lie or break every call site. Construction is made symmetric — private ctor +
`of(String)` factory (the runtime-minted ids keep `mint(Dice)`/`fromGeneratedBody` routing through the now-private
ctor internally) — so representation-*in* is as encapsulated as representation-*out*.

Three deliberate edges. **`asString()` is kept distinct from `toString()`** (left as Lombok's debug form,
`SceneId(value=scn1)`): collapsing them re-opens the coupling — someone would serialize via `toString()` and a
later log-formatting tweak silently corrupts a key. **Scope is ID VOs only:** a canonical text form is
*intrinsic* to what an identifier is; for a non-ID wrapper (`Age` over `int`) an `asString()` would be a smell —
those want domain operations, not stringification. **The payoff lands on the converter:** `ScalarConverter` is
now the *one* sanctioned site that knows an id is text (`id.asString()` / `SceneId.of(value)`); every other site
— presenters, renderers, the `select` well-formed-token gate, even `Designatable.hasIdToken` inside the model —
calls `asString()` and couples to nothing structural. This is why the interface earned a hoist out of
`infrastructure.persistence` into a **layer-neutral `infrastructure.mapping`** (sibling of `persistence`): an
id↔`String` conversion is generic scalar mapping, not a persistence concern, so any mapper family (persistence
DB-entity mappers today, view-model/UI mappers tomorrow) reuses it — and non-mapper infra (logs, terminal
writes) needs it *not at all*, calling `asString()` on the VO directly. One MapStruct consequence, benign:
hiding the getter means MapStruct can no longer auto-select `SceneId ↔ String` by bean convention, but the
`ScalarConverter` `default` methods are *explicit* converters calling `asString()`/`of()`, so the "no converter,
let MapStruct infer it" style (which this project never used) is the only thing ruled out. (Promotion candidate,
flagged: *for identifier VOs, expose `asString()` (a capability) not a representation getter, keep it distinct
from `toString()`, construct via `of()`; the id↔text converter is the sole representation-knower and belongs in a
layer-neutral mapping package.*)

**The surviving `x.getId().asString()` chains are left as Demeter trains — a considered stance, not an
oversight.** `[thread #2]` The `asString()` rename left presenters calling `item.getId().asString()`: a two-hop
method chain that strict Law of Demeter would wrap in a forwarder (`item.getIdAsString()`). Rejected as the
default for three reasons. **(a) The VO carve-out.** LoD is about not coupling to a collaborator's *navigation
structure*; an id returned by `getId()` is a *value*, not a behavioral object whose graph you're reaching
through, and asking a value for its own text form couples you to nothing navigable. **(b) Middle-Man
counter-smell.** A per-projection forwarder set (`getIdAsString`, then `getCurrentSceneAsString`,
`getTargetAsString`, … = field × format) is exactly Fowler's *Middle Man* — it bloats the aggregate's surface
with representation plumbing and drifts it toward a DTO, a worse smell than the chain it removes. **(c)
Presenters are the right place to reach.** They are infra adapters whose job is to render domain objects (§8
sanctions handing them the objects), so navigation is inherent and localized — and the project already answers
LoD at a *coarser* grain by handing whole VOs to renderers (`ItemRenderer`), leaving only comparison keys, log
lines, and the `AffordanceContext` token list as raw-token sites where a forwarder would merely relocate one dot.

Where the LoD line *is* drawn here is §10: the **domain and use case must not reach across aggregates or for I/O
through getter chains** — that is the Demeter violation that bites (`customer.buy(product)` groping for
`LocalDate.now()`). A presenter formatting an id is not that. The meta-lesson kept alongside the technical one:
surface the Demeter option as *considered-and-declined* rather than silently defaulting to the carve-out side —
the same flag-it-even-if-rejected discipline applied to Boot-4 quirks. (Not a promotion candidate on its own —
it is the presenter-boundary corollary of §10's LoD rule.)

**A second valid-out flavor: valid by provenance *through a gate that re-runs* — the corpse blueprint.**
`[thread #2]` The calendar port returns a valid model because its adapter constructs and fail-fasts at boot;
the corpse-blueprint port (#93) — the first *runtime* consumer of authored world data — is valid-out for a
subtler reason: its validity gate lives in a *different interaction*. `InitializeGame` re-checks every
authored corpse ref on every boot (its gate checkpoints run before the idempotency guards, so a pre-seeded
world still re-validates), presenting authoring faults there; by the time a death pulls a blueprint the
authoring is valid by provenance, and the adapter may construct real `ItemTemplate`s and `Chance`s. What can
still fail at death time is therefore never "invalid authored input" but **drift** — a persisted `corpse_ref`
against a since-edited seed — an integrity fault in the port's own error, propagating to `presentError` with
the *no-half-death* rule: the blueprint is pulled before the transaction opens, so a failed pull fails the
whole strike and nothing is written. Two sharpenings fall out. *One file, two currencies:* the same YAML
behind the same adapter now serves invalid-capable `*Entry` carriers to the boot gate and valid models to the
death pull — provenance, not the adapter, the file, or the hexagon side, decides the currency (the §3 rule,
now demonstrated within a single class). *A different contract is a new port, not a new method:* the runtime
need did not widen the seed port ("the whole authored world, once, invalid-capable") but got its own narrow
one ("one minting recipe, on demand, valid") — output-port granularity following the *contract*, not the data
source.

**A cache below the currency translation is an adapter detail; a cache that moves the currency or the failure
routing is a §3 decision — the seed memoizer vs. the calendar.** `[thread #2]` The memoized seed (#95) and the
cached calendar look like one pattern — a driven adapter holding a parsed authored resource — and are
architecturally two. The calendar's eager fail-fast cache *is* the design: it changed the port's currency
(carrier → valid model) and moved invalidity from a presented outcome to a boot fault — the documented
cached-as-config deviation (§11). The seed memoizer changes neither: both ports keep their currencies, a broken
seed still surfaces through `loadGameSeed` under the boot use case's checkpoint as a *presented* outcome, and
the memoizing accessor throws raw so each port method still wraps into its own error — "one file, two
currencies" survives the cache. The litmus that generalizes: **does the cache change what crosses the port, or
where invalidity surfaces?** No → an implementation detail, decided freely inside the adapter (lazy, sitting
*below* the error translation). Yes → the §3 deviation, taken consciously. Two corollaries. *Motive:* the
memoizer was justified by provenance, not performance — it turned "the seed is assumed unedited after boot"
(an assumption doing load-bearing work in the valid-by-provenance-through-a-re-running-gate argument above)
into "one parse per run" (an invariant); a cache that merely saves milliseconds on a rare path stays unwritten
under emergence. *ISP side:* the shared snapshot is the cohesion payoff of one adapter serving several ports
over one resource — split the adapter per port and you either parse twice or mint a third holder collaborator;
this realizes the persistence module's "single adapter class: cross-cutting concerns applied once" rationale on
a source adapter, while port granularity keeps following the contract, not the data source (previous
paragraph). The license is narrow, not general: adapter state stays a smell except as a write-once snapshot of
an immutable resource held in immutable carriers — `volatile` for safe publication, no locking (a racy
duplicate parse is benign), failures never cached so a retry stays live. (Promotion candidate, flagged not
promoted: *a driven-adapter cache is architecture-invisible iff it sits below the port's error translation and
changes neither the boundary currency nor where invalidity surfaces — test any cache proposal against those
two invariants, and justify it by provenance-tightening, not throughput*.)

**The carrier family named: boundary objects — Jacobson's dropped stereotype, resurfacing at the ports.**
`[thread #2]` Stepping back from the shapes this section has accumulated, the driven-port return contract now
shows **three currencies**: the *invalid-capable carrier* (`GameSeed`'s `*Entry`s — untrusted authored input,
deliberately dumb, carrying possible invalidity inward for the use case to present), the *valid-out composite
carrier* (`CorpseBlueprint` — valid by provenance, composed of real model types, yet the composite itself
port-owned), and the *model directly* (`GameCalendar`, the persistence aggregates). The middle currency is
the distinctive one — model-grade material at a port-side address — and deserves a family name: **boundary
objects**, types owned by `core/port/*` that the use case and the port's adapter may hold equally, yet that
are emphatically not models. The name is not new: Jacobson's OOSE robustness analysis had three stereotypes —
entity, control, boundary — and the Clean DDD fusion has been systematically recovering them (entity objects
became the model; control objects became the use cases; boundary objects are the third, resurfacing at the
ports). Evans' closed building-block taxonomy (Entity, VO, Aggregate, Service, Factory, Repository, Event)
has no slot for "consumer-owned contract vocabulary of an external interface", which produces the two
canonical failure modes: **taxonomy pressure inward** — the thing is declared a VO and moved into the model,
letting a data source's projection shape colonize the concept space (the blueprint deliberately excludes the
loot templates' own ground-spawn rules — "a minting recipe for one death, not a world-population plan";
importing that exclusion into the model would be exactly the colonization) — and **pressure outward**, an
infrastructure "DTO" growing framework annotations, invisible to the use case. Nor is a boundary object a
*layer*: the presenter side proves it by refusal — use case → presenter passes domain objects naked (the
methodology's no-Response-Model relaxation), because immutability plus correct dependency direction make the
model safe currency there. Martin mandates boundary wrappers at every boundary, reflexively; Evans mandates
model everywhere (his ACL translates foreign data straight into domain objects — and validates at the edge,
which is exactly what breaks "authored invalidity is a *presented* outcome"); Clean DDD picks the currency
per port, by the provenance-and-purpose rule this section already owns.

**The staging area: valid-out composites may graduate; invalid-capable carriers never do.** `[thread #1]`
The middle currency is also the *unstable* one — a staging area where a contract-shaped composite waits for
evidence that it is a concept. The graduation evidence is exactly two pressures. *Behaviour envy, read
through the Demeter carve-out:* LoD applies to objects, not data structures — reaching through a declared
carrier is its contract, so `blueprint.getCorpseTemplate().instanceAt(...)` in `mintRemains` is clean *as
long as the blueprint is a carrier*; the moment the chain starts feeling dirty, the reader has begun seeing
an object, and "is this chain LoD-dirty" and "is this carrier a proto-model" become the same question. *A
second consumer* treating the composite as a concept rather than a delivery. Graduation is one-way (a model
type never demotes to a carrier) and upgrades the port's return contract from the second currency to the
third — the `GameCalendar` end state. The invalid-capable kind, by contrast, never graduates: dumbness under
untrusted provenance is its permanent job, and the persistence module's read-model VOs prove that staying
contract forever is an honourable end state.

**The `mintRemains` verdict, recorded with its triggers.** The LoD reading of `mintRemains` suggested
`Npc.mintRemains(Dice, CorpseBlueprint)` — and the proposal is **blocked by `core.model ↛ core.port`**, on
purpose: the ArchUnit guard is the "carriers are not models" stance mechanized, so the migration is only
expressible after graduation, a separate prior decision. Even after graduation `Npc` is the wrong home by the
home test: the rule's inputs are blueprint-owned (the corpse template, the loot odds); the NPC contributes
one value (the death scene) plus the already-consumed `corpseRef`; and the method would mint the bogus
`npc → item` model edge the `SpawnRule` relocation to `spawn/` was performed to avoid. The natural landing
zone is the blueprint itself — a self-executing recipe, `mint(dice, scene)`, completing the model's factory
layer (§2's `ItemTemplate` passage). Today the evidence is not in: one consumer, one ten-line composition in
a named private subfunction (§10's "don't fetishize extraction"). Named triggers, armed: a **second death
cause** (a trap, poison, a guard slaying a fleeing NPC — any slaying outside `FightNpc` must replay the
identical remains rule, and a domain rule duplicated across use cases is the strongest graduation signal the
methodology recognizes) and **loot-from-inventory** (remains including what the NPC actually carried shifts
input ownership and reopens the home question with `npc.remains(...)` as a real candidate rather than a
misassignment). (Promotion candidate — logged as `[active]` in the methodology log, not yet promoted: *driven-port return contracts have three
currencies — invalid-capable carrier, valid-out composite carrier (a "boundary object": Jacobson's third
stereotype, missing from Evans' taxonomy), and the model itself — picked per port by provenance and purpose,
never as a mandatory wrapping layer; valid-out composites are a staging area for emergent concepts,
graduating into the model only on behaviour envy (the LoD itch on a carrier is the graduation question naming
itself) or a second consumer, while invalid-capable carriers never graduate.*)

## 4. Use cases as first-class interactions

**Interaction shape (the world-construction phase).** The actor is the *system at startup*.
World construction is **two-pass**: construct all scene aggregates, then validate that every exit
target resolves to a known scene. That second check is an *inter-aggregate* consistency rule,
so it lives in the **use case**, not on the `Scene` entity, and yields a meaningful domain
*outcome* rather than a foreign-key failure (the schema deliberately carries no FK on
`exit.target_scene_id` for exactly this reason).

**Seed through the domain.** Construction *is* the validity gate, so authored data flows in
through the domain model; Flyway owns schema/DDL only, never data. The seed-if-empty
idempotency guard lives *inside* the use case, so the guarantee holds regardless of which
adapter fires it.

**World and player are two phases of one system interaction — that present once.** `[thread #4]`
Initializing a fresh game is a *single* system-actor goal — `InitializeGame` — not two.
Constructing the authored world and placing the single player are *phases* of one `void`
interaction, because the world→player order is a **domain precondition** (a player needs a scene
to stand in), not two independent goals that merely happen to run at boot. Holding the sequence
inside one use case is what lets the precondition be enforced *where its outcome is visible*. The
decisive constraint is the rule stated next: a phase **must not present and then continue**. So
the world phase is *not* a sub-interaction that reports its own success — it is a pair of
**non-presenting checkpoints** (build the scene aggregates, resolve their exit targets) feeding
the interaction's *single* success, `presentGameInitialized`. "World already seeded" and "player
already present" fold into that one outcome, because the system actor's goal — a playable game —
is met identically whether the state was just written or already there. The phases are plain
inline checkpoints, not the heavier **subcase** machinery (a reusable procedure with its own
presenter) — that waited for a genuine cross-use-case reuse need, which has since arrived
*elsewhere* (the `orient` subcase, below); `InitializeGame`'s phases are single-use, so they stay
inline — and not, any longer, private helpers that returned a boolean gate. That boolean was the tell that a non-terminal phase was
being treated as a terminal interaction: it *presented* its outcome **and** *returned a
continue/stop flag*, straddling the helper/subcase split and doing the one thing the
single-presentation rule forbids. What remains is the validity gate, the inter-aggregate
resolution (every exit target *and* the starting scene resolve to an authored scene — checked
**in-memory** against the world being built, because on a first run the store is not seeded yet,
so a store lookup would be a false negative), and a now-*single* transaction-tight
seed-and-create — all converging on the one presentation.

**Presentation is terminal — and `InitializeGame` is what forced the invariant into the open.**
The general rule now lives canonically in `clean-ddd-core` → *Unidirectional flow of control* →
*Presentation is terminal* (exactly one `present*` per run, reached as the interaction's last act;
a `present*` relinquishes control completely rather than calling a subroutine; the use-case-side
twin of the controller rule, which never branches on a result or chains use cases). It was
**promoted out of this project** — the methodology log carries a retroactive pointer entry — so it is not restated in full here — this section keeps only
game-clean's own contribution. That contribution is the *evidence*: merging world-construction and
player-placement into one use case is what made the rule load-bearing, and it caught the concrete
violation described above — the private phase helper that *presented* its outcome **and**
*returned a continue/stop boolean*. That straddle is exactly the trap a phase-by-phase merge
invites, which is why naming the rule interaction-globally was what surfaced it here.

**Transaction corollary.** `[thread #3]` When the single outcome is a success behind a write, the
rule takes a concrete shape: the one transaction block holds the write set and nothing else, and
the success is the **statement after it** — the interaction's terminal act, so nothing runs after
it. Statement order is the after-commit order, and a rollback skips what follows by throwing; no
hook is involved (§5). Where the block can settle more than one fate (a lost race), it returns
which one, and the stripes are an `if`/`else` after it. Failures *before* the transaction
present-and-return directly (each its own stripe); a failure *inside* it throws, rolling back and
unwinding to the single outermost `catch → presentError`, so even the error path presents exactly
once. One outcome also invited **one atomic unit**: the world-seed and player-create guards-plus-
writes that were two transactions collapsed into a single `doInTransaction`. The boundary that
keeps the rule from over-reaching: a success presentation and a domain-event dispatch are
**not** a second presentation — scheduling deferred work, or dispatching an event that later
triggers a *different* interaction, is allowed (that is the §8 event spine); the invariant governs
an interaction's own forward `present*` calls, not the causal chain it may set in motion.

**The converse boundary — an interaction may set a causal chain in motion, but may not defer its
*own* outcome into one.** `[thread #3]` Designing the first combat strike (`hit <npc>`, #66) posed
the tempting inversion: end `playerTriesToHitNpc` by dispatching a "combat episode" event and
presenting "you've tried poking the goblin", letting a system-actor interaction roll the attack
later. That is *not* the sanctioned event dispatch above — it cuts the user goal in the middle.
The interaction's outcome stripes (*miss / hit for damage / kill / target no longer here*) are
exactly what the presenter needs to situate the player's next action ("swing again or flee");
"you've tried" is a *receipt*, not a stripe, and the real outcome would arrive later,
asynchronously, unattributed to any goal the player is still pursuing. It also splits actor from
decision: the roll — the domain decision belonging to the player's goal — would migrate to a
system interaction, leaving the asserted actor's interaction deciding nothing. The line, then:
the causal chain an interaction may launch carries the *world's reactions* to its outcome; the
outcome itself — everything the initiating actor needs answered to choose their next action —
resolves synchronously within the interaction. (Promotion candidate — logged as `[active]` in the methodology
log, not yet promoted: *an interaction may dispatch events for reactions, never for its own resolution — if the actor needs
the result to decide their next step, it is an outcome stripe, not a reaction.*)

**A third phase, and the use case turns stochastic without losing its testability.** `[thread #2]` `[thread #3]`
Seeding *items* is a third phase of the same `InitializeGame` interaction — world → player → items — for the
same reason player-placement was the second: world→items is a *domain precondition* (items need scenes to
spawn into), checked in-memory against the world being built, exactly like the exit-target and starting-scene
resolutions. It folds into the one success (`presentGameInitialized`) and the one atomic unit: a third
idempotency guard, **spawn-if-none**, joins seed-if-empty and create-if-absent inside the single
`doInTransaction`, so a restart never re-rolls. What is *new* is that the phase is **non-deterministic**, and
the resolution is the lesson: the random rolls run *outside* the transaction (a pure in-memory construction
with no persistence effect), and only the saves sit inside it, while the use case stays deterministic under
test even though production spawns at random. The single success also carries the items *spawned this run*
(empty on an idempotent re-run) — generated effects, reported distinctly from the authored scenes, which are
the full world on every path.

**The source of that non-determinism is a *domain* capability, not an output port — this reverses the earlier
"entropy is an output port" stance.** `[thread #2]` This section first concluded that the entropy was an
**output port** (`RandomnessOperationsOutputPort`), kept *distinct* from the opaque-identity port
(`IdGeneratorOperationsOutputPort`) as "two randomness roles on two ports." That has been reversed: game
randomness is now a domain type, **`Dice`** (`core/model/dice/`), with `roll(Chance) -> boolean` and
`pick(List) -> T` — and `RandomnessOperationsOutputPort` and its JDK adapter are deleted. **For an RPG, dice
are domain, not infrastructure.** The model already owned the probability *semantics* — `Chance`,
`SpawnRule.rollPlacements`, `DayPhase.pickMessage` — and only the raw entropy bit (`nextDouble()`) ever reached
out through the port; completing the ownership (the model rolls its own dice) is the DDD-faithful framing. It
is also the **cardinality rule taken to its conclusion** (clean-ddd-core → *Where inter-aggregate business
rules live*): *value when read once, supplier/source only when the model owns the cardinality.* The spawn loop
draws N times — the model owns the cardinality — so handing it a *port-closure* (`randomnessOps::nextDouble`)
was the half-measure: own the source as a domain collaborator, don't smuggle an effect-function over an adapter
into the model's loop. `Dice.pick(List)` also *absorbs* the scale-and-clamp uniform-selection mechanic that
`SpawnRule.pickScene` and `DayPhase.pickMessage` had each duplicated, and `roll(Chance)` keeps `Chance` (now in
`core/model/dice/` beside `Dice`, which also breaks the `item`↔`dice` package cycle `roll(Chance)` would
otherwise create) as the pure odds authority it asks.

**Determinism — the port's whole justification — survives the reversal, achieved with a domain abstraction
instead of a mocked port.** A **seeded** `Dice` (`SeededDice`) gives deterministic tests (and opens a
reproducible-world-from-a-seed feature later — noted, deferred; no config-seed is wired now), while production
uses a thread-safe `SystemDice` (`ThreadLocalRandom.current()` per draw — safe to share across the boot/seeder
and ticker threads that roll dice). Tests script a tiny `ScriptedDice` (fixed roll booleans + pick indices),
which reads cleaner than computing what a seed produces and keeps the exact-placement / draw-ordering
assertions. The move also **avoids a global-state trap**: a "domain service over `ThreadLocalRandom.current()`"
would put global mutable state in `core/model/` (a Clean-Arch smell); an injected/seedable `Dice` keeps the
dependency explicit and confines the entropy to one clearly-labelled `SystemDice`.

**The principled line — and the asymmetry with the time port is the lesson, not an inconsistency.** Wall-clock
*time* is the world *outside* the game, delivered as a **value read once** in the shell, so it stays an
infrastructure port (`GameTimeSourceOutputPort`); *dice* are *part* of the game, so they are a domain
capability the model owns. **Id minting followed the dice across the same line — and that reverses a stance
this section held for exactly one session.** The first cut of this passage argued the **id generator stays a
port** (id-encoding is infrastructural, the NanoID alphabet the generator's private concern), so
`ItemTemplate.spawnInto(Supplier<ItemId>, Dice)` *deliberately mixed* an infra-closure (ids, behind a port)
with a domain collaborator (dice). The very next session (#53) judged that the inconsistency, not the design:
that `spawnInto` signature was the **only** place a camouflaged output-port closure still crossed into the
model. Once `Dice` is a domain capability, an id *rolled from dice* reaches nowhere outside the hexagon — and
NanoID was only ever "roll a uniform RNG N times over an alphabet," the same algorithm — so the id port earned
nothing the model couldn't do itself. It was deleted: `ItemTemplate.spawnInto(Dice)` now takes *only* the
dice, and `ItemId.mint(Dice)` rolls its own body via the in-model `Ids` helper (§2's dissolution). The
remaining asymmetry is clean and *purely* time-vs-game: wall-clock time stays a port (world outside, a value
read once); dice — *and the identities minted by rolling them* — are domain.

**Sharpened boundary rule, now fully realized** (superseding the old "entropy is an output port" *and* the
one-session "id generator stays a port"): *no infrastructure crosses into the model as a callable; the model's
own domain collaborators (`Dice`) are fine; ports deliver values read in the shell.* With the id supplier
gone, this isn't just stated — there is no longer **any** port-closure threaded into a model method. The lesson
that the old "two randomness roles on two ports" framing got wrong also generalizes: identity and dice were
never *one role split in two ports*; they were two concerns mis-filed as ports, and both turned out to be the
*same* domain capability (rolling) once examined. (Promotion candidate, flagged not promoted: *when an RPG has
a domain `Dice`, both stochastic outcomes and generated identities are the model's own — neither is an output
port; determinism is preserved by a seeded `Dice`; the discriminator is "is this part of the game or the world
outside it," and the acid test is that no infrastructure crosses into the model as a callable.*)

**Decomposition of `InitializeGame` examined and deliberately deferred — the assembly extraction is a
pre-made decision awaiting its trigger.** `[thread #4]` At thirteen checkpoints (world → player → items →
NPCs, each a legitimate stripe or gate) the interaction was examined for decomposition and left as is: it
still reads top-to-bottom as the exact scenario, the mechanics already live in private statics, and doctrine
puts no ceiling on checkpoint count. But the examination settled the *shape* of the eventual refactor, so it
need not be re-litigated. First, the growth vector is not the goal but **per-content-kind replication**: each
authored kind adds the same triple (construction gate → resolve-spawn-scenes → roll) plus a transaction guard
plus a presenter stripe — and checkpoints 2–12 are pure computation touching no port, i.e. functional core
accreting in the imperative shell. The agreed move is a **Path 1 assembly extraction**: a package-private
assembly collaborator in the `initialize` package (not `core/model/` — it consumes the `port/seed` carriers,
which the `core.model ↛ core.port` guard forbids the model to see, and the authored handles are deliberately
non-identities) that returns the validated, populated in-memory world or throws **payload-carrying authoring-
fault types** the parent catches and presents. No `SubcaseAlreadyPresented` is involved — the marker exists
only for callees that *present*, and Path 1 helpers never do; the `buildContainments`/`buildAuthoredNpcs`
throws of `InvalidDomainObjectError` are the in-file precedent, extended from the construction gate to the
resolution rules. Second, the presenter port has the same disease: `presentItemSpawnSceneUnknown` /
`presentNpcSpawnSceneUnknown` are one stripe ("an authored spawn scene doesn't resolve") distinguished by
data, to be folded into a kind-parameterized `presentSpawnSceneUnknown(kind, map)` in the same refactor.
Rejected alternatives, with reasons: a subcase (solves cross-use-case reuse with owned presentation — nothing
here recurs elsewhere); splitting the interaction (the phase order is a domain precondition, and a split
would push sequencing into `BootSequence` — the forbidden controller orchestration, settled earlier in this
section). **Trigger: the next authored content kind.** That is when the triple replicates a third time and
the extraction pays for itself; until then the interaction stays the honest scenario narrative.

**Read-only and read-write interactions over one shared scene presentation.** `[thread #2]`
`Look` (read-only) and `move` (read-write, the first interaction to *update* an aggregate) both
operate *from the acting player's current scene*, reaching their outcomes by **branch-and-present**
(missing player, dangling current-scene reference) rather than by throwing. That shared grounding —
not the use case — is what decides presenter sharing, and `move`'s arrival **corrected the first
guess**. The guess was that only the narrow scene-rendering capability would be shared, each use case
keeping its own not-found outcomes. But because `move` resolves the *same* player-and-current-scene
prologue, the not-found outcomes are shared too: the cluster is the outcomes of "locate where
the acting player stands, or say why we can't" — lifted into the shared `OrientPlayerPresenterOutputPort`
(the `orient` subcase's presenter port — see below), which each consumer's concrete presenter now
*implements directly* beside the use case's own port (the flat-port rule below; the interface-extension
chain this cluster was first shared through is retired). The scene rendering itself later proved the part
that was *never* truly shared: observing where one stands (`look`) and entering a new scene (`move`) are
two Cockburn stripes — `presentScene` / `presentSceneEntered`, declared on each use case's own port,
rendered alike today by the one `CurrentSceneRenderer`. The lesson survives both revisions:
**outcome-sharing tracks the shared prologue, not the use case** — any later interaction
grounded in the current scene (`examine`, `take`, `hit`) joins the same cluster.

**Items sharpen the prologue's edge: a scene's *contents* track the scene each use case presents, not the
prologue.** `[thread #2]` `[thread #4]` The obvious move when items arrived was to fold "the items on the
ground" into the `orient` result alongside player + scene. It is wrong, and the reason draws the boundary of
the shared prologue precisely. The prologue resolves *where the acting player stands* — and `look` presents
*that* scene, but `move` presents the scene it *enters*, a different scene whose items `orient` (which
resolved the origin) cannot supply. So items are not part of the prologue; they belong to **whichever scene
the use case presents**, and each use case fetches them for that scene (`look` the current, `move` the
target) through the shared `ItemRepository` port and the shared `presentScene(scene, items)` renderer
capability. The prologue stays exactly *player + location*; presentation-content (scene + its items) is the
per-use-case part. `take` will confirm the split from the other side: it needs the current scene's items but
**presents none of them**, so it reuses the same fetch without the rendering — the contents are an input to
its logic, not an outcome.

**`inventory` bounds the prologue from below: an interaction not grounded in the scene does not reuse
`orient` at all.** `[thread #2]` `[thread #4]` Listing the player's keeping needs the acting player but not
where they stand, and the reflex to reuse the `orient` subcase anyway (every other player-facing use case
opens with it) fails the same test that kept items out of the prologue. Reuse would over-fetch a scene the
interaction never reads — and, worse, *import a false failure*: a dangling current-scene reference would
block looking into one's own pockets, presenting a scene outcome for a goal the scene does not touch. So
`inventory` resolves the player **inline** (the four-line player half of the prologue) and declares
`presentPlayerNotFound` on its *own* presenter port; only the *rendering* is shared, through the same
`OrientRenderer` collaborator (the composition axis of sharing — vocabulary stays per-goal, English stays
single-sourced). The duplication is the cheaper debt: a resolve-player-only subcase would be speculation
until a second player-only interaction exists (emergence, §2), at which point `orient` itself could be
recast as "resolve player" + "resolve their scene". The finding completes the earlier one: outcome-sharing
tracks the shared prologue — and so does *subcase reuse*; an interaction that shares only half the
grounding shares neither the port nor the subcase, only the renderer.

This split sharpens the project's headline finding into **three orthogonal axes of sharing**, each
resolved by its own mechanism. The *port vocabulary* is shared — the subcase owns its narrow port and
every consumer's concrete presenter implements it directly (flat composition, not an extends-chain —
see *Flat presenter ports everywhere* below), with **no default methods** (a presenter port stays
behaviour-free; how a scene renders is an adapter concern).
The *adapter rendering* is shared — a single `CurrentSceneRenderer` collaborator over a `Console`
facade (§7), injected into two thin per-use-case presenters: **composition**, not a presenter base
class (which would overclaim "is-a scene presenter") and not a grab-bag port. And the *use-case logic*
is **now shared too**, through the `orient` subcase below. That last axis **reverses an earlier
stance** ("share the vocabulary and the rendering; *never* the logic"): the prologue had been
inline-duplicated because a naive prologue subcase would *present on failure and continue on success* —
the present-or-continue straddle the single-presentation rule forbids. The guarded-prologue subcase
dissolves that straddle, so all three axes are now shared.

**The `orient` guarded-prologue subcase — sharing decisions *and* presentation.** `[thread #4]` The
shared opening (resolve the ambient player → read → resolve their current scene) that `look` and `move`
both perform — and that `examine`, `take`, ... will reuse — is factored into the project's first
**subcase**, `OrientPlayerSubcase.playerGetsBearings()`. It is a *third* subcase shape, distinct from
the methodology's two paths (a pure **helper** that returns/throws and lets the parent present; a
**terminal subcase** that presents and *always* throws, never returning). `orient` **fuses the two,
keyed on the outcome branch**: its **failure branches behave as a terminal subcase** — a missing player
or a dangling current-scene reference is *presented* through the shared presenter, then signalled by
throwing the marker `SubcaseAlreadyPresented`; its **success branch behaves as a helper** — it presents
nothing and *returns* an `OrientPlayerResult` (player + current scene) for the parent to act on (`move`
mutates the player, `look` renders the scene).

Each invocation therefore does exactly one of {present-and-throw, return-without-presenting} — never
both — so **"presentation is terminal" holds at the granularity of the whole interaction** (parent +
subcase): on every path through `look`/`move`, exactly one `present*` fires. The marker rides the
parent's checkpoint ladder — a dedicated `catch (SubcaseAlreadyPresented)` *ahead of* `catch (Exception)`
swallows it as a no-op (the presentation already happened), while genuine faults (a malformed id, a
persistence error) fall through to `presentError`. The swallow lives in the **parent's catch, not the
presenter**: an attempt to filter the marker inside `ErrorHandlingPresenterOutputPort.presentError` was
**rejected** because it gave a *humble* presenter port a *flow decision* and a `default` method (both
against the behaviour-free-port rule above) and rippled a method rename across every presenter — the
explicit parent catch is local, honest about control flow, and is the methodology's own prescription.

The methodology framed Path-1-vs-Path-2 as a choice made *per subcase*; `orient`'s finding is that for a
**guarded prologue** the choice is naturally made *per branch* — equivalently, **a terminal (Path-2)
subcase may return a result on its non-presenting success branch**. This has since been **promoted** into
`subcases.md` (§Mixed / guarded-prologue subcase — together with the parent-catch swallow of the marker and the
`SubcaseAlreadyPresented` name), and the methodology log carries a retroactive pointer entry for it.
The composition-root consequence — parent and subcase share one ad-hoc-`new`ed presenter instance — is
in §6.

**The parent's swallow is a build-time check, and the check is lexical.** `[thread #4]` The contract above
has one silent failure: a parent without the dedicated catch lets the marker fall into `catch (Exception)`
and presents an error on top of the outcome already shown. A checked marker was rejected (the catch-all
satisfies the compiler, so it guarantees nothing). Instead an ArchUnit rule (#110) requires every call to a
`*SubcaseInputPort` method, from a class that is not itself a subcase, to sit inside a `try` catching
exactly `SubcaseAlreadyPresented`; ArchUnit exposes the enclosing try blocks of each call
(`JavaAccess.getContainingTryBlocks()` / `TryCatchBlock.getCaughtThrowables()`). Three findings from the
fixtures. First, "inside" means *the call's own bytecode, in the same method*: a subcase call moved into a
lambda (a transaction callback) or into a private helper is reported even when a guarded `try` invokes it,
because the rule cannot follow the call graph. That false positive is accepted as a convention, not fought:
**subcase calls stay directly in the interaction method**, which is where all of them already are and where
the checkpoint ladder is readable. Second, nesting is invisible: an inner `try` with only a catch-all inside
an outer guarded `try` passes although the inner catch-all gets the marker first. Third, the catch body is
not inspected, and a returning-only subcase port method is treated like a presenting one. The last two are
stated limits; the parents' interaction tests keep covering what the catch does. The rule also makes the
`SubcaseInputPort` suffix load-bearing: it is how a subcase port, and so a subcase, is recognized.

**The first *multi-interaction* use case — `examine`, and where conversational state lives.** `[thread #4]`
`[thread #3]` `look <target>` / `examine <target>` is the project's first goal whose presentation in *one*
interaction sets up a *follow-up* interaction that completes it. The player names a target; if the fragment is
ambiguous the system offers a numbered menu and the player picks "2". The pivotal question — *where do we
remember the offered list so a later "2" resolves?* — answers itself once the list is named correctly: it is
**conversational/parser state, a delivery-mechanism concern (§9), so it lives in the driving adapter
(`AffordanceContext`, a terminal *resource* per §7), never in the core.** The candidate homes for that buffer
all fail except that one — the prototype use case (fresh per interaction), the ad-hoc-`new`ed presenter
(per interaction), a domain aggregate (no invariant, no identity — UI scratch), and the database (wrong
lifetime: the prompt must survive *to the next line*, not across `bye`/restart) — leaving the
session-lifetime terminal resource as the only fit. The decisive payoff is concurrency-honesty (`[thread #3]`):
the buffer remembers **identities, not positions**, and the follow-up interaction
(`playerExaminesChosenCandidate`) is id-precise and **re-validates against live state**, so a candidate an NPC
removed between offer and pick surfaces as an honest "no longer here" outcome rather than a number silently
pointing at a different item.

**But the core is oblivious to the *form*, not to the *conversation* — and a controller that presents is the bug
that hides the difference.** `[thread #4]` A first cut had the console *resolve* the pick against the buffer and
*present* the "nothing pending" / "no such option" failures itself (raw `printLine`s), re-calling a
`playerExaminesItem(id)` interaction only on a hit. That is the classic Clean Architecture violation twice over:
the controller *decides* (hit vs. miss) and *renders* an outcome, bypassing the presenter every other outcome
goes through. The fix forces a sharper line than "conversational state is infra, core is oblivious": the core is
oblivious to the **form** of the offer (the numbered menu, the styling, the buffer) but it **owns the
conversation** — *presenting* every selection outcome (described, nothing-offered, no-such-option, no-longer-here)
is the use case's prerogative. So selection becomes a real examine interaction,
`playerExaminesChosenCandidate(ordinal, offeredTokens)`, and the console *only detects the selection intent and
delegates*. The earlier obliviousness was only purchased by letting the controller present — the very thing being
fixed; honoring "no presentation in controllers" necessarily pulls the *conversation* (not the *form*) into the
core. This makes examine a textbook multi-interaction use case: a stateless use case whose between-interaction
state lives outside it and is **supplied per interaction**, each interaction loading what it needs.

**Dependency rejection picks the carrier: the controller hands the offer in as a *value*, not a *port*.**
`[thread #4]` Once the use case must resolve the pick, it needs the offered set — so either it reads a new
output port, or the controller (the imperative shell) hands it the remembered tokens as a parameter. We chose the
value: `playerExaminesChosenCandidate(int ordinal, List<String> offeredTokens)`. This is the methodology's own
"functional core, imperative shell" / dependency-rejection rule generalized from domain rules to conversational
input — *pass a value when the input is read once, unconditionally; reach for a port only when the core owns the
cardinality.* The offer is read exactly once per selection, so a value beats a port: no new port, the
`examineUseCase` bean's dependencies are unchanged, and the core gains no "selection buffer" abstraction — it is
simply told "these were offered, here is the pick." The shell resolves its own I/O (its `currentOffer()`) and
hands the core the result; the core decides and presents. Robustness is unaffected because the chosen token is
re-validated against live state regardless of what the offer claimed, so a stale or wrong list cannot mislead —
worst case it resolves to "no longer here." (Promotion candidate, flagged not promoted: *conversational state for
a multi-interaction use case is supplied to each interaction as a value by the driving shell — dependency
rejection — not fetched by the core through a port, when it is read once per interaction; and presenting the
outcomes of that conversation is the use case's prerogative, never the controller's.*)

**The buffer holds a raw id *token* (`String`), not the `ItemId` model VO — and the reason sharpens "primitives
inward".** `[thread #2]` The first cut had `AffordanceContext` trade in `ItemId`. The objection that corrected
it: **trust flows with control direction.** The core hands its models *outward* to the driven adapters it drives
(presenters, the persistence gateway reconstituting aggregates), so those are legitimately model-aware; but a
*primary* adapter — the console loop that **reads** this buffer — is the "primitives inward" edge (§6), where
the core owns value-object construction at the single gate. Every other inbound console path already obeys this
(`move(String exitName)`, and `PlayerOperationsOutputPort.currentPlayerId()` returns a `String` on purpose), so
a driving adapter holding a model would be a lone exception with no precedent — all the model-in-infra cases are
on the *driven* side. The decisive move is not merely tolerable but *more* faithful: do the `ItemId → String`
flatten on the **driven** side, in the presenter, where the model legitimately lives (rendering an identity to a
stable token is a presentation act, like rendering a description to styled text); the buffer then carries a pure
correlation token and the primary adapter stays model-free. A model type would have bought nothing here anyway —
the token is **relay-only** (written once by the presenter, read once by the controller, forwarded straight into
the input port), and a type earns its keep by guarding *operations*, of which there are none; its only effect
would be to drag the core onto the primary adapter. This is the domain-agnostic `Console` precedent (§7) applied
on the axis that matters — *a shared terminal resource touched by the driving loop is kept model-free* — not the
"does it segregate behaviour" axis. The forward fit confirms the cut: when `look <exit>` adds a second
examinable kind, "how do I tag a selection token by kind?" is answered **inside infrastructure** (a tagged token,
or separate buffers), explicitly *not* by reaching for a core `Examinable` type — further evidence the buffer
should not touch the core at all. (Promotion candidate, flagged not promoted: *the carrier type at a
driving-adapter edge follows the trust direction — primitives inward, even for a value that began life as a
domain VO on the driven side; flatten on the trusted side, relay a token on the untrusted one.*)

**A multi-interaction conversation has two layers — and the *continuation* logic belongs to the infra one, not
the use case and not the controller's body.** `[thread #4]` `examine`'s disambiguation raises a lifecycle
question the single-interaction use cases never did: *what ends the pending offer?* The menu persists across
turns (it is conversational state, above), so something must decide when a later line still answers "which
one?" versus moves on. The reflex is to read that as *conversation logic* and recoil from finding it in the
driving adapter (`!(command instanceof SelectCommand) → clear`), because "the conversation is the use case."
The recoil is half-right, and splitting the two halves is the finding. A conversation has a **semantic** layer
— the dialogue's steps, decisions, and outcomes (is the target ambiguous? menu-or-describe? re-validate the
pick? which outcome?) — which *is* the use case, and which already lives wholly inside `ExamineUseCase`: the
controller decides nothing and renders nothing, it hands `currentOffer()` in as a value and the use case
presents every outcome (above). And it has a **modal input-routing** layer — given a *line-oriented* channel,
which interaction does the next raw line invoke while an offer is open — which is the *shape of the input
device*, not the dialogue: a GUI barely has it (the menu is buttons; clicking "2" invokes selection directly),
a voice UI has another form again. The `clear` predicate is purely this second layer.

**That layer is irreducibly infrastructural — it cannot move to the core even in principle, and it is the same
category of logic the adapter already owns.** `[thread #4]` The continuation predicate quantifies over
`Command` types (`SelectCommand` continues the examine offer; a future card-play continues a tavern game), and
the `Command` set is the parser's output that §9 deliberately keeps out of the core (Guidance presents
*abstract* outcomes precisely so no command vocabulary crosses inward). "A bare number continues the examine
conversation" is therefore *unspeakable* in the core without importing the very vocabulary we engineer to
exclude. And `CommandParser` is already logic in the primary adapter (tokenizer, verb registry, intent
production) that no one calls a violation, because parsing *is* the adapter's job — a conversation mode is just
a **context-sensitive parser**, reading the next line differently because an offer is open. Clean DDD evicts
*business decisions* from adapters; it does not evict *delivery-mechanism logic* — parsing, rendering,
input-mode management *are* the adapter. So `clear` is not use-case logic leaking outward; it is
input-interpretation, sitting where the parser already sits. Proliferation (combat, spells, a tavern card
game, trading, each with its own continuation rule) is then an *intra-infrastructure* structuring problem, not
a boundary breach, with an infra-local answer that keeps the dispatcher flat: give each conversation a small
infra **mode object** owning its pending affordance *and* its own "does this line continue me?", and reduce
the dispatcher to generic plumbing — an active mode gets first crack at the line, on refusal it is abandoned
and the line falls through to normal parsing. New conversations are new mode objects; `ConsoleSession` never
grows an `instanceof` tangle. This is the classic modal-input-stack / REPL structure. The core is *not* absent
from the lifecycle — it *opens* the pending state by presenting the ambiguous outcome (`presentAmbiguousTarget`),
the presenter arms the mode as it renders the menu (the core-signal → infra-realization handoff, above), and
infra alone decides which keystroke continues it. By emergence (§2) the framework waits: one conversation
today, so the one-line predicate stays; the mode object earns itself at conversation #2. (Promotion candidate,
flagged not promoted: *a multi-interaction conversation splits into a semantic layer owned by the use case and
a modal input-routing layer owned by the delivery mechanism; the continuation predicate is the latter,
irreducibly infra because it quantifies over the command vocabulary the core excludes, and scales by
per-conversation mode objects under a generic dispatcher — a context-sensitive parser, not use-case logic in
the adapter.*)

**Two other homes for the continuation logic were weighed and rejected.** `[thread #4]` *Moving `clear` into
the presenters* — only `presentAmbiguousTarget` arms, every other present-method clears — restores a tidy
"presenter writes / controller only reads" symmetry but fails on the discriminator: clearing keys on the
*input intent* (select vs. anything-else), which the presenter cannot see, and the shared success outcome
`presentItemDescription` is reached by *two* paths (designate-by-description and designate-by-selection) whose
clearing needs are opposite — clear it and repeatable selection plus retry-after-a-bad-pick break; don't and a
fresh `examine` leaves a stale offer armed. A presenter method cannot tell the paths apart, and splitting the
converged outcome to carry clearing semantics would re-introduce, for an infra-lifecycle reason, the very
distinction "variation vs. extension" (below) was glad to collapse. *Reifying a Spring custom conversation
scope* (`AffordanceContext` as a `@Scope("conversation")` bean, arming as scope-begin, a `@PreDestroy` home
for end-logic) was rejected twice over: it commits the design to a framework SPI at exactly the layer Clean
Architecture keeps framework-free, and it founders on a **push/pull impedance mismatch** — Spring scopes are
*pull-based*, the container instantiating on first access within an *ambient* lifecycle (request thread, HTTP/
STOMP session) and destroying at its end, whereas a console conversation is *push-based* (the presenter pushes
content, the dispatcher signals end) with *no* container-recognized ambient unit to key on. You would
hand-build the id, holder, and store and then wear Spring's `Scope` interface as an awkward veneer, for a
`@PreDestroy` that would hold almost nothing (discarding the buffer is what scope-end already does). The
lightweight realization of the same concept — a plain object with named `begin`/`end` — needs none of that,
and is exactly what the mode object above already is. The through-line of both rejections: the continuation
decision keys on a fact (the parsed input intent) that only the dispatcher holds, so neither a downstream
presenter nor an upstream container scope is the right owner — the dispatcher is, exercising it *generically*
over per-conversation mode objects rather than in a growing switch.

**Variation vs. extension — two interaction methods, one goal.** `[thread #4]` The Cockburn structure is the
finding worth recording. The "more than one match" branch is an **extension** — entered on a *condition* (the
fragment is ambiguous), opening a sub-dialogue. The player's act of picking by number is a **variation** of the
main scenario's "designate the target" step: same target kind, same goal, a different *modality* (an ordinal
into an offered set vs. a free description). The proof it is a variation and not a separate goal is that both
designations end at the *identical* presentation — `presentItemDescription`. So `ExamineUseCase` carries two
interaction methods (`playerExaminesTarget` by description, `playerExaminesChosenCandidate` by picking from the
offer) that converge on one outcome; the extension is precisely what *makes the variation reachable* (you can
only pick "#2" from a list you were shown), and the `AffordanceContext` is the bridge between them — written by
the presenter, handed by the controller into the second interaction. Resolving a chosen pick to a concrete
identity is *internal* to that interaction (kept inline, not a public designation of its own — and inline
rather than a private helper, so every checkpoint's present-and-return stays visible in the one method): the
only driver that would designate by raw id is a future GUI clicking a row, which would earn its own interaction
then (emergence), and the public variation today is the by-selection one the terminal actually performs.

**ISP forces the orient presenter port to re-split — and port granularity tracks *outcomes a consumer can
present*, not the shared prologue.** `[thread #2]` `examine` opens with the same `orient` prologue as
`look`/`move`, so it genuinely needs that subcase's two not-found outcomes — but it renders an *item*, never a
scene, so it would never call `presentScene`. Leaving `presentScene` on `OrientPlayerPresenterOutputPort` would
force the examine presenter to implement a method it can never receive: an **Interface Segregation violation**.
So `presentScene` was re-split *down* into a new `CurrentScenePresenterOutputPort` (the capability `look`/`move`
share and `examine` does not), and the orient port shrank to exactly what the subcase itself presents. This
**re-separates what the `move`-era coincidence had collapsed**: the cluster was first lifted as three outcomes
because its only two consumers then both ended by rendering a scene; `examine` breaks the coincidence and
proves the sharper rule — **presenter-port granularity tracks the set of outcomes a consumer can actually
present, not the prologue they happen to share.** Sharing the *opening* (the subcase) and sharing the *ending*
(scene rendering) are two different axes; conflating them over-couples the third consumer the moment it shares
the opening without the ending. The renderer side mirrors the port split (the not-found rendering extracted
into a shared `OrientRenderer`, `presentScene` rendering left on `CurrentSceneRenderer`, a new `ItemRenderer`
for examine), so composition tracks the interface segregation. (Promotion candidate — logged as `[active]` in the
methodology log, folded into the flat-presenter-ports entry, not yet promoted: *port granularity follows
distinguishable outcomes per consumer; a shared prologue is not a reason to share an ending.*) The re-split has since been completed by its own logic: `CurrentScenePresenterOutputPort` is
**deleted** — the `look`/`move` "shared ending" itself proved a coincidence of *rendering*, not a shared
outcome (see *Flat presenter ports everywhere* below).

**Why the candidate *ordering* lives in the presenter, not the use case.** `[thread #2]` The disambiguation
outcome has two faces of one affordance — the visible numbered menu and the latent number→identity mapping —
and both must agree on the order, so the order is decided in exactly one place: the **presenter**. Two reasons.
First, **ordering is a presentation concern**: which candidate is "1." and which is "2." is a property of the
rendered menu, not of the domain; the use case's outcome is "these things are ambiguous" (a *set*), and
imposing a display sequence on a set is rendering — sorting it in the use case would push a delivery-mechanism
detail (that *this* UI numbers a list) into the core, the very leak we keep the whole affordance out of the
core to avoid. Second, **a single source of order cannot drift**: the presenter sorts once, hands the ordered
list to the renderer to number 1..N, and offers the *same* ordered identities to the `AffordanceContext`; if
the use case sorted and the presenter re-derived the numbering, two places would have to agree forever. So the
use case passes the matches *unordered* (repository order) and the unit test asserts membership, not order —
pinning the division of labour. The presenter stays humble throughout: the use case already decided *that* the
match was ambiguous (by calling `presentAmbiguousTarget` rather than `presentItemDescription`); the presenter
only renders that outcome and records the numbering it produced.

**Interaction methods are named as the Cockburn step, not as a service verb.** `[thread #4]` An
interaction method's name is its *actor + predicate* — `playerLooksAround`,
`systemInitializesGame` — the subject being the initiating actor (the player, or the system at
startup) and the predicate the goal it advances. A bare verb (`look`, `initialize`) reads as a
framework or service call and sheds the use-case identity the method *is*; because the summary-goal
package and the use-case class already carry the goal noun, the method is free to spell out the
step. The name then states, right at the call site, *who acts and toward what* — the same Cockburn
thread the package and class encode at coarser grain. (Sibling to `clean-ddd-core`'s presenter-method
grammar; logged as `[active]` in the methodology log as the matching rule for input-port methods, not yet
promoted.)

**Lineage — the use case is the GRASP use-case controller, turned inside out.** `[thread #4]` The construct this
section rests on — one class receiving every actor-initiated step of one user goal, beyond the delivery mechanism —
has a pedigree worth naming: Jacobson's *control object* (OOSE's boundary/entity/control split, typically one per
use case) → Larman's GRASP **use-case (session) controller** → Martin's *Interactor*, which credits Jacobson's BCE.
Larman's is the closest precedent because it sits inside a full analysis-to-code chain: use-case text → a **system
sequence diagram** per scenario (the system as a black box, actors sending it *system events* in time order) → one
**system operation** per event (together, the system's public interface) → **operation contracts** (preconditions
assumed; postconditions stated as past-tense state changes — instance created or deleted, attribute set,
association formed) → interaction diagrams rooted at the controller. His Controller pattern routes *all* system
events of one use case to one controller placed beyond the UI (a GUI or web controller is a UI object, not a GRASP
controller); the controller *delegates* rather than works (the "bloated controller" is his anti-pattern); events are
named by intent, not input device (`enterItem`, not `scan`), and carry primitive parameters the controller resolves
into model objects. Four of this project's rules are his almost verbatim: the delivery mechanism delegates to an
entry point beyond it and decides nothing (§9's thin controller); grouping per use case; intent naming (the
paragraph above, and §1's "would it survive a second adapter?" test); primitives inward (`playerHitsTarget`
building its `NpcId` is `enterItem` resolving an `itemID`).

Where it departs is the doctrine — five divergences, each a position this file argues elsewhere:

- **State.** Larman's session controller is *stateful* so it can reject out-of-sequence events (his example:
  `makePayment` before `endSale`) — the controller is exactly where §12's guard matrix would live. Here the use case
  is a stateless prototype; between-interaction state is persisted or relayed as a value (the blackjack round), an
  out-of-turn attempt re-validates domain facts and *presents* "not now", and unreachable combinations sit behind
  tripwired routing guarantees. §12 is, in effect, the rebuttal of the stateful session controller — and the
  stateless form is the one that survives what a single-user desktop session never faced: a second thread (the NPC
  ticker) and a second adapter. `[thread #3]`
- **Where the procedure lives.** Larman's procedure is readable in the *design artifact* (the interaction
  diagram); Expert and Creator then scatter it across domain classes in code (`Sale.makeLineItem`, …) — the DCI
  complaint in concrete form. Here the method body *is* the interaction diagram, and Expert is confined to
  *computation* in the functional core (§10): it still decides where arithmetic goes, no longer where sequencing
  goes.
- **Output.** His system operations may return, and the UI queries domain objects or observes them (the `Sale`
  total notifying its frame via Observer). `void` plus a presenter — continuation-passing, the caller unable to
  branch on an outcome it never receives — is Martin's addition, not Larman's.
- **Preconditions.** A contract's precondition is assumed (design by contract: a violation is a caller bug). Here
  it is split — attemptable → a presented extension stripe; unreachable → a tripwire (§12's three categories).
- **Actors.** An SSD draws the system as a black box, so an agent *inside* it is not an actor: Larman would draw
  `Time → System: tick()` and treat everything after as internal collaboration. Making `npcStrikesPlayer` a system
  operation is therefore a **design decision**, which the command channel (§8) makes true by routing the NPC's
  decision out a driven port and back in through a driving adapter. The NPC's actor status is *constructed, not
  discovered* — the right construction, since it buys the NPC the player's interaction discipline, but one a
  showcase reader should see framed as such.

**Two artifacts worth borrowing back.** The **SSD** is the missing link in §12's alignment chain (mental model →
spec → interactions → tests → affordance): between spec and input port sits "which actor sends which system event,
in what order" — for `FightNpc`, three arrows from two lifelines; cheap, code-free, and it makes a multi-actor
grouping visible at a glance. The **contract postcondition** is the checklist for the one-outcome-one-unit write
set (§5): the slain outcome's postconditions — the `Npc` deleted, a corpse `Item` created at its scene, loot
`Item`s created `Inside` it — *are* its transaction. And postconditions expose what scenario-scoped demarcation
hides: a second cause of NPC death would need its own contract listing the same postconditions, so "no death
without a corpse" surfaces as a postcondition *shared across operations* — a world invariant, visible before the
second cause's transaction is written rather than after it forgets the corpse. `[thread #3]` (Promotion candidate,
flagged not promoted: *the Clean DDD use case descends from Jacobson's control object via Larman's GRASP use-case
controller to Martin's Interactor; it keeps Larman's per-use-case routing, intent naming and primitive parameters,
and inverts the rest — stateless instead of a stateful session (out-of-sequence events become presented stripes,
not controller guards), the procedure in the method body instead of scattered by Expert, void-plus-presenter
instead of returns; an SSD links spec to input port, and a postcondition shared by several system operations flags
a world invariant that scenario-scoped demarcation would otherwise restate per cause.*)

**Lineage, continued — the critiques of dispersal, and the tell-don't-ask ancestry of the presenter.** `[thread #4]`
The Larman paragraphs above ground the *controller* half of the doctrine; two further lines ground the rest.
**Dispersal was criticized from inside the object tradition, though never against GRASP by name.** Jacobson himself
(with Ng, *Aspect-Oriented Software Development with Use Cases*) named the cost of use-case realization in AOP terms:
a use case realized as an object collaboration is *scattered* across many classes, and each class *tangles*
fragments of many use cases — the founder of use cases conceding that the realization step dissolves them. His
remedy (use-case modules woven by aspects) was too heavy to spread; Use-Case 2.0's slices are its lighter heir.
Wirfs-Brock and McKean's control styles (*Object Design*) flag *dispersed* control — logic spread thin, the big
picture invisible — while warning equally against *centralized* control's god object. In their vocabulary Clean DDD
is **centralized sequencing over delegated computation**, the compromise they circled without naming; §10's
functional core is what keeps the centralized shell from becoming the god object. Larman's own Expert carries
contraindications (Expert would have `Sale` persist itself) and the Pure Fabrication escape valve — a use-case
controller is itself a fabrication, merely kept thin. DCI (Reenskaug, Coplien) states the result — the algorithm is
readable nowhere in class-oriented code — and gives it a Context; Evans' *Services* chapter concedes that forcing
an operation onto an entity that is not its natural home distorts the model; Martin makes the split structural
(application-specific rules in the interactor, enterprise-wide rules in entities).

**The presenter descends from tell-don't-ask, not from the use-case tradition.** No critique targeted Larman's
returning controller, but four principles converge against it. *Tell, Don't Ask* (Sharp; Hunt and Thomas): code
that gets information and then decides is procedural — a UI asking the controller for a result and deciding what to
show is that shape at the architectural boundary, and the presenter port is the principle applied there.
*Command–Query Separation* (Meyer): a `void` interaction is a pure command; one that writes and returns its outcome
is both. The **London school** of TDD (Freeman and Pryce, *Growing Object-Oriented Software, Guided by Tests*; "Mock
Roles, not Objects") is the closest precedent for the whole presenter discipline — `void` methods, collaborators
notified through listener roles whose methods name outcomes, mocks as the tool for designing those roles; the
captor-based interaction tests (`testing.md`) are that school's technique. The exact difference is instructive: the
London-school listener already coarsened notification from property changes to *outcomes* — the step Larman's
`Sale`→UI Observer lacked — but typically kept the *domain object* as the notifier. Clean DDD also relocates the
notifier from the domain object to the *interaction*; the two moves together turn Observer into a presenter port.
The *humble* half comes from the humble-object line (Feathers' "Humble Dialog Box", Fowler's Passive View,
Meszaros' Humble Object). And the counter-tradition is reconciled rather than rejected: functional programming's
*return values, stay pure* holds **inside the functional core** (§10 — Bernhardt's functional core returns values),
tell-don't-ask holds **at the boundary** — each school applied at the layer where its argument is strongest.
(Citations in this and the Larman paragraphs are from memory, not checked against the texts — verify before
quoting. Promotion candidate, flagged not promoted: *dispersal of use-case logic was criticized within the object
tradition itself — Jacobson's scattering and tangling, Wirfs-Brock's dispersed control, DCI — and Clean DDD is
centralized sequencing over delegated computation; the presenter port descends from tell-don't-ask, CQS and the
London school's outcome-named listener roles, relocating the notifier from the domain object to the interaction;
return values stay in the functional core, tell-don't-ask governs the boundary.*)

**Express outcomes by presenting, not always by throwing.** A dangling exit target is
handled by **branch-and-present** — a checkpoint collects the unresolved targets and calls a
dedicated presenter method — rather than minting a thrown domain-error type. It is lighter,
and the inter-aggregate rule still yields a domain *outcome*. A genuine infrastructure
failure rides the catch-all `presentError`; carve out a specific presenter method only when a
real need appears.

**A presenter port is mandated even with no human audience.** `[thread #2]` The system-actor
seeding has no console to talk to, yet the methodology still requires a presenter port — so
its implementation *logs* (to file; see §7). The eventual player "welcome" is a *separate*
interaction with its *own* presentation port, which keeps output-port granularity honest
rather than overloading one port with two audiences.

**A use case never mints-and-throws to its own catch-all.** `[thread #4]` An anticipated absence — an
`Optional` the flow checks (a missing world-singleton, a dangling reference) — is a *presented outcome*:
branch, call a dedicated `present*`, and `return`. It is **never** `orElseThrow(() -> new <JdkException>())`
routed to the outermost `catch (Exception) → presentError`. That shortcut conflates three doctrinally-separate
things: it expresses an *anticipated* outcome by *throwing* (against this section's "express outcomes by
presenting"); it injects a *raw JDK technical exception* into the core — the very thing the named
`InvalidDomainObjectError` moved away from (§2) and the wrapping discipline forbids (only adapters mint
port-error types, by wrapping their framework's faults — §3/§5); and it launders a known condition through the
*humble catch-all* (`ErrorHandlingPresenterOutputPort.presentError`) reserved for the unforeseen and for
already-wrapped port faults propagating from below. It also quietly erodes **unidirectional flow**: a
self-thrown exception is one narrowed `catch` (or one moved line) away from escaping to the controller,
whereas branch-and-present *structurally cannot* leak. The discriminator for every `Optional`/absence in a use
case: classify it as **outcome** (present + return) or **fault-from-below** (a *named, wrapped* port error an
adapter already threw, which simply propagates to `presentError`) — there is no third "mint a raw exception
and catch it myself" category. The surfacing case: `AskForTime`/`SuspendGame` first reached for
`findClock().orElseThrow(IllegalStateException::new)`, defended by a *post-hoc* comment ("an integrity fault,
not a presented outcome") — the rationalization-after-the-shortcut was the tell — and was corrected to
`presenter.presentGameNotInitialized(); return;`. **Code smell to grep:** a bare `throw new
IllegalStateException/IllegalArgumentException(...)` or `orElseThrow(() -> new <jdk-exception>)` inside a
`core/usecase` class — a mechanical lint that catches this without depending on reviewer vigilance. (Promotion
candidate for `clean-ddd-core` — logged as `[active]` in the methodology log, not yet promoted.)

**"Is the game initialized?" is not one outcome — readiness decomposes into per-aggregate clusters.**
`[thread #2]` When the clock-readiness check arrived, the tempting generalization was a single
`presentGameNotInitialized()` that every play use case calls through one shared gate. That is a **false
superset**: a use case only ever checks the precondition on *the state it actually reads* (the `orient`
prologue checks player + current scene because `look`/`move` read those; `now`/`bye` check the clock because
they read that), and *no interaction reads the whole world*, so none can honestly evaluate "is the game
initialized." A single gate would also collapse distinctions `orient` deliberately keeps (player-not-found ≠
dangling-current-scene). So readiness lives as **sibling outcome clusters keyed to shared sub-state** —
`OrientPlayerPresenterOutputPort` for player+scene (the `orient` subcase's own port), and
`presentGameNotInitialized` for the clock. The clock outcome was first factored as a small
`ClockReadinessPresenterOutputPort` the three clock ports extended; under the flat-port rule (below) that
interface is **deleted** and each clock use case's port *declares* `presentGameNotInitialized` itself — the
`inventory` precedent (per-port declaration, only the rendering shared). No artifact ever held a
readiness-typed reference — unlike the orient port, which the subcase holds and presents through — so the
interface was pure vocabulary dedup, and its extends-chain the driftable second encoding the flat rule
retires. No common `GameReadinessPresenterOutputPort`
super-interface is hoisted above the clusters: they share no *method* (player-not-found is not clock-not-ready),
so a super would be an empty marker or force the collapse just rejected — it waits for a cluster that
genuinely shares an owner (emergence). And the *check logic* is not subcased: at one line per use case it
stays inline (the `orient` subcase earned itself with a multi-step prologue and 2+ consumers; a one-line clock
load does not). This sharpens thread #2: **output-port granularity tracks *(audience × distinguishable
outcomes)*** — shared outcomes stay keyed to shared sub-state but are declared per consumer port, never a
false superset and never a grab-bag god-presenter. The same cut explains why the **producer** and **consumer** sides of the
same invariants stay on separate ports: `InitializeGame` reports authoring/consistency failures (a dangling
exit target, an unknown starting scene) to an **operator/log** audience at *build* time, while the play use
cases report readiness gaps to a **player** audience at *play* time — same invariant guarded twice, two
audiences, two homes; merging them would be the same overload the system-seeder's logging presenter was kept
apart to avoid (above). (Promotion candidate — logged as `[active]` in the methodology log, folded into the
flat-presenter-ports entry, not yet promoted.)

**The `select` subcase — sharing the *disambiguation* dialogue, orthogonally to `orient`.** `[thread #4]`
`take`/`drop` will disambiguate a target exactly as `examine` does, so the dialogue is factored into the
project's *second* subcase — and the factoring sharpened what a subcase *is*. A first cut handed the subcase
its candidates as a `List<Item>` value and let the parent fetch them; that was **rejected**. A subcase is not
a pure function over inputs the parent prepared — it is the **owner of a reusable scenario slice and its
outcomes**, exactly as `orient` owns the whole "where does the player stand" slice (holding and calling its
own ports, not handing back a half-resolved result). "Resolve which thing the player means among the available
candidates" *includes deciding what those candidates are*, so the select subcase **holds the item port and
provisions its own candidates**; the parent passes only the coordinate and drops its own item dependency
(`examine` no longer touches persistence at all). Pushing the fetch up to the parent would fragment the shared
slice and re-duplicate it across `examine`/`take` — the very thing extraction removes. (It also tightened the
gate: provisioning *inside* the subcase lets the ordinal check run *before* any read, so a bad pick costs no
fetch — a small improvement over the parent-fetches sketch.)

**`select` ⟂ `orient` — composition, not the inheritance chain.** `[thread #2]` `[thread #4]` Disambiguating
*which* (intent) is orthogonal to locating *where* (geospatial): a card to play, a spell to cast, a combat
maneuver to choose involve no orientation. So `select` does **not** telescope `orient`, and
`SelectTargetPresenterOutputPort` does **not** extend `OrientPlayerPresenterOutputPort` — the parent composes
the two subcases *sequentially*, and one concrete presenter implements three **flat, narrow** ports (orient /
select / parent-outcome), bound per role by the composition root, with the parent use case's presenter field
typed to *only its own* outcome. This is the §6 composition-over-inheritance stance carried to the port layer:
a `Select extends Orient` chain would assert a false is-a (select is-not-a orient); flat composition asserts
none. The disambiguation outcomes (`presentNoSuchTarget`, the ambiguity menu, `presentItemNoLongerHere`, the
two selection-gate misses) moved *off* `examine`'s port *onto* the select port; `examine` keeps only its
terminal `presentItemDescription`. (Promotion candidate — logged as `[active]` in the methodology log, folded into
the flat-presenter-ports entry, not yet promoted: *a shared sub-dialogue
orthogonal to the shared prologue is composed beside it, not nested under it; presenter ports compose as flat
narrow interfaces on one concrete presenter, never an inheritance chain that asserts a false is-a.*)

**Flat presenter ports everywhere — the extension mechanism is retired (#81).** `[thread #2]` `[thread #4]`
The select finding above generalized, and the two styles that briefly coexisted (the pre-select
`Look/Move → CurrentScene → OrientPlayer` and clock `→ ClockReadiness` extends-chains vs the flat implements
of `examine`/`take`/`drop`/`hit`/`playBlackjack`) collapsed to one rule: **a presenter port declares exactly
the outcomes its owning artifact presents and extends nothing — except `ErrorHandlingPresenterOutputPort`
when the owner holds an outermost catch. Subcase ports extend nothing at all.** Two arguments decided it, and
neither is "inheritance is bad." First, **ownership as structure, not discipline**: the extension chain types
the port to the *interaction* — `move`'s presenter field could statically call `presentPlayerNotFound`, an
outcome only the `orient` subcase may present — while flat ports type each field to the *presenting artifact*,
so the compiler enforces the very outcome-ownership the guarded-prologue contract prescribes. This is §2's
"remove the affordance, don't forbid the misuse," applied to presenter ports. Second, **one encoding of
composition**: which subcases a use case composes is already declared by its fields; the extends-chain was a
second, silently-driftable copy of that fact (drop the subcase, the port still demands its methods). Under the
flat rule the concrete presenter's implements-clause mirrors the use case's subcase fields 1:1 — the same
composition stated once per hexagon side, and the composition root's per-role constructor parameters
type-check that the one presenter instance covers the union. The retirement cost *zero* implementation:
interface extension never shared method bodies, so the per-presenter delegation methods (the visible
"duplication") exist identically under both styles — the price of subcase reuse with terminal presentation,
already paid. Three consequences landed together. (a) `CurrentScenePresenterOutputPort` deleted with
grammar-honest replacements — `look.presentScene` vs `move.presentSceneEntered` — because a port method whose
javadoc must gloss per caller ("the current scene for look, the scene entered for move") is two stripes under
one signature; anticipated divergence (an entry line, an abbreviated re-description) now lands in a presenter
body with no port surgery, and `look`'s port stops being an empty marker. (b) The clock trio declares
`presentGameNotInitialized` per port; `ClockReadinessPresenterOutputPort` deleted (the `inventory` precedent).
(c) `OrientPlayerPresenterOutputPort` dropped its `ErrorHandling` base — the subcase never presents the
catch-all (faults propagate to the parent's outermost checkpoint), so the base handed it an affordance outside
its surface; `SelectTargetPresenterOutputPort` already extended nothing. The `ErrorHandling` exception to
"extends nothing" is principled, not residual: `presentError` *is* the use case's own outcome (its outermost
catch), so extending the base is still declaring-own-outcomes, merely via a shared spelling of the one
universal outcome. (Promotion candidate — logged as `[active]` in the methodology log, not yet promoted;
supersedes the methodology's `subcases.md` §Presenter port inheritance: *a presenter port declares exactly what its owner presents;
parent ports never extend subcase ports — the concrete presenter implements them flat, mirroring the use
case's composition; subcase ports extend nothing, not even the catch-all base.*)

**Values between procedures; suppliers only into the model — the direction the "can of worms" hides.**
`[thread #4]` The provisioning question first reached for a `Function<…, List<Item>>` handed into the subcase —
a category error worth recording. §10's dependency rejection passes `Supplier`s to the **model** (the
functional core, e.g. `SpawnRule.rollPlacements`), never between use cases. A subcase is a **procedure** read
as a Jacobson requirements spec; passing it a function inverts control and hides a chunk of the procedure
behind a lambda, defeating the down-the-stripes readability the methodology exists to protect. The codebase
already obeyed the rule without naming it (`examine` hands the offered tokens in as a **value**; only the model
gets suppliers), so the discipline is: **values flow between procedures; functions terminate *into* the
model.** With provisioning owned by the subcase the question is moot anyway — the subcase fetches, the parent
passes a value coordinate. (Promotion candidate, flagged not promoted: *within the procedural shell, compose
subcases with values and sequential calls; reserve function-passing for the shell→model boundary, and even
there prefer a value unless the model owns the cardinality.*)

**A plain `SceneId`, not a one-field request DTO — and why the asymmetry with `OrientPlayerResult` is
principled.** `[thread #2]` The select subcase needs one coordinate (the scene to read), so it crosses as a
**plain `SceneId`**, not a `SelectItemRequest` envelope. This is the methodology's own input-DTO rule applied
honestly: *a DTO earns its place by carrying structure — a composite or a collection — not by wrapping a
scalar that could be a plain parameter* (the same call that gave `look` a bare `playerId` and no `LookRequest`).
The non-symmetry with `orient`'s returned `OrientPlayerResult` is the *same rule* giving opposite verdicts:
`OrientPlayerResult` carries two things (player + scene) — a composite, earned; a one-`SceneId` request would
not be. Matching the `…Request`/`…Result` names for symmetry's sake would violate the rule.

**The Template-Method base, realized at provisioner #2 — and the coordinate fork it settled.** `[thread #1]`
`[thread #4]` This section first kept one concrete `SelectSceneItemSubcase` with a private
`provisionCandidates` — *not* an abstract base with a single subclass — because the **abstract base and its
generic context type are the same deferred decision**: a request abstraction "to work generically" cannot be
designed over one provisioner without guessing (fat DTO? sealed hierarchy? generic parameter?); two real
context shapes make the right one obvious. `drop` brought the second provisioner (the player's keeping, keyed
on a `PlayerId`) and cashed the prediction exactly: the whole dialogue skeleton — the match and 0/1/N branch,
the offer gates, the token reconstitution, the live re-confirm — moved onto `AbstractSelectTargetSubcase`
(`final` template methods) with `provisionCandidates` as the single `protected abstract` hook, a one-level
**Template Method** whose concretes are genuine is-a target-selectors — the *legitimate* face of inheritance
that the composition-over-inheritance heuristic guards the flip side of (it forbids stealing implementation
through a base you are not a kind of; it does not forbid a true taxonomic specialization varying one hook
bound at wiring time). And the two real shapes (`SceneId`, `PlayerId` — both single id VOs) did make the
right context abstraction obvious: a **generic coordinate**, `SelectTargetSubcaseInputPort<C>` (issue #55,
decision #6). The reasoning: "designate which thing the player means among the candidates" is *one* Cockburn
goal regardless of candidate provenance — provenance is a parameter of the goal, not a different goal — so
the port stays **one interface**, generic where provenance parameterizes it. Each parent supplies exactly its
coordinate, so there is no dead parameter (the ISP objection that killed the uniform-`OrientPlayerResult`
alternative), and `select` stays ⟂ `orient` (the bearings alternative would have coupled select's port to
orient's result type and pre-committed every selection to being *grounded* — which also resolves the residual
tension this section had named: a future non-grounded selection simply binds its own `C`). Deliberately *not*
generalized at that point: the candidate type stayed `Item` (no `<C, T>`) until a non-item selection actually
existed — the same one-instance discipline, one level up (since cashed at the second candidate *kind*; next
paragraph). The extraction also produced a small port-vocabulary rule: the
shared outcome `presentItemNoLongerHere` was renamed **provenance-neutral**
(`presentItemNoLongerAvailable`), because the *outcome* belongs to the subcase while the *English* belongs to
each presenter — the ground consumers render "no longer here", drop renders "no longer carrying" — so the
port method never lies for half its consumers. (Promotion candidate, flagged not promoted:
*composition-over-inheritance is not absolute — a one-level Template Method varying a single hook, over
genuine is-a subtypes bound at wiring time, is legitimate; defer both the base and its generic input until
the second concrete makes the generalization visible; when a shared skeleton's outcome reads differently per
concrete, name it provenance-neutrally on the port and leave the phrasing to the presenters.*)

**Two designations, one dialogue — a second fragment is a filter on the coordinate, not a second menu.**
`[thread #1]` `[thread #4]` `take ring from corpse` (#107) is the first command naming two targets, and the
reflex reading is a two-level designation: resolve the container 0/1/N, then the item inside it. That shape
was rejected on three independent grounds. *Structurally*, both levels would present through
`SelectTargetPresenterOutputPort<Item>`, and one presenter class can implement a generic interface only once —
it could not tell "ambiguous container" from "ambiguous content", nor arm different kinds; the flat-port rule
turned a design smell into a compile-time wall. *Statefully*, an armed item menu would have to remember which
container it was scoped to, so `SelectionAffordance` would grow a scope token — a second currency in a buffer
whose whole virtue is holding one. *For the player*, a container menu asks the wrong question: corpses
accumulate, so two identical "corpse of a hooded wanderer" lines are the realistic ambiguous case, and
choosing between them (possibly the empty one) is not something the player wants to do — they want the ring.
So the container fragment is read as **where to look**: the use case filters the scene's ground containers
inline (one outcome of its own, `presentNoSuchContainer`), hands the surviving *set* to `select` as its
coordinate, and the skeleton matches the item over the union of their contents. The coordinate generic absorbed
this without a change — `C = List<ItemId>` is as legitimate a "where the candidates come from" as a `SceneId` —
which is the `<C>` decision paying a third time. The resume carries no fragment at all: the remembered token
*identifies* the item, so the live re-check is only **reachability** ("does it still lie inside a container on
the ground here?"), re-provisioned over every ground container. That is slightly broader than what was offered
and exactly as honest — the token, not the scope, is the designation. The same collision also settled the
packaging: `TakeFrom` is its own use case rather than two more interactions on `Take`, although the goal's
destination and write tail are the same — a shared presenter would need two differently-worded implementations
of one select port. The duplicated twelve-line tail is the accepted price; sharing it properly means a terminal
subcase with an injected success stripe, deferred to a third consumer. One small wiring precondition appeared:
naming the container in the success needs the container the resolved item lies in, found among the searched
set — a miss can only mean a select subcase bound to another provenance, so it throws to the catch-all like
the skeleton's own empty-offer guard, not a presented outcome. (Promotion candidate, flagged not promoted:
*when a command designates two things, ask whether the second is a choice or a scope; a scope narrows the
select coordinate and needs no dialogue of its own — and a menu pick re-validates reachability of the
remembered identity, never the fragment that produced the offer.*)

**The `<C, T>` cashing at the second candidate *kind* — `Designatable`, and where the token's shape gate had
to move.** `[thread #1]` `[thread #4]` Combat targets (`hit <npc>`, #66) are the second candidate kind, and the
deferral above was cashed as its own behavior-preserving refactor PR (#67) *before* the `hit` vertical, so the
first non-item consumer ships with full disambiguation rather than an interim hardcoded single-match path.
Three decisions fixed the shape. **(1) The candidate capability is a model-level interface,
`Designatable`** (`core/model/designation/` — the neutral-package precedent of `SpawnRule`→`spawn/`): the
skeleton asks each candidate exactly two Tell-Don't-Ask facts — `matches(fragment)` (designation by
description) and `hasIdToken(token)` (re-confirmation by remembered identity, a *pure comparison* against the
id flatten). It cannot live in `usecase/select/` — the model never depends on the use-case layer — and the
input port bounds its `T` with it, while the presenter port's `<T>` stays deliberately *unbounded* (it demands
nothing of `T`; don't require what you don't use). **(2) The token's *shape* gate became the base's second
hook.** The old base reconstituted `new ItemId(token)` eagerly — malformed remembered token = internal fault,
gated *before* any read. A type-blind skeleton cannot reconstitute, and folding the gate into per-candidate
`hasIdToken` would silently downgrade the empty-candidates+malformed-token corner to a presented "no longer
available" — mislabeling a programming error as a player outcome, the very invariant the empty-offer
precondition defends. Java cannot dispatch statically over `T`, so the gate lands as an eager
`requireWellFormedToken(token)` hook beside `provisionCandidates`: the concrete is the site that binds `T`, so
declaring `T`'s token shape there is not mis-homed, and "single point of variation" honestly becomes *two
type-bound facts — provenance and token shape*. **(3) The shared gone-outcome was renamed one axis further,
`presentItemNoLongerAvailable(ItemId)` → `presentTargetNoLongerAvailable(String idToken)`** — the #55
provenance-neutral rename rule applied to the *candidate type* (the outcome is the subcase's, the English each
presenter's), now carrying the raw token because that is all the type-blind skeleton holds on that branch.
The terminal side needed **zero changes** — `AffordanceContext`, `SelectCommand`, the conversation dispatcher
already traded in raw string tokens, the "primitives inward" decision (§4 above) paying off in full.
(Promotion candidate, flagged not promoted: *when a Template-Method base generalizes over a type parameter,
each fact the skeleton used to know statically becomes either a capability interface method (asked of an
instance) or an additional hook (needed before instances exist); an eager validity gate that must fire before
provisioning is necessarily a hook, and its natural home is the concrete that binds the type.*)

**A candidate need not be an aggregate: the pile is what the player designates (#124).** `[thread #1]`
`[thread #4]` Before countable items, `take coin` over three coins presented a menu of three identical lines,
an ambiguity the player could not resolve by meaning anything. The fix was not in the dialogue but in its
candidate type: the three item select concretes bind `T = ItemPile`, so one countable kind is one candidate and
the skeleton's 0/1/N branch sees a single match. The `<C, T>` generalization paid a fourth time with no change
to the skeleton, the terminal or the select presenter port's shape, only its binding. Three points follow.
*The parent receives a group and hands over one*: take, drop and take-from call `pick(1)`, examine describes
`representative()`, and each keeps its own `Item`-typed outcomes, because what is taken or dropped is still one
aggregate. *The remembered token names the kind*, `kind:<handle>`, so a menu pick re-validates fungibly: any coin
of the kind still lying here answers for the pile, which is exactly the meaning of a countable kind. A pile of
one non-countable item keeps the item id as its token, so plain menus read as before. *The token needs a
discriminator*, because an authored handle (`itm3`) is itself a well-formed `ItemId`: without the `kind:`
prefix the shape gate could not tell a kind token from an item token, and the two would collide on the very
handle that names the kind. (Promotion candidate, flagged not promoted: *the select candidate is what the player
can mean, not necessarily an aggregate; a derived group can be the candidate while the parent still writes
aggregates, and a token over a second identity space needs a discriminator whenever the two spaces can spell the
same string.*)

**`take` is the select subcase's first *writing* consumer — orchestration + a write tail, and no construction
checkpoint.** `[thread #4]` `take` is `examine`'s twin with a write: the *same* two interactions
(designate-by-description / designate-by-choice) over the *same* `orient`+`select` opening, converging on one
success (`presentItemTaken`), then the `move`-style write tail — mutate (`item.takenBy(player)`), one
`doInTransaction`, present after commit. Two things the implementation pinned. First, it **confirms the
select-subcase prediction above**: `take` shares the *scene-ground* provisioner `examine` already uses and adds
none, so it reuses `SelectSceneItemSubcase` unchanged and the `AbstractSelectTargetSubcase` base waited for
`drop` (the second *provisioner* — since realized, above). Second — and quietly instructive — `take` has **no value-object-construction
checkpoint at all**: `orient` hands it a valid `Player`, `select` a valid `Item`, and `takenBy` takes the
already-valid `PlayerId`; the lone literal in the interaction (the target fragment) is consumed *inside*
`select`. So the §2 construction gate, ubiquitous in `InitializeGame`, is simply **absent** here — a use case
whose every input is already a domain object needs no gate, and inventing one (re-wrapping an id "to be safe")
would be ceremony. The checkpoint count tracks where *literals* cross the boundary, not a fixed per-use-case
ritual.

**`hit` is the select subcase's first *combat* consumer — and the first contested write against a *live
actor*.** `[thread #4]` `[thread #3]` The candidate-type generalization (#67) predicted combat as the second
candidate *kind*; `hit` collects, binding the generic `select` to `<SceneId, Npc>` with `Npc implements
Designatable` and an NPC-in-scene provisioner (`SelectSceneNpcSubcase`). It is `examine`/`take`'s twin one
candidate-type over — the *same* `orient`+`select` opening, the two designation modalities, the
guarded-prologue reuse — and the terminal side needed **zero changes**: the conversation dispatcher,
`AffordanceContext`, and `SelectCommand` already trade in raw string tokens, so the "primitives inward" cut
(§4) paid off in full. The strike obeys the *synchronous-outcome* rule this project argued for at design time
(§4 converse boundary): `playerHitsTarget` rolls a `Dice.rollDie(10)` of damage *outside* the transaction,
mutates the NPC copy-on-write, and presents — miss-free (option A) — struck or slain *after commit*; no "combat
episode" event, because the outcome stripes are what the player needs to choose their next move. What is *new*
over `take` is the **contestant**: `take`'s race is against any actor who might grab the same ground item;
`hit`'s is against the wandering *ticker* — a system writer mutating the very same aggregate on its own clock,
the first place two writer *kinds* collide. Yet the close is identical machinery
(the lock-aware transaction → `presentNpcGotAway`), and that is the point: the transactional
idiom the item slice built for a contested *resource* carries over unchanged to a contested *actor*, so thread
#3's "who wins the write" stays answered by the optimistic version, never a lock held across the read. Like
`take`, there is no construction checkpoint — every input is already a domain object. (Promotion candidate —
logged as `[active]` in the methodology log, folded into the detector-lens entry, not yet promoted: *the
optimistic-version idiom for a contested resource generalizes without change to an
aggregate contested by a background system writer; the discriminator for a select-then-mutate is not "how many
actors" but "does a second writer touch this aggregate," and a live system writer is just the sharpest case.*)

**`put … into …` closes the inventory criss-cross — and the destination is a *singular*, so its ambiguity
refuses rather than arms.** `[thread #4]` The four inventory interactions now form a square over *where
selection reads* × *where the write lands*: `take` (scene → keeping), `drop` (keeping → ground), `take-from`
(containers → keeping), and `put-into` (keeping → container), which reuses `drop`'s keeping-sourced `select`
whole and `take-from`'s ground-container filter whole. The symmetry broke in exactly one place, instructively:
in `take-from` the container fragment is a *search scope* — several matching look-alikes are simply all
searched, because "which corpse holds the ring" is not a question the player can answer; in `put-into` the
container is a *destination* — it must be one thing, and "which chest" is a question the player can answer with
one more word. So several matches is a presented refusal ("name it more precisely"), not a second menu: a
disambiguation dialogue is earned by an answerable question, not by a cardinality. The write tail carries the
other lesson. The written rows are the player's own carried items — single-writer, so `drop`'s plain
transaction and its refusal to mint a got-away twin hold unmodified — but the destination is a **contested *read***:
another actor can lift the chest between resolving it and committing, and there is no row of the container's to
version-check (it owns no collection). The version guard therefore cannot see this race at all; the defense is a
**liveness re-check at the write boundary**, presented as its own outcome (`presentContainerGotAway`), not a
lock stripe: *version checks guard the rows you write; a by-reference destination needs a checkpoint instead.*
The stacking dividend (#124) needed nothing new — the source side is `select`'s kind-pile `pick(n)` verbatim
("put 3 gold into chest"), the destination side groups at read time through `pilesOf` in `examine`. Two smaller
transcriptions: the menu pick carries the player's *typed container fragment* — the `rememberTypedQuantity` echo
discipline extended to a designation's second half, so the destination re-resolves against live state by
fragment rather than minting an identity to remember (the fungibility is `take-from`'s: the chest that answers
to the name now is the destination); and the parser sheds the count's plural ending from the word *before* the
preposition, because in the counted two-fragment form it is the item being counted — `drop`'s whole-remainder
shape would have stripped it from the container instead. (Promotion candidate, flagged not promoted: *a
select-then-mutate whose destination is a by-reference coordinate splits its concurrency story in two —
version-checked writes for the rows it owns, a liveness checkpoint for the reference it reads; the single-writer
label belongs to the write set only.*)

## 5. Explicit transaction demarcation

**Principle.** Transactions are demarcated *explicitly* through a
`TransactionOperationsOutputPort`, never a blanket `@Transactional` over the interaction.
Validation and reads run **outside** the transaction; only persistence (and, later, event
dispatch) runs **inside** `doInTransaction`; presentation is the statement *after* the block,
so the actor is never told "success" before the commit actually happens. The port is a lean
three-method canon over plain `Runnable`/`Supplier` — plain, result-returning, and lock-aware
result-returning demarcation — with no after-commit or after-rollback hook at all.

**Departure from the reference (cargo-clean is the *legacy* shape).** Four deliberate
cuts: (1) no `*WithResult` after-commit/rollback variants — their `AtomicReference` is read
before the callback fills it, and presenter calls are `void` anyway; (2) no `rollback()`
method — failure is expressed by *throwing*, caught at the use case's single outermost
checkpoint, and an imperative `rollback()` would bypass that path; (3) no `CacheManager`
coupling — game-clean has no cache, so the `CacheInvalidationOnRollback` seam is introduced
only if/when one appears (YAGNI); (4) no `doAfterRollback` at all, and since #112 no
`doAfterCommit` either — see the fail-loud paragraph below, which retired them.

**The deferred hook had to fail loudly — and the port ended up keeping no hook at all.** `[thread #3]`
While presentations were still registered inside the block, `doAfterCommit` was implemented with Spring's
`TransactionSynchronization.afterCommit()`, **never** `afterCompletion(STATUS_COMMITTED)`. The two read as
interchangeable and are not: Spring runs `afterCompletion(int)` callbacks inside a `catch (Throwable)` that logs
at ERROR and carries on, so a presenter that throws there is a *log line* and nothing more while the caller sees
a normal return — the actor is told nothing at all. `afterCommit()` has no such catch: because
`TransactionTemplate` commits *outside* its own try block, the exception leaves `execute()` raw, misses the
adapter's deliberately narrow `TransactionException` catch and reaches the use case's outermost checkpoint. That
made the deferred-presentation guarantee **two-sided** — never "success" before the commit, *and* never
"success" when the deferred act itself failed — at a price: callbacks queued behind a throwing one are skipped,
so statement order inside a deferred block became load-bearing, and a throwing presenter could produce a
`presentError` after a partially rendered success.

The rule that came out of it generalizes: **the port offers no hook whose failure the machinery can swallow.**
Applied to `doAfterRollback` it **retired that method** (#99): Spring offers no `afterRollback()`, only the
swallowing `afterCompletion(STATUS_ROLLED_BACK)`, and every rollback-side presentation already happened from an
ordinary `catch` outside `doInTransaction`. #112 then retired `doAfterCommit` itself, by removing its consumers
rather than its failure mode: once every presentation is the statement after its block, statement order *is* the
after-commit order, a rollback skips what follows by throwing, and a throwing presenter reaches the outermost
`catch` like any other statement. Both two-sided guarantees hold with no hook involved — the best hook is no
hook.

**Why the hazard had survived an otherwise well-tested adapter — the double matters.** The unit tests drove a
real `TransactionTemplate` over a **mocked** `PlatformTransactionManager`, which never initializes
`TransactionSynchronizationManager` and so **never fires synchronizations at all**: every after-commit assertion
was vacuous, and swapping the two hook forms changed nothing. The fix was a minimal *real*
`AbstractPlatformTransactionManager` with no-op resources (it survives in the adapter test, where the
outermost-block refusal needs a transaction that is actually active). The general lesson, worth carrying:
**a swallowing hook makes its own tests pass**, because test doubles usually run deferred callbacks inline and so
assert semantics production does not have. When double and production diverge, production is the side that is
wrong.

**A domain contract bent to fit the transaction mechanism — knowingly.** Spring's
`TransactionTemplate` callback cannot throw checked exceptions and rolls back only on
*unchecked* ones, so a checked persistence failure would let a half-built world **commit**.
The persistence error was therefore switched from checked to `extends RuntimeException`.
This reverses an earlier "checked on purpose" convention; the alternative (keep it checked,
bridge via `setRollbackOnly()` + wrap/unwrap in the adapter) was rejected as ceremony that
lets transaction convenience quietly reverse a domain contract. Unchecked also lets
persistence actions compose as plain `Runnable`/`Supplier` inside the port.

**The transaction port has its own failure currency — wrapped *narrowly*, the inverse of persistence.**
`[thread #3]` Like the persistence and seed ports, the transaction port translates its framework's exceptions
into a port type: a fault in *demarcation* — begin with no connection, a failed commit, an unexpected rollback
— surfaces from Spring as a `TransactionException` and is wrapped into the port's own
`TransactionOperationsError`, so no use case ever catches a raw `org.springframework.transaction.*` type. (A
distinct type, not a reused `PersistenceOperationsError`: failing to *demarcate* a transaction is the
transaction port's concern, not the persistence port's, and each driven port owning its boundary type is the
§3 symmetry.) The subtlety that sets it apart from persistence: the adapter catches `TransactionException`
**specifically, never `Exception`** — because the action running *inside* the transaction already throws a
port type (`PersistenceOperationsError`), so a broad catch would both *double-wrap* it and swallow the very
runtime exception that triggers Spring's rollback. This is the **exact inverse** of the persistence read
adapter, which catches *broadly enough* to also wrap a reconstitution `InvalidDomainObjectError` (§2): a
persistence adapter can widen its catch because nothing it calls is pre-translated, while the transaction
adapter must narrow its catch *because its callee is*. Two driven ports, opposite catch widths, one
principle — **wrap your own framework's faults, never your callee's already-wrapped ones**. (Promotion
candidate, flagged: *catch width is set by whether the callee is already translated*.)

**The one read that belongs *inside* the transaction.** `[thread #3]` The seed-if-empty
`worldIsEmpty()` guard sits inside the same transaction as the writes, not outside with the
other reads — because it is a **read-then-write guard**, not a load. Keeping the emptiness
decision and its effect atomic is what stops two concurrent constructions from both deciding
"empty" and double-seeding. A first, small data point for how demarcation will have to
reason about concurrency.

**The symmetric data point: a pure read takes *no* transaction at all.** `Look` reads through
the persistence ports and presents, with no write — so it opens no `doInTransaction`.
"Reads run outside the transaction" taken to its limit: when an interaction is *only* reads, the
transaction port is not a collaborator it touches at all (its unit test has no tx port to stub).
The present-after-the-block rule exists to avoid reporting success before durability; with
nothing to commit, presentation is simply immediate.

**A consumer-less port built ahead of its use case — justified.** The transaction port was
built before its first consumer, which inverts the usual inside-out order. Acceptable here
because it is *stable cross-project infrastructure*, not an emergent domain artifact; the
emergence discipline (§2) applies to the model, not to plumbing the methodology already
considers settled.

**Insert-vs-update for assigned ids — upsert now, `@Version` deferred.** `[thread #3]` `move` is
the first interaction to *update* an existing aggregate, which exposed a Spring Data JDBC quirk: with
assigned, never-null ids, `save` cannot distinguish a new row from an existing one (it always issues
an update), which is why the player adapter had used an explicit `insert`. The adapter now decides
explicitly — `existsById` ? `update` : `insert` — behind a persistence-ignorant `savePlayer`
("persist this player," not "insert"). The framework's other answer, an `@Version` field, was weighed
and **deferred**: its only unique payoff is optimistic locking, and single-session play has no
contended player aggregate yet. Adopting it now would either keep the version on the DB entity (no
real locking, plus a wasted read to learn the current version) or bleed a non-domain field into the
always-valid `Player` (against §2's minimalism). So `@Version` is held *as material for the
concurrency thread*: when a genuinely contended aggregate arrives, the live question becomes precisely
whether optimistic locking can stay on the persistence entity or must surface in the model — a
sharper lesson than anything a speculative version column would teach today.

**Atomicity is not isolation — the transaction boundary is not, by itself, the concurrency mechanism.** `[thread #3]`
The dawn/dusk watermark forced a sharpening of this section's earlier "keeping the read-then-write decision
atomic stops two concurrent X" framing, which quietly overclaims. A transaction gives **atomic rollback**; it
does **not**, at the default READ COMMITTED, serialize a read-then-write against a concurrent one. Two
observers can both `SELECT` the watermark, both see it pending, both `UPDATE` — the row lock serializes the
*writes* but the loser never *re-decides*, so it overwrites and both announce. The boundary alone has no teeth
here. The honest model is a **detector lens**: *a transaction provides atomic rollback when a **detector**
fires — a unique constraint, an optimistic version, or a `SELECT … FOR UPDATE` lock — and provides no
isolation without one.* Audit game-clean's three init guards through it: **seed-if-empty** is safe because the
**primary key** is the detector (the second insert of the singleton clock/log row duplicate-keys and rolls
back); **spawn-if-none** has *no* detector (distinct generated item ids), so concurrent inits would
double-spawn — latent only because init has one actor; **the watermark update** had no detector, so the
read-then-write "guard" narrowed the race window but never closed it. The boundary is still the use case's to
*demarcate* (that part is fully Clean-and-DDD-consistent — demarcation is an application concern in both); what
the boundary cannot supply is *conflict detection*, which is the **aggregate's** concern (the aggregate is the
DDD consistency-and-concurrency boundary). The two compose as layers; they were never substitutes.

**`DayPhaseLog` is the first aggregate *updated* under a guard — so it earns the canonical `@Version`, and
adopting it *removes* code.** `[thread #3]` This un-defers the `@Version` parked above, for the aggregate where
it finally fits. `DayPhaseLog` is updated (not inserted) under a dedup guard, so it is exactly where the
no-detector gap bites — and optimistic locking is the canonical detector. The striking part is that adopting it
**simplified two layers** rather than adding ceremony: with a `@Version` on the entity, `repository.save`
decides insert-vs-update from the version itself, so the adapter dropped the hand-rolled `existsById ? update :
insert` *and* its `JdbcAggregateTemplate`; and because the version is read with the aggregate and checked on
write, the use case dropped its inside-transaction re-read entirely — *read once outside, carry the version,
save version-checked*. The loser's stale write surfaces as `OptimisticLockingFailureException`, wrapped by the
adapter into a port-level `OptimisticLockingError`, which the use case catches and maps onto the outcome it
*already had* — `presentNothingToAnnounce` ("someone announced first; my goal is already met"). So the real
detector slotted into the exact shape the proxy had sketched, and the use case needed no new outcome.

**The version is carried *all the way to the model* — a deliberate §2 departure, and the layering it demonstrates.**
The §2-minimal instinct is to keep a concurrency column on the entity only. We chose the opposite here, knowingly:
the `version` rides on the always-valid `DayPhaseLog`, set by persistence on read and checked on write, *opaque*
to the domain (it carries but never interprets it) and **excluded from value equality** (two logs with the same
watermark are the same domain value). This is what makes the Clean-vs-DDD composition concrete and visible: the
**aggregate owns the version** (DDD's concurrency token, on the model), the **adapter owns wrapping the
framework's failure** into the port's own currency (a *sibling* of `PersistenceOperationsError`, not a subtype —
a concurrent loss is an expected outcome, not a fault), and the **use case owns demarcation and the reaction**
(catch the port error, present the domain outcome). For a singleton whose entire purpose is this one guarded
watermark, surfacing the token end-to-end teaches the mechanism better than hiding it; the §2 cost (a non-domain
field on the model) is paid with eyes open and bounded by the equality exclusion.

**The honest caveat: this is adopted slightly ahead of real contention — a chosen showcase deviation from
emergence.** There is still exactly *one* ticker thread (§8), so no two `AnnounceTimeOfDay` runs are actually
concurrent; the race the version guards against cannot occur today. Strict emergence (§2) would defer the
version until a second writer exists. We took it now because (a) it is the natural *teaching* site for the
detector lesson, and (b) — decisively — it **reduced** code rather than speculatively adding it, so it is not
the usual "speculative complexity" emergence warns against. This is the inverse of why `@Version` stays
deferred for `Player`: there it would add a wasted version-read or bleed a field into the model for *no*
simplification and no current contention. And it leaves a clean contrast in the codebase: the version-less
`GameClock` keeps its explicit `JdbcAggregateTemplate` insert/update; the versioned `DayPhaseLog` uses
`repository.save`. (Promotion candidate — logged as `[active]` in the methodology log, not yet promoted:
*atomicity ≠ isolation; a transaction needs a
detector — unique constraint, version, or row lock — and optimistic `@Version` on the aggregate is the
canonical one, demarcated by the use case and reacted to as an outcome*.)

**The lock-catch generalized into `doInTransaction(action, onLockDetected)` — and the neutral `concurrency`
package it forced.** `[thread #3]` (The handler form recorded here was superseded by a loss *value* — next
paragraph group, #112 — but the reasoning that put the reaction in the port, and the package it forced, stand.)
The reaction to a lost optimistic-lock race began as an explicit
`catch (OptimisticLockingError)` in the use case. The question was whether to lift it into
`TransactionOperationsOutputPort` as an idiom beside `doAfterCommit`. The first answer was *no*, on an
asymmetry worth recording because it is the right test for *which* reactions deserve machinery: `doAfterCommit`
earns its callback for a **correctness property the use case cannot satisfy itself** (never report success
before durability — commit is an unobservable lifecycle event, so the machinery *must* own it and forgetting it
is a silent bug), whereas a lock loss is **plain handling of an exception that already propagates**, so the
`catch` is the natural idiom and forgetting it falls *safely* through to `presentError`.

What overturned the *no* were three points, the decisive one structural. **(a) In addition, not a
replacement.** The idiom is opt-in: the signature stays two `Runnable`s (no error type in the contract), and
with a `null` handler — or via every other overload — `OptimisticLockingError` still propagates to the
outermost checkpoint. "Failure is expressed by throwing" is *preserved as the default*; the handler is sugar
over the rollback exactly as `doAfterCommit` is sugar over the commit, not a `rollback()`-style bypass. **(b)
The distinguish argument inverts the "hides control flow" objection.** A single outermost `catch` cannot tell
*which* of several `doInTransaction` blocks in one interaction lost its race; a per-block handler co-locates the
reaction with the very write that can lose — *more* visible at the point of failure, not less. (Today's
single-write announce does not yet need this, so it is adopted slightly ahead of contention — like the version
itself — against the combat future that will put several contended writes in one interaction.) **(c) The
interpretation stays with the use case.** The reaction `Runnable` is supplied *by* the use case
(`presenter::presentNothingToAnnounce`); only the catch *mechanics* move into the adapter.

The remaining objection — **wrong-port coupling** — refused to be waved away, and produced the real finding.
Having the *transaction* adapter catch a *persistence*-port error type is a genuine smell (the methodology
keeps `TransactionOperationsError` and `PersistenceOperationsError` deliberately distinct). Asking what a
concurrent-modification conflict *is* gives a three-owner split: the **aggregate** owns the *concept* (it
carries the `version`), **persistence** *detects* it (the store enforces the check, so the persistence adapter
— owning that framework call — raises it), and the **transaction** *rolls back* on it. It is **both** a
persistence and a transaction concern *by implementation* but **neither by concept** — a concurrency-control
signal. A type two boundaries both legitimately need but neither conceptually owns belongs on neutral ground,
so `OptimisticLockingError` moved to its own `core.port.concurrency` package that both adapters depend on
symmetrically — **raiser is not owner**. The smell was never the dependency *direction* (infra → core is fine);
it was a *misplaced type*, and it surfaced only when the reaction moved *into an adapter* — a use case may
freely know every port's vocabulary (orchestrating them is its job), but one adapter knowing a *sibling* port's
currency is the tighter coupling worth dissolving. (Promotion candidate, flagged not promoted: *when two
adapters both react to a boundary type that neither conceptually owns, house it in a neutral package both
depend on — raiser ≠ owner*.)

Two findings the adoption pinned down. **(B) beat (A), and (A) is mechanically broken.** Of the two sketched
shapes — (A) register the handler *inside* the transaction body like `doAfterCommit`, (B) pass it as a second
argument — (A) cannot work: the throw from the failing `save` short-circuits the rest of the lambda, so an
in-body registration *after* the write never takes effect; the handler must be established *before* the body
runs, i.e. it must be a parameter. That (A) cannot mirror `doAfterCommit`'s in-body shape is the structural
proof the two hooks are not the same kind of thing — the first *no*'s asymmetry, now expressed as an API
constraint. **A presenting handler had to be the interaction's terminal act.** Unlike a propagating error
(which unwinds the whole interaction, *guaranteeing* exactly-once presentation), the handler *swallowed* the
loss and returned control to the caller, which continued past the call — so a handler that *presented* had to
sit on the interaction's last `doInTransaction`, the same discipline the old `doAfterCommit` registration
carried (§4, presentation is terminal). That was the cost the distinguish-benefit was paid against, and the
discipline #112 removed rather than policed (below). The
predicted **`ConcurrencyConflictError` parent** (a unique-constraint race, a serialization failure are sibling
detectors per the detector lens) is left unbuilt — deferred by emergence until a second detector needs a home;
the `concurrency` package is its eventual address. The one behaviour still *not* generalized is a **retry**
policy (re-read, recompute, re-save) — intricate and footgun-prone (unbounded retry, re-presentation) — which
`AnnounceTimeOfDay` deliberately forgoes (the loser's goal is already met), so it too waits for a contended
aggregate that wants it.

**The handler became a value — and the last presentation left the transaction block.** `[thread #3]` (#112) The
preferred shape of a writing interaction is *loads and asserts → one transaction → one presentation as the
statement after it*: statement order is the after-commit order, and no hook is involved. The lock-aware block
was the one place that could not adopt it, for the reason recorded just above — a *presenting* handler swallows
the loss and returns control past the call, so a success written after the block would present a second time
and had to stay registered inside it. The result-returning overload
`doInTransactionWithResult(action, onLockDetected)` does not manage that exception, it dissolves it: the block
holds the write set and returns what it settled, and both stripes are presented after it. Nothing in the block
presents, so there is no swallow-and-continue hazard left for a terminal-act discipline to police.

The loss side is a **value, not a handler**, and the argument is about the handler's information set. The
adapter's catch sits around the template, which has already rolled back and rethrown — so a handler would run
in exactly the state the statement after the call runs in: same thread, no transaction, same locals. It can
draw on three sources. Locals resolved before the block: the code after the block sees the same ones. A fresh
read (to name the winner, say): it returns the same thing a moment later, neither place having isolation. And
the fact *that* the race was lost: one bit, which is precisely what the returned value carries. So nothing is
learnable in a handler that is not learnable after the block, and a lambda there is pure affordance — for a
presentation, a subcase call, a nested transaction. Passing a value removes the affordance rather than
forbidding the misuse; a re-read that names the winner goes in the conflict branch after the block. The earlier
finding that the reaction "must be a parameter" (shape (B) over (A)) still stands — the loss value *is* a
parameter, established before the body runs — but what had to be a parameter was never behaviour, only the
classification. The stated limit: the claim would break if the error carried *which* aggregate lost and one
block held several contested writes. No block does; deferred by emergence.

`T` is the **interaction's own outcome type, private to its use case** — never a shared generic bag of flags
and attributes. Three reasons. A bag is a product where a sum is meant (§2's sealed-over-nullable ruling):
nothing ties which attributes are populated to which fate occurred, and an `if … return; if … return;` tail
over two flags leaves a path that presents nothing. It is also the *shape* of the forbidden `Result<T, Error>`,
legitimate here only because it never crosses the input port — a private nested type makes that structural,
where a public one in `core` is a step from being returned by a helper. And the cost is small: at every
contested site so far the presentation's data is resolved *before* the block (reads and computation stay
outside the transaction), so the block contributes only "committed or lost" and `T` is a two-constant enum
branched by `if`/`else` — the `else` arm being the exactly-one-presentation guarantee, since Java does not check
a `switch` statement over a plain enum for exhaustiveness. A sealed type with value cases and a pattern
`switch`, which the compiler does check, is for three or more fates or a block that genuinely yields data.

Two things carry over unchanged in substance. **Scenario-indexing survives**: the loss value is still supplied
per block, so one detector still surfaces as differently named outcomes per write and per branch — what moved
to the end is the rendering, not the classification. And **the block must be outermost**, which was always true
of the handler form and is now executable: joined to an active transaction, a swallowed loss would hand back
the loss value while the enclosing transaction is already rollback-only, so the adapter refuses to run the
overload inside one — on every run, not only when the race is lost. The consequence worth naming is on the
hook side: once every site followed (`TakeFrom`, `FightNpc` ×3, `Wander`, `AnnounceTimeOfDay`, and the plain
blocks of `Move`, `Drop`, `SuspendGame`, `InitializeGame` — the last returning a private `SpawnReport` because
its presentation needs what the block decided to spawn), `doAfterCommit` had no structural consumer left in
this project (no presenting subcase owns a transaction), and it was deleted together with the deprecated
handler overload — the best hook is no hook. The test double follows the port: one stub per overload, mirroring
the adapter, serves the success, lost-race and error tests alike, where the hook form needed a
fire-after-commit variant kept apart from the error paths.

The shape is now pinned by an ArchUnit rule (`PresentationOutsideTransactionArchitectureTest`): in a class
holding the transaction port, no presenter-port call from a lambda body and no presenter method reference. Two
findings from writing it. **ArchUnit 1.4 does not import a lambda's synthetic `lambda$…` method as a code unit**
— it attributes the body's accesses to the enclosing method and flags them `isDeclaredInLambda()`, so a rule
keyed on `lambda$` names silently matches nothing (the fixture caught it); a method reference is a separate
access kind (`getMethodReferencesFromSelf`). And the bytecode does not link a lambda to the call it is passed
to, so the rule **over-approximates** — no lambda presents in a transaction collaborator, handed to the port or
not — which costs nothing today (no use case presents from any lambda) and is stated next to the rule, with the
other limit: a presenting private helper called from inside a block is not followed. The use cases' "a fault
inside the block presents only the error" tests cover that gap.

**`Item` is the first aggregate contended *by design* — so `@Version` finally meets the contention it was
parked for, and the lost race is a *new* outcome with a read-side twin.** `[thread #3]` The `@Version` deferred
for `Player` and adopted slightly-ahead-of-contention for `DayPhaseLog` lands, on `take`, at an aggregate that
is genuinely contended: a ground item is grabbable by *any* actor in the scene — unlike a player's own position
(single-writer) or, later, its own inventory (single-writer for `drop`). So `take` is the project's first
select-then-mutate where two actors can really race, and the detector lens says the read-then-confirm in
`select` is only **advisory** (it narrows the window); the `@Version` is what **closes** it. The instructive
part is that the same player-facing fact — "someone got there first" — now surfaces at **two layers**, kept as
**distinct outcomes** rather than collapsed: the **read-side** advisory (`select` re-provisions for a menu pick
and finds the item gone → `presentItemNoLongerHere`) and the **write-side** authoritative (the versioned
`saveItem` loses the commit race → the lock-aware block returns its loss value → a *new*
`presentItemGotAway`). They are reachable on
*different paths* — the single-match `take rusty` does no read-side re-check, so the write-side guard is its
only net — which is exactly why they are two methods a renderer happens to collapse to one line, not one method
(the "distinct outcomes get distinct present-methods" rule applied to a concurrency pair). And `take` *adds* an
outcome rather than reusing one (`DayPhaseLog` mapped its lock-loss onto the existing `presentNothingToAnnounce`;
`take`'s is genuinely new), confirming the lock-loss reaction is shaped by **what the interaction's goal makes
of losing**, not by the mechanism. One persistence detail the round-trip pinned: Spring Data JDBC **increments
the version on insert** (a fresh `Item` at version 0 is stored at 1 — proven by `DayPhaseLogRoundTripIT`'s
insert-then-update succeeding), so the `V6` backfill of pre-existing rows uses version **1**, the
"already-persisted" state, so a `take` of a legacy item is an *update*, not a duplicate-key insert. (Promotion
candidate — logged as `[active]` in the methodology log, folded into the detector-lens entry, not yet promoted:
*when one player-facing outcome has both an advisory read-side detection and an
authoritative write-side one, keep them distinct present-methods reachable on distinct paths — collapsing them
hides that the unique-match path has only the write-side net.*)

**`drop` is the deliberate counter-example — the plain overload, chosen and pinned.** `[thread #3]` The
`(action, onLockDetected)` idiom is opt-in (above: propagation is preserved as the default), and `drop` is the
first interaction to *exercise* that default deliberately: a held item is **single-writer** (only its holder's
own `drop` writes it), so there is no race to lose and a handler would be machinery for an unreachable
outcome. The versioned save still guards integrity; were a lock loss ever to fire it would be a wiring
surprise, and it *propagates* to the outermost `catch → presentError` like any fault. The codebase now carries
the contrast as a matched pair — contested aggregate → per-block loss value and a presented outcome (`take`);
single-writer aggregate → plain overload and propagation (`drop`) — mirroring the version-less `GameClock` /
versioned `DayPhaseLog` contrast one level up. And the decision is executable doctrine, not a comment: a
`DropUseCaseTest` pins that an `OptimisticLockingError` reaches `presentError` and never a player outcome, so
a future well-meaning "symmetry with take" refactor fails a test instead of silently minting a speculative
outcome. (Promotion candidate — logged as `[active]` in the methodology log, folded into the detector-lens
entry, not yet promoted: *adopt the lock-detected handler only where contention is
real; a single-writer aggregate keeps the propagating default, and a unit test pinning the propagation turns
the choice into doctrine.*)

**`take … from …` lands on the contested side — the discriminator is reach, not today's writer count.**
`[thread #3]` The tempting argument for the plain overload was "nothing else writes contained items". But
nothing else writes *ground* items today either; `take` got its handler because a ground item is a world
object any actor in the scene can reach, and `drop` stayed plain because only the holder reaches a held item.
Loot in a corpse on the ground is in the first category, so `TakeFrom` (#107) uses the lock-aware
transaction with its own `presentItemGotAway`, and a unit test pins that the
loss is that stripe and never `presentError` — the `drop` pin's mirror image. The *other* aggregate needs no
guard. Only the contained item's row is written and version-checked, so a portable container carried off
between resolution and the write goes undetected; but the end state is that of the serial order "taken out,
then carried off", so there is no anomaly to detect (the argument of the sale, next). This note first
recorded it as a gap; it is one only by the wall clock. The container must take part in the write when a
rule relates the two aggregates (capacity), the flagged trigger for reopening the container↔contents
boundary (§2).

**A precondition which is only read needs no detector: the sale and its vendor (#119).** `[thread #3]` Buy
checks that the vendor is here, alive and peaceful, and then writes coins and an item. Nothing of hers is
written, so nothing detects her walking off or being slain between the check and the commit. Nothing needs
to. The sale reads her and writes nothing that she or her writers read, so every interleaving ends in the
state of the serial order "sold, then she left". An anomaly needs a dependency in both directions (each
transaction reads what the other writes), and here there is one. A version touch on the vendor would detect
no anomaly, and it would make sales lose to the wander tick. The trigger is the first sale which writes
something of hers (a stock, a till): she is contested from then on, and the lock-aware block arrives with
that write. *Before guarding a precondition, ask whether any serial order explains the result.*

**Spending is deletion, so the coin is its own double-spend detector (#119).** `[thread #3]` The payment is a
version-checked delete of the coin rows. Two purchases racing over the same coins would both read them, and
the loser's delete would fail on the version. A balance field on `Player` would have needed a detector of
its own; coins as items brought theirs. The write set is single-writer by reach (only the holder reaches a
held item), so Buy uses the plain block, and a test pins that a lock loss reaches `presentError` as itself:
the `drop` pin again.

**Taking N is one block of N detectors, all or nothing (#124).** `[thread #3]` `take 3 coins` writes three
coin rows, each with its own version, inside the one lock-aware block. A race lost on any of them rolls back all
three, and the player is told the take got away, never that two of three arrived: a partial take would be an
outcome the player did not ask for and the shortfall rule refuses up front ("There are only 2 here", never
take-what-is-there). The block can return only one loss value, so the presented id is the pile's
representative, not necessarily the coin that lost — the stated one-loss-per-block limit, which no
consumer has needed to lift. `drop N` keeps the plain block: N single-writer saves are as unreachable a race as
one, and the propagation pin was extended to N. The shortfall itself needed no detector: it is read off the
pile before the block, and a concurrent take that shrinks the pile afterwards surfaces as the versioned loss.

**`Npc` takes the contrast one step further — single-writer with *no version at all*.** `[thread #3]`
Autonomous NPC movement writes NPCs, and today the movement ticker is their *only* writer, so `AnimateNpcs`
uses the **plain** `doInTransaction` (like `drop`) — but `Npc` also carries **no** `@Version`, where `drop`'s
`Item` still carries the one `take` needs. So the aggregate progression is now three-deep: contested and
versioned with a handler (`Item` under `take`); single-writer but versioned-because-a-*peer*-interaction-is-not
(`Item` under `drop`, plain overload, version dead-but-present); and single-writer with the version omitted
outright (`Npc`). The trigger to add `Npc.@Version` is named and deferred by emergence — **the player being
able to affect an NPC** (take-from, attack, trade), which is exactly what introduces the second writer a lock
guards against, and is the same event that turns NPC behaviour from polling into the §8 event spine. Carrying
a version now would be speculation against an interaction that does not exist; the plain-transaction unit test
(mirroring `DropUseCaseTest`) pins that a lock loss is unreachable rather than merely absent. (*Since cashed
verbatim by #66:* the `hit` vertical made the player that second writer, and the version arrived with it —
see §2's "combat cashes the last two deferrals" — so this paragraph stands as the record of the deferral
reasoning, its trigger having fired exactly as named.)

**A version-checked *delete* joins the guarded-write family — the race outcome must not depend on the write's
SQL verb.** `[thread #3]` A slaying (#93) replaces the NPC row with its corpse: one atomic unit holds the
delete and the corpse + loot inserts, so a death never commits without its corpse nor a corpse without its
death — the one-outcome-one-unit rule with a *removal* inside it for the first time. The subtle requirement
is that the delete carries the same optimistic version check as the save: a naive delete-by-id would let a
strike slay an NPC that a concurrent wander had already moved past — a race the *versioned save* would have
lost (`presentNpcGotAway`) — so the loser's fate would silently differ depending on whether the lethal write
happened to be an UPDATE or a DELETE. Spring Data JDBC's `delete(aggregate)` honors `@Version`
(`DELETE … WHERE id = ? AND version = ?`), pinned against real Postgres. The accepted trade: the
spawn-idempotency guard counts rows, so a world whose *every* NPC has been slain reads not-yet-spawned and
the next boot re-spawns fresh instances while their predecessors' corpses accumulate. Accepted rather than
minting a separate world-was-seeded marker, because the guard's purpose is preventing a duplicate *living*
population, not remembering history — and the corpses themselves are the visible record. The trade is pinned
in an IT, so it reads as doctrine, not as a bug awaiting discovery.

**Transaction shape follows the write set; the stripe follows the domain.** `[thread #3]` (#66/#93) A
comparative reading of `FightNpc`'s two sides pins a corollary of one-outcome-one-unit. `strikeResolvedNpc`
forks into *two* transaction blocks — survivor (one provoked save) vs. slain (version-checked delete + corpse
and loot inserts) — because the branches' **write sets differ**; `npcStrikesPlayer` keeps *one* block and
chooses its stripe (player struck vs. slain) *after* the block, because both stripes share the same
single write (`savePlayer`). Not an inconsistency: the fork point tracks where the difference lives —
differing consequences fork the atomic unit; differing narrations of one consequence fork at presentation
time. Each branch ends in exactly one `present*` per path. The same reading also names how far the scenario-indexing of lock losses has
come: the one detector (an optimistic version check failing) now surfaces as **four different business
outcomes** across the codebase — `presentNpcGotAway` (the player's strike), the counterstrike's quiet
`presentNothingHappened`, `presentNothingToAnnounce` (the watermark), `presentItemGotAway` (`take`). The
mapping is scenario-indexed, which is the structural proof the reaction cannot live in a generic translation
layer: an exception-to-HTTP-409 adviser sees the loss only after the interaction has unwound, when the
scenario context (which write, which branch, dying or surviving) is gone; the loss value is supplied, and
branched on, *lexically inside* the branch whose write can lose. (Promotion candidate — logged as
`[active]` in the methodology log, folded into the detector-lens entry, not yet promoted: *the transaction unit
is shaped by the write set — branches whose write sets differ fork into their
own atomic units, branches differing only in narration fork at the presentation after the block; and a
lock-loss reaction
is scenario-indexed, handled lexically inside the interaction that can lose, never in a generic exception
translator.*)

## 6. The composition root — the framework held at arm's length

**Wiring is explicit and hidden from the core.** Use cases are declared as
`@Bean @Scope(PROTOTYPE)`, return-typed to the **input-port interface** so the implementation
is invisible to the container, and assembled with explicit `new` — no Spring stereotype ever
lands on a core class. Where Spring can't infer wiring (the two `TransactionTemplate`s,
read-write `@Primary` + `@Qualifier("read-only")`), it is declared by hand in one
`@Configuration` rather than scattered across component-scanned classes.

**Presenters (and subcases) are `new`ed ad-hoc, not injected as beans — the default.** `[thread #2]`
A use-case factory constructs its presenter with `new` inside the `@Bean` method and hands the *same
instance* to the use case and to any subcase it drives, then `new`s the subcase too. This is what makes
the `orient` subcase's shared presenter sound (§4): a single presenter receives every outcome, whether
the subcase presents a not-found or the parent presents the scene. It is now applied uniformly — even
`InitializeGame`, which has no subcase, `new`s its `LoggingInitializeGamePresenter` — so the rule reads
"presenters are constructed by the composition root," with no presenter `@Component` left. The
deliberate trade-off: a presenter is **no longer swappable by bean selection**, which has a *testing*
corollary worth stating because it reshapes the test suite — presenter-outcome assertions live in the
**use-case unit test** (mock the presenter, construct with `new`), while an **integration test asserts
real side-effects** (persisted state), since it can no longer replace the presenter with a `@MockitoBean`.
`InitializeGameIT` was rewritten to this shape. The terminal presenters keep their behaviour purely
through the `Console`/`CurrentSceneRenderer` resources they are `new`ed with (those *stay* beans, gated
by `game.terminal.enabled`), so disabling the terminal still removes the rendering surface even though
the presenter is no longer conditional itself.

**Prototype use cases are pulled, not held.** A use case is a per-interaction subroutine
holding no conversational state, so a longer-lived driving adapter must fetch a *fresh*
instance each interaction; injecting a prototype into a singleton resolves it once and
silently defeats the scope. The mechanism is `ApplicationContext.getBean(XxxInputPort.class)`
at the start of each interaction — the cargo-clean idiom, chosen over `ObjectProvider`. The
reasoning: *every* prototype-pull couples to the container API (`ObjectProvider` is merely a
narrower handle, `@Lookup` is CGLIB magic), the coupling is unavoidable and confined to the
infrastructure ring (the core never sees Spring, so the dependency rule holds), and matching
the established reference idiom wins over `ObjectProvider`'s marginal testability edge. The
seam is covered by a full-boot IT rather than a stubbed-provider unit test — fine for a thin
adapter.

**Boot-time ordering of driving adapters is a composition-root concern — but only *ordering*,
not business sequencing.** This is the sharpest lifecycle lesson so far, and it took a wrong
turn to sharpen fully. Driving adapters must come up in a defined order — bring the game into
being, *then* hand the main thread to the console — and that order is a real application
invariant.

The tempting move is to push the sequence "up" into the application layer (a startup use case
over ports). **That is doctrinally wrong, and the reason is sharp:** the second step — the
interactive loop — is a driving adapter taking the main thread. Driving adapters call *inward*.
If the core sequenced them, it would be reaching *out* to start its own driving adapters —
reversing the hexagon. The core must never know its driving adapters exist, let alone order
them. So **boot-time ordering of driving adapters is a composition-root / infrastructure
responsibility**, sitting *beside* the composition root, not inside `core`. Expressing it as
two `@Order`-annotated `ApplicationRunner`s was the first shape; we then pulled it into one
named runner whose body — `gameSeeder.seed(); consoleSession.start();` — *was* the order, to
keep the sequence readable in one place rather than dissolved across two files and Spring's
runner-sorting SPI.

**The wrong turn, and the distinction it forced.** That runner then grew to fire *two business
interactions* in turn — seed the world (`ConstructWorld`), then seed the player
(`CreatePlayer`), then start the console — and that conflated two different things. Ordering
driving adapters by **lifecycle readiness** ("the console can't take the thread until the game
exists") is legitimately infrastructure's job. But "the player may be created only *after* the
world was constructed" is not lifecycle readiness — it is a **domain-state precondition**
between two business interactions, and sequencing *that* in the runner is unsound: a `void` use
case reports its outcome to its presenter, so once the runner called the first one it had, by
the unidirectional-flow contract, **renounced the right to know whether it succeeded** — yet it
then made a second, outcome-dependent call on blind assumption. The tell that the dependency
belonged in the core: it was already a domain read inside the player step (`findScene`). The
fix re-sorts the two concerns: the world→player→items business sequence collapses into one
`InitializeGame` use case (§4), where the preconditions gate on a visible outcome; the runner
keeps only lifecycle.

**Then the same unidirectional logic came for the runner body itself.** With business
sequencing gone, the runner was just `gameSeeder.seed(); consoleSession.start();` — defended by
a comment ("we use the return only for lifecycle, never a business decision"). But an imperative
body of two inward fire-and-forgets is *itself* a unidirectional smell: control visibly returns
from the first call, so it is a place where an outcome-dependent branch on the seeding result
*could* be inserted — forbidden by the contract, prevented only by a promise. Two things tipped
the balance to acting on it. First, the §3 seed-source flip makes `seed()` **always** return
normally (a source failure is now *presented*, not thrown), so the return-of-control is
permanent and load-bearing, not incidental. Second — the principle — **removing the *affordance*
beats forbidding the *misuse*.** So the body is gone: `BootSequence` is now a `@Configuration`
declaring two `@Order`-ed `ApplicationRunner` beans (`@Order(1)` seed, `@Order(2)` console),
co-located, each an independent inward fire. No body, no return site, no branch point; the
framework sequences them — which is exactly where driving-adapter *lifecycle* ordering belongs.

This **re-trades** the earlier "one named runner, body-is-order" decision, knowingly. That
decision ranked *imperative visibility* first and rejected `@Order` runners for dissolving the
order into SPI across two files. The re-trade ranks **unidirectional flow above imperative
visibility**, and recovers visibility differently: both runners sit in one `@Configuration`,
with small explicit `@Order(1)`/`@Order(2)` integers (not magic precedence constants) and a
class javadoc stating the order in prose. The old objection is thereby paid down to its
irreducible minimum — a reader need only know that Spring runs `ApplicationRunner`s in `@Order`
order (unchanged on Boot 4; see `spring-boot-4-notes.md`). The seeder stays a thin driving
adapter — pull the prototype input port, fire `systemInitializesGame()`, use no return — the
system-actor peer of `ConsoleSession`. The per-adapter enable flags stay simple: the config and
both runners share the one `game.terminal.enabled` guard with `ConsoleSession`, so a test slice
gets neither runner — never seeding implicitly, blocking on a console, or grabbing a system
terminal.

**Forward fit:** when Phase 3 adds an independent clock and an outbox relay, their ordered start
— and the *reverse-order* shutdown the design requires (`Terminal.close()` must run last) —
belong here too, as further `@Order`-ed runner beans co-located in this config (or their
`SmartLifecycle` equivalent where start and stop must pair), so the boot order stays one
readable declaration.

**Forward fit realized — and a walk-back that *is* the lesson: `@Scheduled`, not a hand-rolled `SmartLifecycle`
thread.** `[thread #3]` The dawn/dusk ticker first reached for the "`SmartLifecycle` equivalent where start and
stop must pair" branch — a daemon thread with `start`/`stop`/`isRunning`, a `volatile` flag, interrupt/join.
Reviewing it against §2, we recognized it as **speculative complexity applied to our own plumbing**: the only
thing a hand-rolled `SmartLifecycle` buys over Spring's scheduler is *per-bean phase ordering relative to
another lifecycle participant*, and there is no second async writer to order against yet. So it was simplified
to framework scheduling (Spring owns the thread), and the emergence rule was applied *reflexively* — the same
discipline we use on the model, turned on the infrastructure. The justification I had used for the thread —
"the ticker must stop before the JLine `Terminal` closes, or `printAbove` throws" — turned out **not** to need
a hand-rolled lifecycle at all: Spring's scheduled tasks are lifecycle-managed (≥6.1), so the container
*cancels* them at context close, waiting for an in-flight run, **before** it destroys plain singletons like the
`Terminal` (verified against the Spring reference). The reverse-order shutdown the §7 hazard demanded falls out
of the framework either way — the mistake was thinking I had to *implement* the lifecycle to *get* the ordering.
The thin-driving-adapter shape is unchanged (pull the prototype, fire, use no return — the polling-system-actor
peer of `ConsoleSession`/`GameSeeder`), and the same knowing looseness remains: scheduling starts during context
refresh, before the `@Order(1)` seeder, so an early tick observes an uninitialized game — a safe no-op routed to
the readiness gate. **`SmartLifecycle` phases are deferred to their real trigger**: the first time two async
writers (the ticker and a future outbox relay) must be ordered against *each other*. The enablement
(`@EnableScheduling`) lives on the equally-gated `BootSequence`, beside the boot runners, so a test slice spins
up no scheduler.

A **second misstep, caught only when the app refused to boot**, sharpened the same point. The first cut reached
for the `@Scheduled(fixedDelayString = "${game.time.ticker.interval}")` *annotation* — which failed twice over:
the `${}` placeholder does not resolve (a `@DefaultValue` is a *binding-time* default on the catalog, **not** an
`Environment` entry the placeholder can see), and `@Scheduled`'s string parser would reject the readable `5s`
form anyway (it wants ISO-8601 `PT5S` or a millis number — the simplified style is for `@ConfigurationProperties`
binding, not `@Scheduled`). The fix is a `SchedulingConfigurer` that injects the **bound, typed `Duration`** from
the catalog: scheduling is configured *after* binding (unlike a *pre*-binding `@ConditionalOnProperty`, which is
why that one must read a raw key), so it can — and should — consult the bound object rather than re-read a raw,
stringly-typed placeholder. A bonus: the previously-dead bound `ticker.interval` becomes the single source of
truth, and the scheduling path has no string parsing left to get wrong. (The lesson worth keeping, now twice
earned: *emergence governs plumbing too — reach for the framework's managed, typed abstraction before
hand-rolling threads/lifecycle or re-stringifying config the framework has already bound; hand-roll only when a
concrete need the abstraction can't express has actually arrived.*)

**A third walk-back, surfaced only by a live run: the ordered shutdown is real, but nothing *triggered* it.**
`[thread #3]` The shutdown-ordering claim above — Spring cancels scheduled tasks at context close, *before*
destroying plain singletons like the JLine `Terminal`, so `printAbove` never hits a closed terminal — rests on a
single load-bearing premise: that the context actually **closes**. It did not. `main` fired
`SpringApplication.run(...)` and *discarded the returned context*. `run()` returns only once every
`ApplicationRunner` has completed — including the console loop that blocks until `bye` — so on `bye` the main
thread simply ended. But `@EnableScheduling` runs Spring's scheduler on **non-daemon** threads, and a single
live non-daemon thread keeps the JVM up: after `bye` the process did not exit, the ticker kept firing into a
still-open context (announcing *after* "Farewell"), and only Ctrl-C killed it. It is a deadlock of assumptions —
the scheduler thread won't stop until the context closes; Boot's shutdown hook won't close it until the JVM
begins shutting down; the JVM won't begin shutting down while the non-daemon scheduler thread lives. The fix
supplies the missing trigger at the only altitude that owns it, the **process boundary**: `main` now
`System.exit(SpringApplication.exit(run(...)))`, closing the context explicitly once the runners return. Every
guarantee the paragraph above asserts then comes true *because the context closes*: cancel the scheduled tasks
(waiting for an in-flight run) → destroy the plain singletons last, `Terminal` included → tty restored → exit.
The boot story's division of labour extends one notch: `BootSequence` owns startup *ordering*; `main` owns the
process *run-and-exit*. The lesson the ticker saga keeps re-teaching, now a third time: a framework's managed
lifecycle hands you the *ordering* for free, but you must still **trigger** the lifecycle — here, close the
context — or none of its guarantees ever run. (Not a Boot-4 delta — non-daemon scheduler threads and
`SpringApplication.exit` are framework-general Spring behaviour, so nothing for `spring-boot-4-notes.md`.)

## 7. The presentation layer (JLine), and one terminal for two adapters

**Why JLine, and why not the alternatives.** JLine is *right-sized* for a boundaries
showcase. **Spring Shell** was rejected because its annotation command framework would
compete with the use-case layer for ownership of the interaction — exactly the wrong default
when the *point* is to show use cases owning interactions. **Lanterna** (a full TUI/widget
tree) is over-fancy; **plain JDK** is too thin (no line editing, history, or async-safe
output). JLine solves precisely the *presentation-layer* version of the project's core
problem — concurrent writers on shared state: one line editor plus N async `printAbove`
writers to a single terminal buffer, arbitrated by an in-process lock and cursor math.
`[thread #3]` That mirrors the domain problem one layer out, where transactions + an outbox
will solve the same *class* of problem.

**Single-player, single interactive session.** One human console input; NPCs, clock, and
combat supply all asynchronous interaction. The consequence is a genuine simplification:
output ports carry **no recipient identity** (there is always exactly one console), so a
singleton `Terminal`/`LineReader` is the *endorsed* model, not merely tolerated. The
multi-audience "to whom is this output addressed?" question is explicitly out of scope.

**Two adapters, one terminal — a resource is shared, not an adapter.** The interactive loop
is a *driving* adapter; the scene presenter is a *driven* adapter; by doctrine they cannot be
the same bean. Yet there is only one physical console. The resolution: the JLine `Terminal`
and `LineReader` are singleton **infrastructure resources**, not adapters, and both adapters
*inject* them. Nothing in the hexagon is violated, because what is shared is a *resource*, not
an *adapter* — the two adapters remain distinct beans on opposite sides of the boundary. The
single-session topology (one `readLine` thread, N `printAbove` writers) falls straight out of
this.

**Logging must yield the console to JLine.** Because JLine owns the terminal, application
logging is routed to a **file** (a console appender would scribble over the prompt and clash
with `printAbove`), and the startup banner is off. The system-actor seeder's logging presenter
(§4) therefore lands in the log file, where it belongs. Corollary: run the app as a fat jar
via `java -jar` — **never** `mvn spring-boot:run` / `exec:java`, which let Maven own
stdin/stdout and force JLine into dumb-terminal mode.

**The driver evolves; the beans don't.** `[thread #4]` The terminal beans are guarded so
unit-test slices never grab a system terminal. The *driver* over them changes across phases —
a blocking runner now, `SmartLifecycle`-managed threads (input loop, clock, outbox relay)
later — while the bean topology stays put. A thin `Console` facade over JLine — long deferred
until a *second* use site needed the same choreography (styling, dumb-terminal handling,
width-aware formatting) — **emerged with `move`**: the styled-writing toolkit the `look` and
`move` presenters share is now one `Console` resource (declared beside `Terminal`/`LineReader` in
`TerminalConfig`), with a domain-aware `CurrentSceneRenderer` rendering the scene cluster on top of
it (§4). Emergence on schedule — a second use site shaped the facade, not speculation. Note the
layering the second site forced into the open: `Console` is **domain-agnostic** (it knows styled
text and the terminal, never `Scene`); turning a `Scene` into styled output is *presenter* logic and
lives in `CurrentSceneRenderer`, one layer up.

**A third composition layer, and grammar as a static helper — not an abstract method.** `[thread #2]` The
`now`/`time` interaction extended this two-layer split (domain-agnostic `Console`; domain-aware
`CurrentSceneRenderer`) with a **third, even-more-generic layer beneath**: a pure `English` grammar helper
(ordinals, singular/plural) that knows neither the terminal nor the domain. Rendering a date composes all
three — `CalendarRenderer` (domain-aware: resolves month/weekday names against the calendar, does 1-based
counting) over `Console` (terminal styling) over `English` (language). The boundary is sharp: the **model
supplies names and numbers** (language-neutral — a `GameDate` holds 0-based integers; `Month`/`Weekday` carry
authored names), the **presenter supplies grammar, labels and 1-based counting** ("the 6th day", "15 hours").
Ordinals/plurals are a *third placement category* beyond §10's model-rule-vs-use-case-orchestration: not a
domain rule and not orchestration but **locale/grammar**, unambiguously presentation. And because each is a
pure function of an `int`, its home is a **stateless static helper composed in** — never a method on a domain
object, never an abstract hook on a presenter base class, the same composition-over-inheritance stance §6
takes against presenter base classes. The reuse is structural: the anniversary message ("your 4th
anniversary") and weather text will compose the same `English` helper with no inheritance. (A faithfulness
note the radices forced: with no minutes radix, the clock label is "N hours and M seconds into the day", not
an `HH:MM` that would assume 60.)

**The first *asynchronous* presentation — `printAbove` realized, and the §7 seam closed.** `[thread #3]` The
dawn/dusk ticker is the first interaction whose presenter writes *while a `readLine` is in flight* — a system
actor producing output the player sees mid-prompt. This is exactly the "one line editor, N async `printAbove`
writers onto one terminal buffer" scenario this section said JLine was *chosen* for, and it cashed in the
deferred `Console` seam: `Console` now has two write paths — `write` (between reads, via `Terminal.writer()`,
for player-command responses) and `printAbove` (during a read, via `LineReader.printAbove`, for the ticker). The
split is by **timing**, not by content, and both stay behind the domain-agnostic facade (the presenter builds
the styled line, `Console` writes it) — so the §7 layering holds even though one writer is now concurrent. The
presenter also shows the §4 "mandated presenter even with no human audience" rule applied to a *background*
actor sharpened by repetition: only an actual announcement reaches the console; the quiet poll and the
not-yet-initialized poll are trace logs, the error a warn log — never per-interval console spam.

## 8. Trajectory: from synchronous to loop-driven concurrency

**Start synchronous; let concurrency arrive only when the domain demands it.** `[thread #3]`
The end state is loop-driven: an independent game clock, with player input and
NPC/timer/combat actions as events on shared state, rendered asynchronously to the terminal.
We deliberately do not build that up front. The rough sequencing (direction, not commitment):
(1) the world-seed use case, whose real early value is a *persistence round-trip harness*;
(2) synchronous single-player movement; (3) async event processing via a poor-man's
**outbox**.

**Why the outbox, specifically.** Phase 3 is the deliberate *bridge into concurrency*, not
just more features. The outbox is chosen over a bare
`@TransactionalEventListener(AFTER_COMMIT)` to buy **crash-durable** hand-off between two
transactions: the event is appended within the command's transaction, and a separate use case
— driven by the outbox relay, itself a driving adapter symmetric to the terminal — runs the
reaction. The rule that makes it exactly-once in effect: the relay marks the row processed in
the *same* transaction as the reaction.

**Orchestration for fixed sequences, choreography for causation — and boot is the former.**
`[thread #3]` A tempting shortcut to that end state is to chain *boot* through events too —
have `InitializeGame` dispatch a domain event after its commit and let a listener-adapter
fire the next step. We weighed it and **deferred it deliberately**, and the reasons sharpen
*when* events earn their place. Boot is a *fixed, deterministic, precondition-ordered* sequence
with one producer and one consumer — the worst possible fit for a notification mechanism:
synchronous events would only re-obscure the sequence we just made explicit (the §6 lesson,
undone); the idempotent already-seeded path emits nothing, so the chain would silently break
(forcing a *state* event rather than a *fact* event); starting the console is lifecycle, not a
domain reaction; and an in-memory broker is not the crash-durable outbox anyway. So the rule:
**fixed sequences are orchestrated** (explicit, in the core or beside the composition root);
**genuine causation — dynamic, possibly one-to-many, reactive — is choreographed with events.**
Gameplay is where the second mechanism earns its keep (an NPC reacting to the player entering a
scene), so the event spine is introduced at its first *causal* site, not retrofitted onto boot.

**The first parallel actor is a *polling metronome*, not the event spine — and that is the right first step.**
`[thread #3]` The dawn/dusk ticker (`GameClockTicker`) is the project's first concurrency: a scheduler-driven
background task (a `SchedulingConfigurer` reading the bound interval) that drives `AnnounceTimeOfDay` on a fixed
delay. It is deliberately **not** built on the outbox/event mechanism above, because announcing the time of day
is not *causation* — nothing in the domain
"happened" that a phase boundary reacts to; game time simply advanced, and a phase boundary is a *derived* fact
of the current instant. Polling-and-deriving fits a derived, idempotent observation; events fit discrete causal
facts. So this slice exercises *threading and async presentation* without prejudging the event spine, which
still waits for its first causal site (an NPC reacting). The two will coexist: a polling clock for derived
time-of-day, an event outbox for causal reactions.

**"Dumb metronome, smart use case" — the driving adapter carries no domain knowledge.** The decisive design
choice (Package B) was to make the ticker a *blind* metronome: every scheduled interval it pulls a fresh
prototype use case and fires it — knowing nothing of the calendar, the seconds-per-hour, or what a day phase is.
All time semantics live in the use case. This dissolved the question that *started* the design — "how does the
ticker learn the seconds-per-hour, which only initialization has?" — into a non-problem: the metronome needs
neither the seed nor the radices (it needs only its own `interval` config), and the use case reads
seconds-per-hour from the calendar port it already injects (the same port `AskForTime` uses), not from a
hand-off. The general trap avoided: a *driving* adapter reaching into a *driven* port (the calendar source) to
size its own behaviour — the metronome touches no domain port at all.

**The dedup watermark, guarded by optimistic locking — thread #3's second data point.** `[thread #3]` A dumb
metronome over-fires, so the use case must make announcing *idempotent per occurrence*. The mechanism is a
persisted monotonic watermark (`DayPhaseLog.announcedThroughHour`, the absolute game hour announced through),
and the concurrency guard is **optimistic locking carried on the aggregate** (`DayPhaseLog.version`): the use
case reads the log once (capturing the version), advances the watermark carrying that version, and the single
save inside `doInTransaction` is version-checked — a concurrent observer that won makes the loser's write stale,
surfaced as `OptimisticLockingError` and presented as "nothing to announce." This is the §5 *detector* lesson:
the transaction boundary gives atomic rollback, the version gives the actual conflict detection (an earlier
inside-transaction re-read was the *proxy* that §5 shows is toothless, and it was removed once the real detector
landed). The random message pick is made by an injected domain `Dice` (§4) and runs *outside* the transaction
(a pure choice with no persistence effect, exactly like the item-spawn rolls). Persisting the watermark (rather than holding "last hour" in the ticker
thread) is what makes it restart-safe: a `bye`/restart mid-dawn-hour does not re-announce. And the quiet poll —
no phase, already past the watermark, or the concurrent-loss — is always a *presented* outcome
(`presentNothingToAnnounce`), never a silent return, so "exactly one `present*` per run" (§4) holds even for the
overwhelmingly common no-op tick. The watermark earned its own **singleton aggregate** rather than a field on
`GameClock`: "how far have we narrated" is a different concern from "how much time is banked," and keeping them
apart gives the concurrency thread a clean second example (and the natural `@Version` home — §5) instead of
muddying the accumulator (§2 minimalism applied to aggregate boundaries).

**The second parallel actor confirms the prediction — NPC wandering is a *second polling metronome*, still
not the event spine.** `[thread #3]` Autonomous NPC movement (`AnimateNpcs`, driven by `NpcActivityTicker`) is
the project's second concurrency, and it lands on the *same* side of the polling/event line as the clock: a
blind metronome fires one `void` interaction per tick and the use case enumerates the NPCs and rolls each one's
authored `moveChance` — "dumb metronome, smart use case" again, the enumeration and the roll in the use case,
never the ticker. This is deliberately polling, not causation: an NPC *wandering* is a self-scheduled behaviour
it does on its own (derived from the tick, like a phase boundary is derived from the instant), **not** a
reaction to anything that happened. The event spine's first causal site — an NPC *reacting* to the player
entering its scene — remains the unbuilt next step, so the "two will coexist" prediction now has *both*
polling exemplars in hand (clock, NPC wandering) and still nothing on the event side. It also cashes §6's
second-async-writer prediction with the cleanest possible result: two blind metronomes now write to one
terminal, both cancelled by Spring at context close, and because neither must stop *relative to the other*
(§6's trigger for a hand-rolled `SmartLifecycle`), that machinery is *still* not needed — the prediction that
a second writer would arrive as a peer, not an ordering constraint, held. A closing nuance ties back to §4:
the tick's *perceptibility filter* (only movements whose source or target is the player's current scene are
narrated; the rest are a presented quiet outcome) keeps "exactly one `present*` per run" honest for the
overwhelmingly common off-stage tick, exactly as `AnnounceTimeOfDay`'s quiet poll does.

**Combat retaliation lands on the *polling* side too — a stance is state, not an event — and it sharpens
what the first causal site will be.** `[thread #3]` The `hit <npc>` design (#66) looked like the event
spine's moment at last: an NPC striking back *is* a reaction to something that happened. But modeled as a
one-shot chain (struck-event → retaliate-interaction), combat becomes tit-for-tat — one counter-blow per
player hit, then silence — which misdescribes the domain: combat is a **stance** the NPC is *in* (it keeps
attacking every round until someone dies or leaves), not a sequence of discrete episodes. A stance is
*state*: the hit's transaction persists hostility on the NPC, and the animation tick *derives* the decision
to counterattack from it, afresh every round (hostile & co-located → strike; the stance pins the NPC in the
fight, cancelling wander) — squarely the polling/deriving shape of the clock and wandering exemplars above,
with combat *rounds* falling out of the tick cadence for free. (What the tick does with the derived decision
was later revised — it *dispatches* it as a command rather than executing it inline; see the two
command-channel passages below. The decision side, which is what this paragraph defends against the event
chain, is unchanged.) So the third would-be event customer also resolves to polling, and the
pattern refines the line's wording: an event fits a **discrete** causal fact demanding a one-shot
reaction; an **ongoing disposition** belongs in persisted state, derived by a loop. The event spine's
first causal site is accordingly *not* "an NPC reacting to the player" in general — being struck begets a
stance — but the first genuinely discrete reaction: witness propagation (a guard in the next room
responding to the assault) or an on-death effect. (Promotion candidate, flagged not promoted: *choreograph
discrete facts, persist dispositions — if the reaction recurs while a condition holds, it is state polled
by a loop, not an event.*)

**Decision polled, execution dispatched — the tick becomes a pure policy, and the NPC gets a command channel
symmetric to the console.** `[thread #3]` (#66) The stance doctrine above settled *where the decision lives*;
designing the retaliation slice split out the question it had silently bundled — *where the decided action
executes*. The first answer executed inline in the tick's transaction, and its costs were all shape-costs: one
composite outcome bundling blows with witnessed movements, one transaction folding every NPC's move and the
player's damage into a single write-set, and — the showcase's real loss — no trace of the NPC as an *actor*:
the counterattack would be tick plumbing, not an interaction anyone initiates. The revision: the tick *derives*
each NPC's decision and **dispatches it as a command** (`StrikePlayer(npc)`, `WanderThrough(npc, exit)`)
through a driven port, and a primary adapter — `NpcCommandSession`, the deliberate sibling of the terminal's
`ConsoleSession` — receives each command and drives the *executing* interaction: the strike lands through the
**same combat use case** the player's `hit` runs through (`FightNpc`: player primary actor, NPC a secondary
actor initiating its own step — the multi-actor Cockburn shape this showcase wanted a live example of; the
orthodox reading that a secondary actor is only one the *system enlists* is acknowledged and answered by the
methodology's own table, which has secondary actors *initiating steps*), and the wander through the NPC's own
`Wander` use case. The symmetry is total on purpose — **every** NPC action rides the channel, wander included
("animate decides and dispatches, always"): the player's mind decides outside the hexagon and speaks through
the console; the NPC's mind is a policy interaction *inside* it and speaks through the channel — same command
grammar, same use cases, different sides of the boundary for the deciding mind. And full symmetry has a
structural dividend: the animate interaction's only writes were the moves, now behind commands, so the policy
is **read-only** — no transaction, no version contention, nothing waiting on a commit; every write lives in an
executing interaction.

Why a *command* and not an event, when the paragraph above just rejected events: the message crosses *after
the decision is made*. The policy already derived "strike" from stance + co-location + the attack gate;
nothing downstream is invited to interpret, filter, or ignore — one addressee, imperative, exactly one
execution per decision. An event (`NpcDecidedToRetaliate`) would lie twice: it invites zero-to-many consumers
(wrong — exactly one swing per decision), and it tempts the handler to re-decide, leaking the policy back into
the adapter. In Event-Storming terms the animate use case is the *policy* sticky — "whenever hostile &
co-located & the gate passes, then command: strike" — and policies emit commands executed by actors; events
remain what they were above, *facts* for the still-unbuilt spine (on-death, witness propagation). The phase-3
relay adapter this section promised ("a driving adapter symmetric to the terminal") has thus arrived early,
with a command as cargo; the outbox itself still waits for the first fleeting fact. Three doctrinal
consequences. **(i)** The command vocabulary is delivery-mechanism, so it lives in infrastructure exactly like
the terminal's sealed `Command` set (§9, §1's "would it survive a second adapter?" test) — the core never owns
a message type; the *driven port's methods are the vocabulary* (`dispatchStrike(NpcId)`,
`dispatchWander(NpcId, exit)`), the presenter-port precedent applied to the outbound side. **(ii)** The
channel is the *sanctioned bridge between interactions*: a use case never calls another use case (that would
make it a controller-orchestrator), so one actor's decision reaches another interaction only by going *out*
through a port and back *in* through a driving adapter. **(iii)** The policy decides from a **snapshot** —
derive all decisions, then dispatch all commands, never interleave execution into the derivation — and the
executing interaction **revalidates at execution** (the player may have moved between decision and blow:
whiff / target-gone are *execution* stripes), which is where TOCTOU staleness belongs. Presentation splits
along the same line: the policy's own outcome is one quiet stripe every tick — its executions narrate mid-run
as their own interactions' outcomes via `printAbove`, so anything visible from the policy would read out of
order — and the old composite "retaliation + movements witnessed this tick" outcome dissolves; each execution
narrates its own stripe. Pacing rides the policy too: an authored `attackChance` gates the strike exactly as
`moveChance` gates wander (the cadence paragraph below applies to it unchanged), and a hostile NPC never
wanders — the stance pins it in the fight; its branches are *maybe strike* or *stand ground*. (Promotion
candidate — logged as `[active]` in the methodology log, not yet promoted: *a use case never calls a use case — one actor's decided action reaches
another interaction as a command dispatched out a driven port and back in through a driving adapter; commands
carry decided actions (one addressee, imperative, decided upstream), events carry facts (zero-to-many
observers); the command vocabulary is infrastructure, the driven port's methods are the core-side
vocabulary.*)

**The loop is the retry mechanism — durability follows the message's source, so the channel is synchronous on
purpose.** `[thread #3]` (#66) The channel's first cut is deliberately the *least* machinery that is honest: a
synchronous in-band dispatch (Spring Integration `DirectChannel` — the subscriber runs inline on the sender's
thread), no outbox, no persisted claim. That would be negligent for the event spine, and is exactly right
here, because durability requirements follow the **source** of the message. An event carries a *fleeting
fact* — lost, it is gone forever, which is why the outbox promise above stands for the spine. A command here
carries a decision **derived from persisted stance, re-derived every tick** — lost (a crash between
derivation and execution, a rolled-back strike), it costs one round and nothing more: the next tick
re-derives it from state that never went anywhere. At-most-once execution per tick, at-least-once-eventually
overall — *the polling loop is the outbox*. The same recovery serves an optimistic-lock loss inside an
executing interaction: the strike's lock-aware block returns its loss value, the quiet stripe is presented,
and the loop retries by re-derivation — the watermark lesson replayed. A proposed `active` flag on `Npc` ("filter out
NPCs already doing something") was examined and **rejected**: under synchronous dispatch the race it guards
cannot occur — `send()` returns only after the executing interaction has completed, and the fixed-delay
single-thread scheduler serializes ticks, so no later derivation can observe an NPC mid-action — while the
flag *can* wedge (a rolled-back execution never resets it, and no retry comes back to clear it). It earns its
way back only as one of two different things: async-dispatch bookkeeping if the channel ever goes
asynchronous, or *modeled action duration* (a multi-tick wind-up — which would also make a fine presented
telegraph), a domain fact belonging on the NPC as state, not a dispatch guard. The async upgrade path is also
the argument for taking the messaging dependency at all rather than hand-rolling an interface: the driven
port and both adapters never change; swapping `DirectChannel` for a queue/executor channel is a
composition-root decision — the architecture is async-ready, synchrony is a deployment detail. (Promotion
candidate, flagged not promoted: *durability follows the message's source — a fleeting fact needs a
crash-durable outbox; a command derived from persisted state needs none, because the deriving loop is the
retry mechanism; match the channel machinery to the message's source, not to the pattern's ceremony.*)

**Cadence decoupled from frequency — one fast metronome, per-behaviour authored odds.** `[thread #3]` Once
retaliation lands on the polling side (above), `move` and the coming attack-stance must share the one NPC
ticker — which forces a distinction the single-behaviour ticker never had to make: the metronome's *fire rate*
is not each NPC's *action frequency*. The resolution is to fire fast and regularly (the default interval
dropped 10s → **1s**) and let each authored chance set how often its behaviour actually fires — a fishwife at
`1/30` per 1s tick wanders about as often as her old `1/3` per 10s tick did. Combat rounds then fall out of the
same tick at whatever the attack chance implies, with no second ticker (the per-mode cadence #66 deferred). The
pragmatic cost, taken knowingly: a per-tick chance re-entangles authored data with the tick interval — the
number means what it means only *given* a 1s poll, and per-tick odds do not compose linearly (1/3 per 10s is
about 1/25, not exactly 1/30, per 1s). The cleaner regime — author an intrinsic *period* (`movesEvery: 30s`)
and let the ticker derive `p = dt / period` from its own interval, rate-independent and honouring "cadence is a
ticker concern" — is sketched and **deferred** to the retaliate slice; for now the chances are simply re-scaled
×10 and the tick sped up, folded into #66. (Promotion candidate, flagged not promoted: *when one metronome
paces several behaviours, fire it fast and gate each behaviour by its own authored frequency; prefer authoring
an intrinsic period and deriving the per-tick probability from the poll interval over baking the tick rate into
the authored odds.*)

## 9. Command parsing as a delivery-mechanism concern

**Parsing is the controller's job, not the core's.** Turning a raw input line into intent is a
*delivery-mechanism* concern (Clean Architecture's controller), so the grammar, the tokenizer
and the parsed `Command` types live **entirely in the driving adapter** and never cross into
`core`. The console controller unpacks a `Command` into a use-case call carrying primitives
inward; the use case has no idea a command syntax exists. That is what lets the parser be
replaced — a richer grammar, a scripting transport, a network protocol — without the core
moving. The `Command` intent object is the adapter's private representation, deliberately *not*
a core type.

**ANTLR was the obvious tool and the wrong one — for now.** A parser generator (grammar DSL,
codegen plugin, generated-sources, a runtime jar, lexer-precedence and error-listener
learning) is real machinery, and for a `verb [word]` language it is exactly the speculative
complexity §2 resists — one layer out from the model. It was deferred in favour of a
**tokenizer + command registry**: a `Map<verb, {arity, factory}>` where adding a command (or a
synonym) is one `register(...)` line. The registry is genuinely "generic and programmable from
the start" without the codegen, and — the load-bearing part — its parsed-intent output is
*exactly the seam* a grammar engine would later produce. So the upgrade to ANTLR, if the
language ever grows real grammar (multi-token noun phrases, quoting, prepositions,
disambiguation), is a change confined to this one adapter and costs the core and the controller
nothing. **Defer the tool, keep the seam tool-ready** — the same emergence discipline applied
to a build decision rather than to the model.

**The driving loop is the console's internalized request-dispatcher — and naming it that dissolves an
apparent exception to fire-and-forget.** `[thread #4]` The unidirectional rule (§4) says a controller fires a
`void` use case and renounces its outcome — control flows forward, never back to branch on a result. A
*long-running* primary adapter appears to break this: its `while` loop plainly *continues* after each
use-case call, to read the next command. The resolution is to see the loop for what it is. A web controller
or a telnet server gets its request-dispatch loop *from the container* (servlet dispatch; the server's
accept-loop); a console adapter has no container, so it **embeds the loop itself**. The loop is therefore not
"code that runs after a use-case call" — it is the mechanism that *re-arms for the next request*. The
invariant each turn upholds, stated precisely:

> Within one iteration, the controller obtains exactly one unit of work, dispatches it to at most one use
> case, and then yields to the loop top. The only statements allowed after the dispatch are loop control
> (`continue` / `break`) — never result-inspection, outcome-branching, or a second use-case call.

Under that statement, fire-and-forget holds *per turn with no exception*: `break`/`continue` are *dispatcher*
control (stop accepting / accept the next request), not business continuation. There is nothing to carve out —
the loop is the in-process stand-in for the request/response cycle the web environment hands you for free.
The earlier instinct to call the loop "the one allowed exception to fire-and-forget" conceded too much; the
honest framing is that there is no exception, only a dispatcher the console must supply itself. (Promotion
candidate, flagged not promoted: *a long-running primary adapter's command loop is the internalized
request-dispatcher; per turn fire-and-forget holds without exception — the loop re-arms, it does not continue
a call.*)

**The welcome is the system's turn-1 request — dispatched directly, not minted as a `Command`.** `[thread #4]`
The session-opening greeting is player-facing output, so by "controllers never present" it must be a use-case
outcome, not a controller `printLine` (its removal finally deletes the last direct write from the console —
the milestone the §9 parser work set up). Removing it also completes the **read/write split on the shared
`Terminal`/`LineReader` resource** (§7): the driving adapter now touches JLine *only to acquire the request*
(`readLine` and its prompt), while *all* output is the driven presenters' — so the read/write asymmetry is the
driving/driven boundary made concrete on one shared resource, with no output leaking from the controller. It
is fired as the loop's *first turn* (`greetPlayer(); continue;`),
before any line is read — the one turn whose unit of work originates from the *system*, not from a read. The
tempting unification — synthesize a `WelcomeCommand` so *every* turn is "obtain a Command, dispatch it" — was
**weighed and deferred**, and the discriminator is **does the parser produce it?** The `Command` set *is* the
parser's output and the swappable grammar seam (above), and the parser can never produce a welcome (there is
no line to parse). `UnknownCommand` does *not* license `WelcomeCommand`: the parser genuinely produces
`UnknownCommand` (the parsed intent "unrecognized") but never a welcome. Keeping `Command` = parser-output
protects the seam's meaning, so the welcome stays a direct turn-1 dispatch. The alternative — redefining
`Command` as "a unit of work the dispatcher handles" with *two* producers (the parser for player intents, the
session for lifecycle signals) — becomes the principled shape only once a *family* of system-issued signals
appears (an autosave notice, an idle "still there?" prompt, an NPC interruption surfaced to the console); then
`WelcomeCommand` is that family's first member, dispatched uniformly (a labeled `break` lets the `bye` arm
exit the loop without a flag). One welcome does not earn that redefinition (emergence, as with
`KnownScenes`/`AuthoredItem` in §10). The greeting *use case* is a second interaction on `Guidance` —
system-actor `systemGreetsPlayer()` beside player-actor `playerIssuesUnrecognizedCommand` — sharing one player
audience and the "orient the player toward what they can do" goal (a use case may host multiple actors;
clean-ddd-core §0), with the shared command-list text factored into one presenter constant so the welcome and
the unrecognized-command nudge cannot drift. (This is the resolution of the §4 "the welcome is a separate
interaction with its own port" note: *separate interaction, yes — but a sibling on `Guidance`, not on
`InitializeGame`*, whose `presentGameInitialized` speaks to an operator/log audience and whose lifecycle moment
is world-construction, not session-start. Folding the player greeting there would reopen exactly the
two-audience overload that note warned against, and would force a second presentation into a single-success
interaction.)

**`bye` is intercepted before the dispatch switch.** Quitting both fires `SuspendGame` (fire-and-forget) *and*
must stop the loop — and a `switch` arm cannot `break` the enclosing `while` without a flag or a labeled
break. Rather than a `quitRequested` flag read *after* the switch (harmless, but it reads as "continue past
the dispatch"), `bye` is handled by an early `if (command instanceof QuitCommand) { leaveGame(); break; }`; the
`break` is unconditional — the loop exit is never contingent on what `SuspendGame` did. The switch then keeps a
no-op `QuitCommand` arm purely for sealed-set exhaustiveness, and that dead arm is the honest signal that `bye`
is the one command whose handling carries a loop-control effect the switch cannot express.

**Player death ends the session through a *driven→driving back-channel* — the async twin of `bye`.** `[thread #3]`
`[thread #4]` A lethal NPC counterstrike (#87) must stop the loop, but unlike `bye` the fact is discovered on
the **ticker thread**, inside `FightNpc.npcStrikesPlayer`'s `presentPlayerSlain` stripe, while the console is
parked in `readLine` on its own thread. There is no `Command` to intercept and no return channel
(unidirectional flow, §4). The resolution reuses a mechanism the design already had but had only seen carry
*conversational* state: the driven presenter **deposits the fact in shared session state**
(`GameLifecycle.endGame()` — announce the game-over line, raise a `volatile` latch), and the driving loop
**reads it on its next turn** (before parsing the keystroke that woke the read, which is now void) and ends the
session via the *same* `leaveGame()` path `bye` uses. So `bye` and death converge on one terminal path (bank the
time via `SuspendGame`, then `break`); they differ only in initiator and thread. The fact never travels *up* a
call stack (that would be the forbidden `Result` return, §4) — it is displaced into the next, independent
inbound flow, which is exactly why one-way flow survives.

**This names a pattern: the driven→driving back-channel is the one-way-flow-preserving alternative to a return
value.** `[thread #4]` The presenter-arming channel already documented for the affordance / blackjack loop
(*mode buffer → controller relays in → interaction → presenter arms → mode buffer*, below) and this game-over
latch are **two instances of one shape**: a dumb shared resource the *driven* side writes and the *driving* loop
reads a turn later, so output can influence the next input without a return. The second instance is what
promotes it from "`AffordanceContext` is a one-off buffer" to a Clean DDD pattern — and it carries something
categorically different: `AffordanceContext` feeds back *conversational-interpretation* state (how to read the
next line), `GameLifecycle` feeds back a *session-lifecycle control signal* (whether there is a next line at
all). Framed in delivery terms, `GameLifecycle` is the console's hand-built **session-termination hook** — the
thing a servlet container or TUI framework owns and hides, made explicit here precisely because the console
"internalized its own dispatch loop" (above): own the loop, own the signal that stops it. (Promotion candidate —
logged as `[active]` in the methodology log, not yet promoted: *a driven→driving back-channel — a dumb resource the presenter writes and the loop reads
next turn — is how one-way flow lets output influence the next input without a return value; conversational
routing state and session-lifecycle control are two things it can carry.*)

**Why a *separate* holder, not a `GAME_OVER` affordance — the "would it survive the mechanism's invariants?"
test.** `[thread #3]` Folding game-over into `AffordanceContext` was weighed and rejected, and the reasons are
the sibling of §1's "would it survive a *second adapter*?" — here, "would it survive the *mechanism's own
invariants*?": **(a)** an affordance is thread-confined to the input thread — its own note records that "no
background actor's presenter may write the mode buffer" as the revisit trigger (below); game-over is written by
a background (ticker) actor, so it is precisely that trigger, and the faithful resolution is a *new cross-thread
buffer*, not loosening `AffordanceContext`'s confinement (which stands intact, single-slot and single-threaded);
**(b)** an affordance is reversible and abandon-cleared, game-over is terminal and never cleared (a dead player
doing "something else" must not un-die); **(c)** every `AffordanceKind` must have a `Conversation` handler (a
wiring check enforces it) so an armed offer can resume — game-over resumes nothing, carries no kind, payload, or
handler. Opposite thread contract, opposite lifecycle, no routing → a separate resource with its own contract.
And it is correctly *infra* by §1's own litmus: `GameLifecycle` would not survive a second adapter (a web or GUI
driver has no `readLine` loop to break; it would react to `Player.isDead()` by disabling input or showing a
modal), so it is delivery, not domain — which is exactly why it is *not* a domain capability like `Dice` (which
survives any driver, §4), and why "the console loop should stop" stays distinct from a future domain
`GameSession`-status. The decision to end stayed in the use case (it chose the slain stripe, terminal by the
game's rules); the presenter only *propagates* that outcome to session state, and the console owns the
loop-break — humble presenter, loop control in the driving adapter, as with `bye`. (Promotion candidate — logged
as `[active]` in the methodology log, folded into the second-adapter-test entry, not yet promoted: *test a
candidate for reuse of an existing mechanism by "would it survive that mechanism's
invariants?" — the sibling of the second-adapter test; opposite thread/lifecycle/routing contracts mean a new
holder, not a new enum constant.*)

**Resuming a multi-step conversation — substance (use case) vs. modality (infra), the container as the
resumer map.** `[thread #4]` When a follow-up line must resume a pending dialogue (`examine`'s pick, and the
same for `take`/`drop`), the §4 split decides the wiring: the use case is the conversation's **substance** —
its semantic steps are the converging interaction methods (`playerExaminesChosenCandidate`) — while the
**modality** (the affordance buffer, the continuation predicate, the resume routing) is a delivery-mechanism
concern kept in infra. So we **"dress up" each use case as a conversation** with a thin *infra* handler
(`Conversation { AffordanceKind kind(); void resume(Command, Affordance); }`) declared in the composition
root (the §6 ad-hoc-`new` convention, *named* — not anonymous-in-`@Bean` — so it is testable, grows a state
machine for >2 steps, and can share a base), and we let the **DI container be the resumer map**:
`ConsoleSession` injects `List<Conversation>` and matches the armed `kind()`, instead of a hand-maintained
`kind→useCase` table that would duplicate wiring the container already holds. Each handler **looks its use
case up from `ApplicationContext` per `resume`** — the established prototype-pull idiom (§6, `getBean` over
`ObjectProvider`), because a singleton handler that *captured* its prototype use case would silently defeat
the scope (scope is freshness *per lookup*; a `List<Conversation>` is injected once). The cast-and-call
factors into an `AbstractSelectionConversation` (concretes vary only the use-case method), mirroring
`AbstractSelectTargetSubcase` (§4) and emerging at the second conversation — which, implementation revealed, is
**`take`, not `drop`** (the two-second-instances note below). The `continuedBy` predicate stays inline in the
dispatcher until conversation #3 (one continuing on something other than a bare number) — staged emergence, so
a handler carries only `kind()`+`resume()` until then.

**Why not a *core* `Conversation` the input ports implement.** `[thread #4]` The tempting unification —
`*InputPort extends Conversation`, `resume` on the use case — was **rejected**: a *generic* `Conversation`
must speak the routing vocabulary (`Command`), dragging the parser's delivery types into `core`; relocating
`Command`/`AffordanceContext`/a `@ConversationKind` annotation inward to satisfy ArchUnit only *passes the
proxy while defeating it* (§1). The device-neutral conversation vocabulary the core needs already exists —
the converging interaction methods and their **primitive** parameters (`int ordinal, List<String>
offeredTokens`); a core `Conversation`/`Command` type would be the reflexive envelope DTO + parallel
hierarchy the methodology rejects (clean-ddd-core §8, applied on the input side), and routing would *still*
need the active-conversation identity, which is infra session state. DCI agrees: the Context coordinates the
interaction; it never makes domain participants speak the UI's input format. (Promotion candidate, flagged
not promoted: *model a use case as a conversation's substance and its modality — affordance, continuation,
resume routing — as a delivery-mechanism concern; dress the use case as an infra conversation handler at the
composition root and let the DI container be the resumer registry; never give the core a `Conversation`
interface, which would import the delivery vocabulary the core excludes.*)

**Two different "second instances", in two different PRs — the finding `take` forced.** `[thread #1]` `[thread #4]`
The plan above (and issue #55's first draft) put *both* shared abstractions at `drop`. Implementing `take`
corrected it: there are **two distinct "second instances"**, and they fall in different PRs because they
generalize different axes. The **conversation dispatcher** generalizes *"which dialogue does a bare number
resume?"* — `examine` is the first number-continued dialogue, **`take` is the second**, so kind-routing and
`AbstractSelectionConversation` are forced *at `take`* (without them, a number after `take rusty` would wrongly
resume `examine` and *describe* the item instead of taking it). The **`select` Template-Method base** (§4)
generalizes *"where do candidates come from?"* — `examine` is the first provisioner (scene ground), `take`
*reuses* it, so the base waits for **`drop`** (the second *provisioner*, an inventory). Same "mint the
abstraction at the second instance" rule, two different counts, two PRs — the lesson being that **"second
instance" is meaningful only relative to the specific axis being generalized**; lumping two axes under one
feature ("drop forces the shared abstractions") miscounts both. Two ripples the dispatcher's arrival forced,
both at `take`: `SelectTargetPresenterOutputPort` lost `presentNoPendingSelection` — with the
container-as-resumer-map the console resumes a selection *only when one is armed*, so an empty offer can no
longer reach the subcase as a player action; it becomes a **precondition throw** (a wiring fault routed to the
catch-all), *not* a deleted case (deleting it would let an empty offer mislabel as `presentNoSuchOption`). And
the wiring grew a **startup completeness assertion** — every `AffordanceKind` must have a `Conversation` bean —
so a kind with no handler fails fast at boot rather than silently dropping a pick at runtime. (Promotion
candidate, flagged not promoted: *"emerge at the second instance" is per-axis — one feature can be the second
instance of one abstraction and merely the first reuse of another; count per abstraction, not per feature.*)
`drop` then closed both counts: conversation #3 (`DropConversation`) *confirmed* the dispatcher — one new kind
and one handler bean, with the dispatcher and its startup completeness assertion untouched — while provisioner
#2 extracted the select base (§4); each abstraction earned its keep on its own axis, exactly as counted.

**Rich dialogues ahead: routing never needs domain state — arm-time completeness.** `[thread #4]` The worry,
examined ahead of any NPC dialogue existing: a quest offer or a shopkeeper haggle seems to need *domain* facts
(player stats for chance rolls, time of day, quest stage) "when deciding how to forward the next line to the
next interaction" — and the primary adapter has no access to the domain layer, while input ports expose only
`void` interactions. The worry conflates two decisions the §4 semantic/modal split already separates. *Intent
attribution* — which dialogue is this line answering? — is the router's job, and its only legitimate inputs are
the parsed intent and the armed affordance. *The dialogue's next move* — given charisma, the hour, a dice roll,
what happens? — is the use case's, made **behind** the input port as branch-and-present checkpoints (the
persuasion roll happens inside the interaction, `Dice` being a domain service per §10; success and failure are
two presented outcomes, each arming the mode differently). The reason the router never needs a domain fact is
**arm-time completeness**: every domain-dependence of *future routing* is compiled into the affordance **at
presentation time** by the previous interaction — which has full domain access — and pushed outward through the
arming channel (`presentAmbiguousTarget` → the presenter flattens and arms). Routing is then a pure function of
(last-afforded, player input); domain evolution between arm and resume is absorbed by the resumed interaction's
re-validation (the select subcase re-provisions live), so the router attributes *intent* and never adjudicates
*legality*. As a rule: **route on player-supplied facts and armed affordances; branch on domain facts — when
routing seems to need a domain fact, a prior interaction must convert it into an armed affordance; the router
never asks.** The rejected escape hatches are all return channels: a status/query method beside the void
interactions is the `Result<T>` anti-pattern reborn; a core dialogue-state type read by the adapter through a
driven port *before routing* is controller-as-orchestrator ("chaining use cases from controllers"), and "which
interaction next" is exactly the routing vocabulary the core excludes (the argument that killed the core
`Conversation`, above). The load-bearing precedent is HATEOAS: presenter-armed mode = server-embedded links,
`AffordanceKind` = link relation, opaque tokens = opaque URIs, re-validation = answering a stale link with 410
Gone — and *conditional links* (an option offered only when domain state permits) are computed server-side and
shipped outward; a client computing link availability itself is the anti-pattern the style exists to forbid.
(Ink/Yarn dialogue engines are the game-native twin: conditional choices are evaluated by the engine against
story variables when the choice set is *built*; the host loop renders choices and returns an ordinal —
literally `playerTakesChosenCandidate(ordinal, offer)`.) (Promotion candidate, flagged not promoted: *a
multi-interaction conversation's router routes on parsed intent and armed affordances only; the core steers
routing by exporting affordances at presentation time — arm-time completeness — never by being queried;
staleness is absorbed by re-validation in the resumed interaction, so the router attributes intent and never
adjudicates legality.*)

**The affordance payload may grow — but only in channel vocabulary, and only as data the core computed.**
`[thread #2]` `[thread #4]` Rich dialogues will stretch the payload beyond `(kind, tokens)`: **per-choice
routing tags** (one menu whose choices designate *different* user goals — ask lore / trade / threaten — each
flattened to its own kind+token at offer time; a rich conversation is a *mode session spanning several Cockburn
goals*, not a use case — the kind↔use-case 1:1 of examine/take/drop is an accident of three conversations that
are all variations of one designation step), **accepted-answer grammars** (a yes/no prompt, a state-an-amount
haggle — HAL-FORMS shipping the field schema along with the link), **exclusivity** (a dialogue that may *veto*
departure captures input, vim-insert-style: while armed, `look` routes *into* the dialogue as "player tries to
leave" and the use case adjudicates veto-or-release in one dispatch), and eventually a **mode stack** with a
focus policy. None of this puts business in the adapter *provided the discriminator holds*: the payload's
content is **computed inward and transcribed outward**, and the adapter's machinery is **generic over
conversations** — the browser proof (forms, field types, modal windows: enormous machinery, zero business logic
of any site it visits, because everything it enforces arrives as server-computed data). Four tests.
*Transcription, not computation:* one present method ↔ one fixed, deterministic arming effect — or, once a
converged outcome has divergent continuations (counter-offer vs. final offer), an explicit affordance VO handed
through the present call (the clean-ddd-core "interaction-shape decisions belong in the use case" rule applied
to affordances); the VO names WHAT is afforded in Cockburn vocabulary (accept / raise / walk-away), never WHICH
method to call, and a presenter that inspects domain objects to *choose* what to arm has crossed the
humble-presenter red line. *Matching, never evaluation:* infra asks only "does this line's shape fit an armed
grammar, and which entry does it select?" — the router accepts any well-shaped `45`; only the use case may
refuse it for reputation reasons; a router that rejects a *value* rather than a *shape* has become a
semantics-aware policy engine. *Channel vocabulary only:* §1's second-adapter test, element by element —
per-choice tags = a page's links, grammar = form field types, exclusivity = a modal dialog, stack = window
focus, all with GUI analogues; "patience" / "price" / "stat threshold" have none, and a payload field that
wants one is the signal to mint or extend the aggregate and degrade the token back to a correlation id (the
token-discipline above: relay-only, operation-free). *Policy travels as data, mechanics stay generic:* whether
a guard's challenge *preempts* a shopkeeper's offer is a domain fact — precedence and exclusivity are declared
per affordance by the arming interaction, never an infra rule table ranking NPCs; and the modality vocabulary
stays small and **closed** (pick-from-menu, yes/no, name-a-thing, state-an-amount, say-a-line, walk-away),
composed by authored content, a new shape being a deliberate code change. Lifecycle labour is unchanged:
presenters **arm and re-arm only**; abandonment-clear stays with the dispatcher (the §4 rejection of
presenter-side clearing stands — clearing keys on input intent, which presenters cannot see). Enforcement is a
test discipline more than an ArchUnit rule: the affordance VO is asserted field-by-field in *use-case* tests
(the decision is pinned where it is made), and dispatcher tests stay parameterized over kinds — a
per-conversation test appearing in the dispatcher suite is the smell detector. (Promotion candidate, flagged
not promoted: *an affordance payload may grow arbitrarily rich without business leaking into the adapter iff
its content is computed by the core and transcribed by presenters, the adapter only shape-matches and routes,
every element passes the second-adapter test, and policy rides the payload while the machinery stays generic
over conversations.*)

**Amendment — the one field the core did not compute: a modifier the player typed (#124).** `[thread #2]`
`[thread #4]` `take 2 coin` with copper and silver coins on the ground offers a menu, and the pick must still
mean "two". The paragraph above says the payload is computed inward and transcribed outward by presenters, and
the count fails both halves. The core never computed it: the player typed it. And no presenter that arms the
menu ever sees it: the menu is presented by the shared `select` subcase, generic over six consumers, which
never receives a count. Three ways were weighed. Threading the count through `select` (input port and
`presentAmbiguousTarget`) would force a value on a generic port that only two of its consumers use. Letting a
menu pick take one would lose the player's quantity silently. The chosen way is an **input-side echo**:
`ConsoleSession` writes the typed count to a slot on `AffordanceContext` *every time* it dispatches a counted
designation, *before* the call, and `offer` copies it into the `SelectionAffordance` the presenter arms.
`clear()`, which the dispatcher already calls before every dispatch, resets it to 1, so a count never outlives
its line. Two properties keep this from becoming a controller decision. The write is unconditional and
precedes the call, so the controller never reads what the use case did (no branching on a result, unlike a
"stamp the menu if one was armed" variant, which was rejected for exactly that). And the value is relayed,
never evaluated: the resumed interaction asks the live pile whether it holds that many. The second-adapter test
passes: a web form keeps a field's typed value across a re-render. So the rule above is refined, not broken:
*presenters arm only what the core computed; a modifier the player typed with a designation is echoed by the
input side, written unconditionally at dispatch and read only to relay.* The same line of reasoning placed
inflection in the parser: with a count above 1, the last word of the target loses one trailing `s`, the
article-stripping precedent (§13), because "coins" is grammar around the designation "coin" that the domain's
substring match should never have to know. (Promotion candidate, flagged not promoted: *a continuation buffer
may carry player input alongside core-computed data iff the driving side writes it unconditionally before the
call and nothing on the driving side reads it to decide.*)

**Conversation identity: the subject aggregate's id — minted by the domain, relayed by the mode, never spoken
by the player.** `[thread #1]` `[thread #3]` `[thread #4]` Two same-kind conversations pending at once
(fighting two NPCs, each mid hit/retaliate exchange) force the question: under which identifier do the armed
affordances live, and how does it travel between turns — the terminal has no hidden input, and a player cannot
be asked to retype a UUID per command. Three separations dissolve it. *What the id is:* **a conversation earns
an identifier at exactly the moment it earns an aggregate — and it is the same identifier** (the fight's mode
entry is keyed by the fight aggregate's id, or `(kind, subject)`); infra never mints identity (§2/#53) — the
interaction that *opens* the fight creates the aggregate, the model minting its id; the terminal outcome that
ends it closes it; the mode entry only caches the id between the two, its lifecycle shadowing the domain's.
Whether two same-kind conversations with one counterpart may coexist is a **domain invariant** on the aggregate
("at most one open negotiation per player–counterpart pair"), never an infra key-collision problem. Corollary:
**an affordance may outlive foreground focus only if it is aggregate-backed** — a suspended mode entry must be
re-armable from persisted domain state, which a pure-ephemeral offer (examine's menu) can never be; so
ephemeral disambiguations stay single-slot and die on focus loss, exactly as today, and plurality is reserved
for conversations whose substance the domain remembers. *How it travels:* by the existing relay, never through
the player's fingers — the presenter flattens the aggregate id to a token as it arms; the mode stores it; the
**router attaches it** when dispatching inward (ordinal + offer + subject token, all values, dependency
rejection intact); the resumed interaction reconstitutes the id at the gate and re-validates against the live
aggregate (the goblin fled between arm and answer → an honest "no longer" outcome). The web's hidden input
solves *transport across a stateless protocol*; this session is stateful — **the mode is the hidden input**,
held on the system's side of the conversation. (A future networked front-end would make wire-level correlation
ids that adapter's private transport concern — still never the core's.) *How the player designates:* in
ubiquitous language or by focus, never by identity. Explicit: `hit orc` — the fragment resolves *in the core*
against live candidates (the select-subcase pattern; combat targets are the second candidate *type*, arriving
on schedule to force the deferred `<C, T>` generalization of §4). Implicit: a bare `retaliate` or `2` goes to
the focused entry — top of stack = most recently presented = what the player is looking at; the terminal is a
linear medium, so **recency is the shared coordinate system** between the player's mind and the mode stack (the
web multiplexes concurrent conversations *spatially*, in tabs; a terminal multiplexes them *temporally*, by
focus — MUDs' forty-year-old answer: current-target focus plus explicit naming, ids never surfaced). An
under-determining bare command (`hit` with two fights open) is answered by machinery already built: present the
ambiguity menu, arm it, resume by ordinal. (Promotion candidate, flagged not promoted: *conversation identity
is the conversation-state aggregate's own id — minted by the domain when the conversation opens, cached by the
mode, attached by the router, re-validated by the resumed interaction; the player designates by ubiquitous
language or recency-focus, never by identifier.*)

**Semantic dialogue state: capture-at-offer, checkpoint grain, decay by derivation, mode-as-projection.**
`[thread #3]` Four disciplines keep a dialogue aggregate honest, each pinned by the failure it prevents.
**Capture-at-offer:** an offer whose generation consumed dice, stats, or the hour (a stochastically-rolled
bonus haggle option) is written into the aggregate *in the transaction that decides it* — otherwise save/reload
re-rolls the odds, and the resumed interaction's re-validation has no live state to validate the pick against;
the numbered menu's *form* (ordering, numbering, styling) stays presentation, but its *content*, once
stochastically or temporally decided, is a domain fact. **Checkpoint grain:** the aggregate persists
domain-meaningful checkpoints (quest offered, counter-offer standing), never keystrokes — per-line writes buy
`@Version` churn that manufactures *false* optimistic conflicts; abandonment and quit collapse to the last
checkpoint, by authored design. **Decay by derivation:** offer expiry and NPC patience are persisted *anchors*
(`expiresAt`) compared against the clock inside the *resuming* interaction — never background mutation of the
dialogue aggregate, or the player loses optimistic races to a metronome; ticker writes stay reserved for
genuine NPC decisions, where a lost race *is* the truth (the `presentItemGotAway` shape, §5).
**Mode-as-projection:** the mode is a *cache of the last presentation*, rebuilt only by presenting again —
which obligates a session-start (or scene-entry) system-actor interaction (a sibling of `systemGreetsPlayer`)
to load pending dialogue checkpoints and *re-present* them, its presenter re-arming the mode; without that
named component a persisted negotiation is durable yet unreachable — a soft-lock. Operational litmus: **kill
the terminal mid-dialogue — anything lost that the domain should remember was mis-homed in mode state.**
(Promotion candidate, flagged not promoted: *dialogue state splits by lifetime under a crash test — domain
checkpoints in an aggregate, captured at decision time and expiring by derivation; the mode a re-armable
projection of the last presentation.*)

**The one doctrinal amendment rich dialogues will exact — and this section already reserved it.** `[thread #4]`
Consequential abandonment (the player types `look` mid-haggle and the shopkeeper *takes offense*) cannot fire
an inline abandonment interaction on the way to dispatching `look` — that is a second dispatch in one turn,
against the internalized-dispatcher invariant above. The default is therefore consequence-at-offer-time plus
lazy materialization: the offense/expiry is a domain fact, written when the offer was made, read on the
dialogue's next touch. The *immediate* reaction beat (the shopkeeper snaps as you turn away), nested-dialogue
pops needing a re-prompt, and NPC-initiated interruptions arming the mode from a background thread are all
members of exactly the "family of system-issued signals" whose arrival the `WelcomeCommand` deferral above
names as the trigger for redefining `Command` as a unit of work with two producers — each dispatched on its
*own* turn, so one-dispatch-per-turn survives restated per unit of work rather than per read line. Until that
family arrives, no background actor's presenter may write the mode buffer (the `AffordanceContext`
thread-confinement note is the recorded revisit trigger), and the single-slot buffer stands.

**The ephemeral pole realized — blackjack: a conversation whose substance is a value in flight, and the
aggregate deliberately withheld.** `[thread #1]` `[thread #4]` Where `examine`/`take`/`drop` demonstrated the
modal machinery around a thin generic dialogue, the blackjack mini-game (#72) is the substance demonstration:
a genuinely multi-interaction user goal with an arc — sit down (deal) → hit-me rounds → stand → settlement —
whose every semantic step and outcome stripe lives in one use case, `PlayBlackjack`. The pivotal decision is
what its between-interaction state *is not*: an aggregate. The tempting ontological argument ("a round is not
a thing, it's something happening") does **not** hold — `Reservation`, `Order`, `Claim` are all reified
happenings-with-obligations — and the honest discriminator is the crash-test question: *does the domain owe
anyone memory of it?* A no-stakes tavern hand, abandoned, leaves zero residue, and "you left the table, the
dealer sweeps the cards" is an authored **domain rule** that makes ephemerality honest — the litmus passes
*by rule*, not by omission. So the round is a **position, and positions are values** (chess got there first:
FEN is a whole game-state as a value). What promotes a position into an entity is never its transition logic
— an immutable VO with `playerDraws()`/`dealerPlaysOut()` transitions *is* a state machine — but **identity
plus a custody obligation**; stakes are therefore not a scope cut but *the* aggregate trigger, and the
upgrade is non-destructive: the future aggregate would *wrap* the position VO as its state, not replace it.
Until then the state **circulates** through the existing one-way loop — mode buffer →(controller relays it
in as a value)→ interaction →(computes the next position)→ presenter →(arms the buffer as it renders)→ mode
buffer — so the **presenter-arming channel is the state write**, interactions stay `void`, and unidirectional
flow is untouched. The payoffs compound: the use case holds **no persistence and no transaction port** (the
thinnest orchestration after `Guidance`); capture-at-offer is realized *inside a VO* (the deal captures the
shuffled deck, so the stand's whole dealer playout consumes **zero entropy** — pinned by a test asserting the
strict `ScriptedDice` is never touched); and the unit tests need no repository mocks at all — value in,
presenter capture out. Two Cockburn findings ride along: `playerExaminesGame` answers the "what is an
out-of-band stateless interaction?" question — it is an **anytime extension** (`*a.` "at any time, the player
may ask where the game stands"), kept on the input port for traceability — and it doubles as the re-arm path,
satisfying mode-as-projection through a player-initiated interaction. The dealer is a **persona executed by
the system**, not a secondary actor (NPC-initiated interaction stays deferred with the system-signal family),
and the playout resolves synchronously per the combat converse-boundary rule: after `stand`, the settlement
*is* the outcome the player needs. Finally, the cards subdomain is Evans' generic subdomain made structural:
kept in-module but ArchUnit-confined (production classes only — a *positive* dependency rule must exclude
tests) to itself + `dice` + the model root + JDK, so the package **cannot name a `PlayerId`** — the round is
anonymous by construction, and the binding of *this* hand to *this* player exists only in the armed mode
entry. The "temporary contractual binding hanging in the air" is literally the mode entry; with stakes it
would graduate into the aggregate. (Promotion candidate, flagged not promoted: *a conversation's
between-interaction state is an aggregate only when the domain owes memory across interruptions — value +
identity + custody obligation; absent the obligation it is a position (a value) circulated through the
presenter-arming channel, the ephemerality made honest by an authored forfeit rule, and the aggregate is
withheld until a stake forces it — whereupon it wraps the position VO rather than replacing it.*)

**Opacity replaces minimality when the payload *is* the state — and the lifecycle vocabulary grows
completion-disarm and `continuedBy`.** `[thread #4]` Parking a whole `BlackjackRound` in the
`AffordanceContext` looks like a violation of the token discipline ("relay-only tokens, primitives inward")
until the two rules are scoped by what the buffer holds. **Token-when-correlating**: a durable domain source
of truth exists, so the buffer carries a pointer, re-validated live on resume — the selection dialogues.
**Envelope-when-ephemeral**: the domain deliberately remembers nothing, so the buffer carries the state
itself, sealed — and the discipline that makes this safe is **opacity**, not minimality. "Primitives inward"
governs *player-authored* input, which is untrusted and must pass the construction gate; the envelope is
**system-authored, valid by provenance** (§3's provenance rule applied to the arming channel), never touched
by the player's fingers, so no gate applies on the way back in. The §9 payload tests all pass *precisely
because* the shell never opens it: the router shape-matches command types and kind only; the one narrowing
cast lives in the conversation handler (`(BlackjackRound) ((EphemeralAffordance) affordance).getPayload()` — the `SelectCommand` cast's
twin); a shell that *read* the round to route would fail transcription-not-computation on the spot. This
*scopes* rather than repeals the earlier "a payload field wanting domain semantics is the signal to mint the
aggregate and degrade the token" — that guidance presumed a domain source of truth to correlate against. The
in-JVM envelope rides as a plain object reference; a string codec is the *wire-ready* variant for a future
networked front-end, deferred — noting the trap recorded for that day: the envelope holds the hole card and
the deck order, so **client-held** conversation state would be a cheating vector needing sealing, whereas our
mode is held on the system's side of the conversation. Two lifecycle refinements landed with it. *Presenters
arm, re-arm — and now disarm on terminal outcomes*: the **completion-disarm** is as deterministic a
transcription as the arming (one present method ↔ one fixed arming effect — settlements clear, live hands
re-arm), and remains distinct from the dispatcher's **abandonment-clear**, which for an ephemeral dialogue
*is* the forfeit; uniform abandonment also protects the single slot (a mid-hand `take rusty` cannot evict the
envelope with its menu, because the non-continuing command forfeits the hand *before* any menu arms). And
`continuedBy` **landed on exactly its reserved trigger**: blackjack is the first conversation continued by
verbs rather than a bare number, so the continuation predicate moved out of the dispatcher onto the
`Conversation` (the mode object), with a bare-number `default` keeping the selection family untouched; the
dispatcher is now fully generic — armed handler gets first crack, refusal falls through to abandonment plus
normal dispatch. The `hit` verb collision dissolved into two shape-decisions, each in its rightful owner: the
**parser** splits the verb by token shape (bare `hit` and the idiomatic `hit me` are card talk; any other
remainder designates a combat target — parsing *is* the adapter's job), and the **kind-gated first crack**
keeps a stray table verb from resuming anything unarmed (it folds into guidance, the stray-number precedent).
(Promotion candidate, flagged not promoted: *the affordance buffer's currency splits by whether a domain
source of truth exists — a correlation token when it does, an opaque state envelope when the conversation is
deliberately domain-ephemeral; opacity to the shell, not payload minimality, is the load-bearing discipline,
and the presenter's completion-disarm joins arming as a fixed transcription, distinct from the dispatcher's
abandonment-clear.*)

**The two disciplines became *structural* — a sealed `Affordance`, and the buffer slimmed to a holder.**
`[thread #4]` The token-vs-envelope split above was first carried by a *single* `Affordance(kind, tokens,
payload)` record with exactly one of `tokens`/`payload` populated per family and the other empty — a
co-existing-nullable-fields shape enforced only by convention. That is precisely the anti-pattern §2 rejected
for `Item.location` (a nullable `holder` beside a `SceneId`, an XOR the constructor must police), and the fix
is the same lesson at its second instance: `Affordance` is now a **sealed interface** —
`SelectionAffordance(kind, List<String> tokens)` | `EphemeralAffordance(kind, Object payload)` — so the XOR is
*structural* (one carrier or the other, never both, never neither), each family's field stays compile-time
typed (the selection handler reads `List<String>` with **no unchecked cast**; only the ephemeral handler
narrows — `(BlackjackRound) ((EphemeralAffordance) a).getPayload()`, the `SelectCommand` cast's twin), and a
future third family is an unforgettable new `permits` entry rather than a fourth nullable slot. Two
consequences fall out. `AffordanceKind` — **renamed from `SelectionKind`**, which *lied* (`BLACKJACK` was never
a selection but the ephemeral family) — is **freed to be a pure routing key**: it no longer implicitly signals
*which field is live* (the subtype now does), so the discriminator the affordance carries and the payload
discipline are orthogonal, and the rename also de-overloads the `select*` vocabulary (`SelectCommand`,
`SelectionAffordance` stay genuinely about selection). And `AffordanceContext` collapses to a **pure
single-slot holder** (`offer`/`arm`/`current`/`clear`): its old projection accessors `kind()` / `currentOffer()`
merely mirrored the value's fields and were redundant once `current()` returned the affordance whole and the
handler received it as a value (`currentOffer()` was in fact production-dead). The §9 "two payload disciplines"
finding is unchanged in substance — it is now *enforced by the type system* rather than narrated over a
half-empty record. (Promotion candidate, flagged not promoted: *when a carrier serves two families with
disjoint fields keyed by a discriminator, seal it into one subtype per family rather than a single record with
per-family-empty fields — the §2 sealed-over-nullable ruling applies to delivery-mechanism carriers too; the
discriminator is then freed to be a pure routing key.*)

**The buffer's currency has a second axis — the counterparty's animation decides the state's home.**
`[thread #1]` `[thread #3]` `[thread #4]` The token-vs-envelope split above discriminates by *custody* (does
the domain owe anyone memory of the conversation). The haggle and quest-dialogue explorations surfaced an
**independent second test: who animates the counterparty.** A *persona* executed inside the player's own
interaction (the blackjack dealer) leaves the conversation single-threaded, and the envelope is legal; a
*ticker-animated actor* (a hostile fighter, a shopkeeper who counteroffers on his own clock) makes the
conversation two-writer, and its state must be a **versioned aggregate**, the buffer degrading to the
correlation token the token discipline already prescribes. Either test alone forces the aggregate — blackjack
fails both; a haggle passes the animation test regardless of stakes. The reason the envelope cannot simply "go
cross-thread" is that its safety rests on exactly two preconditions — **single writer** and **shell opacity**
— and a second animated actor breaks both at once: the counteroffer is a read-modify-write on the envelope
(`volatile` cannot express it), and whatever arbitrated two actors' concurrent updates would have to *read*
the payload — infrastructure doing domain arbitration, the exact thing opacity exists to forbid. The
methodology's home for two-actor shared state already exists (aggregate + `@Version` + narrow transactions,
§5), and combat is the standing proof: a genuinely multi-threaded player↔NPC conversation with no envelope and
no ticker-side buffer writes — only the synchronous outcomes arm `HIT`; the async outcomes narrate above the
prompt. This also reveals `AffordanceContext`'s thread confinement as **semantic, not incidental**: arming is
a *speech act* — it fixes how the player's next line will be read — and "the armed affordance is what the
player is looking at" can be maintained only by the input thread (a ticker re-arming mid-keystroke makes an
ordinal resolve against a menu the player never saw: a semantics race no lock fixes). `GameLifecycle` is the
degenerate corner where a cross-thread write is safe *by construction* — monotonic, one bit,
interpretation-free: whatever the next keystroke was going to mean, the game ends. So the recorded revisit
trigger (above) sharpens: when the system-signal family arrives, an NPC-initiated arm must ride its *own
dispatched turn* (the two-producer `Command` shape), serialized into the input beat — never a concurrent
buffer write — and the async side never renders positional menus (numbering is safe only in the beat that
arms it). Three holders, three contracts: `AffordanceContext` carries next-line *interpretation*
(input-thread-confined, forever); `GameLifecycle` carries a terminal *control signal* (cross-thread,
monotonic); the aggregate carries two-actor *evolving state* (any thread, the database arbitrates). The rule
predicts shapes before building: the haggle is **combat-shaped** — a `Negotiation` aggregate; the animate
policy's stance ladder *queries* the open negotiation (a query, never a duplicated flag on `Npc` — a second
copy of a relationship is denormalization drift); the policy rolls only the *tempo* die and the command
carries only the subject id, because a live contested aggregate cannot be pre-decided from a snapshot the way
a wander's static exit can — content is computed at execution against fresh state. The quest dialogue is
**blackjack-shaped** even though the quest-giver is a real `Npc`, because *during the dialogue* the NPC is a
persona: replies are computed from the authored graph inside the player's own interaction. Corollary of that
shape: an envelope conversation is **invisible to the tick** (its state lives in the terminal's memory), so
it cannot pin its counterpart — the world may move under it, absorbed by lazy staleness (each resume
re-validates the interlocutor; the vanished-hermit outcome is `presentTargetNoLongerAvailable`'s kin). Wanting
the world to *respect* a conversation is itself the signal its state has outgrown the envelope. (Promotion
candidate, flagged not promoted: *a conversation's between-interaction state is homed by two independent
tests — custody (does the domain owe memory) and animation (does a second actor write); either forces a
versioned aggregate and degrades the mode buffer to a correlation token; the mode buffer itself is
input-thread-confined semantically — arming fixes the next line's interpretation — so cross-thread holders
are legal only for interpretation-free, monotonic signals.*)

**The third pole — a standing offer is a fact, not an event, and a conversation over facts has no state to
home (the inn, #115/#117).** `[thread #1]` `[thread #4]` The first NPC trade was specified as a multi-turn
conversation: the player talks to an innkeeper, who offers a room for the night; the player may walk off and
do other things; later she accepts, pays, receives a key, and a locked way opens. The script reads as a
*pending offer awaiting acceptance*, and the two tests above stand ready to home that state (an envelope if
nobody owes memory of it, an aggregate otherwise). Neither is needed, because the premise is wrong: **a
fixed-price offer is not *made* by the talk, it is *revealed* by it.** The ware and its price are authored
facts of the NPC (`offers:`, copied onto the instance like `sayings`), standing whether or not anyone asks: a
shop sign, not a speech act. Acceptance therefore resumes nothing. It is a self-grounding act of a different
user goal (`rent room`, `buy bread`): valid for a player who never talked, grounded in the scene like `take`,
and re-validated against live state like every other designation. The "conversation" decompresses into two
independent interactions with no memory between them: **Talk** (the parley goal: the pitch plus the wares,
arming an ordinary ephemeral selection menu which dies on focus loss) and **Buy** (the trade goal). The
custody test passes vacuously (the domain owes no memory of "she offered", since the offer never stopped
standing), and so does the animation test (the keeper is a real `Npc`, but a sale writes nothing of hers).
This is the degenerate third pole beside the envelope and the aggregate: **no between-interaction state at
all**. The discriminator against the haggle is exact, and it is capture-at-offer read backwards: a
counter-offer is *decided at a moment* (dice, stats, the hour), so it must be captured, and captured state
needs a home; a standing price was decided by the author, so there is nothing to capture. *Before homing a
conversation's state, ask whether what was "offered" is an event or a fact.* Building it confirmed the
design without amendment: Buy (#119) and Talk-shows-wares (#121) are two interactions with no memory between
them, and the whole scripted conversation (talk, walk away, come back with coins, pay, pass the locked way)
runs on no state but the ephemeral menu, which any other command drops. The §12 falsifier
stays ahead: this is not the haggle, and its ease shows only that the cheapest shape was available, not that
a sequenced negotiation will stay free of a status enum.

**What a real NPC costs the trade, and what it does not.** `[thread #3]` The interlocutor is a world `Npc`,
not a system persona like the blackjack dealer, so the world may move under the trade: between the talk and
the purchase the keeper can be struck, turn hostile or be slain, and a mobile vendor can walk away. Nothing
pins her, by the corollary above (wanting the world to respect a conversation is the signal that its state
has outgrown the envelope), and here there is not even an envelope. The whole absorption sits in what Buy
*provisions*: its candidates are the offers of the peaceful, living NPCs in the player's scene, so an absent,
hostile or dead vendor simply offers nothing, and a stale menu pick meets the selection dialogue's existing
"no longer available" outcome. Hostility outranks commerce for the reason it outranks eloquence (§13, the
`talk` record). Livelier vendors (hawking on the tick, eviction at dawn) are NPC decisions which ride the
ticker later, never conversation state.

**The first cross-goal arm, with per-choice tags still deferred.** `[thread #4]` Talk's menu is resumed by
Buy: for the first time the interaction which arms and the interaction which resumes belong to different
summary goals. Arm-time completeness covers it unchanged (Talk's presenter flattens the tokens, Buy
re-validates them), and it is the first concrete step towards the "mode session spanning several Cockburn
goals" predicted above. The per-choice routing tags are *not* introduced with it: with one kind of offer,
every choice designates the same goal, so the affordance kind still maps to one use case. The tag arrives
with the second kind of offer (a quest), counted per axis like every other abstraction here. The build
(#121) is the evidence for arm-time completeness: the cross-goal arm cost one presenter method and one
renderer method, and nothing in the router (no new kind, no new conversation, no dispatcher change). It
also sharpened what a kind names: the **resuming** conversation, never the arming use case. `BUY` is armed by
two goals (an ambiguous `buy`, a vendor's wares shown by `talk`), and a `TALK` menu resumed onto a vendor
re-arms as `BUY` in the same turn, because the router never clears after a resume and arming replaces.

**A ware is not the item it delivers.** `[thread #1]` The player rents *a room* and receives *a key*. The
offer therefore has its own authored name, which is what designation by description matches, and its own
identity: the vendor's id plus the offer's ref, the first composite selection token. The delivered item is an
opaque handle on the offer (`itemRef`, the `corpseRef` precedent), checked once at the initialization gate and
so valid by provenance at the sale (§3). Naming the offer after its item would have made `buy key` the phrase
for renting a room, and it would break at the first ware which delivers no item at all (a service, a quest).

**Money and delivery without new structure.** `[thread #1]` Coins are ordinary items flagged `currency`, one
item one coin; a price is a count of them; paying *consumes* the coins; the delivered item is *minted* at the
sale from its authored template (the corpse-blueprint pull, §3). Each is the choice which mints no concept
ahead of a use case which reads it. A balance on `Player` would be a second custody structure beside the
inventory, which already carries coins as things one can find, drop and loot. Moving the coins *to* the
keeper, or the key *from* her, needs an NPC inventory (and a stock which can run out) that no interaction
reads yet: deferred until one does (a till to rob, a limited stock). The plain `int` price and the single
currency are the same deferral: a `Price` value object and denominations wait for behaviour. Wares are
restricted to portable non-containers so that the mint is one template with no contents to roll.

**The candidate of a sale is a pairing, and the pairing owns the token (#119).** `[thread #1]` `[thread #4]`
The selection dialogue asks a candidate two facts: whether a fragment designates it, and whether a token is
its identity. An `Offer` can answer neither alone. Its ref is unique only within its NPC, and it does not
know its NPC (it is a value copied from an authored template). The candidate is therefore `StandingOffer`,
the offer as it stands at a vendor: it matches on the offer's name and flattens to `npcId:offerRef`. The
token's grammar lives on the type which owns the identity, as `ItemId.asString()` does; the select concrete
only calls its shape gate. The reading of the stance stays out of the model: `Npc.standingOffers()` returns
a hostile NPC's offers too, and the provisioner drops them, as `talk` reads the same stance in the use case.

**No repeat-sale guard: a guard is stock, counted per customer (#119).** `[thread #1]` Three rules were on the
table, each a guess from one ware. "The buyer already holds an item which opens the same lock" is silent for
bread and for any unique ware which is not a key, and it puts a lock rule into the trade goal. "The buyer
already holds one like it" needs template provenance on `Item`, which instances deliberately do not carry,
and it is the rule which is wrong for bread. A per-offer `once` flag is the offer kind phase 2 left out. All
three are a stock of one per customer, and stock is deferred until an interaction reads it. The cost of
having none is bounded by decisions already taken: a second key is inert because the lock is derived, and
coins are finite. The guard arrives with the second ware whose repeatability differs, or with the first
duplicate which has a consequence.

**An empty market is not a stripe (#119).** "Nothing for sale here", an unknown ware and a hostile vendor all
end in the selection dialogue's "no such target", rendered "Nobody here offers …", which is true of all
three. Telling them apart would cost a second provisioning read in the use case, or a third outcome in a
skeleton four concretes share, for a distinction `take` does not make over an empty ground either. The
refusal which is Buy's own is the price: `presentNotEnoughCoins` tells the ware, its price and what the
buyer holds, because that is what she needs to decide her next step.

**`buy` and `rent` are one command (#119).** `[thread #4]` Verbs are delivery vocabulary, and the fact which
would tell these two apart (an offer kind: a good, or access for a time) is not in the model. Until it is, a
parser which refused `rent bread` would encode a domain rule the domain does not have.

**One adapter, one parse, a port per pull (#119).** The delivered item's template comes through its own port,
not through a widened corpse port. The two pulls share a file and a parse, which is the adapter's business.
They do not share a contract: each re-asserts its own gate rule as drift detection (a corpse is a container
with no ground spawn; a ware is a portable non-container), returns its own shape and serves its own use
case. It is the persistence gateway's shape applied to authored data: narrow role interfaces, one adapter.

**Licensed custody vs. structural secrecy — the hole card, and where information asymmetry between actors
lives.** `[thread #2]` `[thread #4]` The dealer's hole card must stay hidden while the hand is live, yet the
full round — hole card and deck included — must transit the presenter, because the presenter is the arming
channel and the single terminal export point. Keeping the secret out *structurally* breaks a load-bearing
property every way it is tried: a separate armer beside the presenter destroys "one present method ↔ one
fixed arming effect" (two channels to keep in lockstep); a redacted projection DTO per live view is the §8
parallel hierarchy — and the arming still carries the secret; sealing the envelope in-process is ceremony
(same trust ring). So the resolution is **license, split by signature**: the live-view methods name the
renderable arguments explicitly (`presentInitialDeal(playerHand, upcard, round)` — player hand and upcard
carry disclosure license; the trailing envelope is custody *without* license), while the settlement methods
license the whole round because everything is face up. The decision stack is Martin's own strata:
**information asymmetry between actors is a domain rule** — as much blackjack as stand-on-seventeen — and in
this game it is *fully derivable* from position and phase (player cards up; dealer's first up, second down
while live, all up at settlement), so no stored face-up flag exists: storing one would make illegal facings
representable (inverting the sealed-`Location` lesson) and poison `Card`'s value equality. The model owns the
derivation, the **use case licenses per outcome stripe**, the presenter transcribes — differentiation without
decision, humbleness intact (humble was never about *access*, only about *decisions*). Three refinements
bound the doctrine. *The license ladder:* positional license (signatures — today) → labeled license (facing
travels with the data; a generic card renderer enforces it uniformly) → structural secrecy (the face-down
card *replaced* by an opaque element); the rung is chosen by the **trust boundary**, not taste — within one
trusted ring license suffices; at a wire, structure returns (a client-held envelope is a cheating vector).
*The actors-diverge law:* presenter ports are per-actor viewports, so a second human actor forces two ports
and the asymmetry becomes structural *naturally* — single-player collapses two viewports into one channel,
which is exactly why license substitutes for structure here; **structure when actors diverge, license when
one channel serves one actor**. Multiplayer would also generalize presentation-is-terminal (the
single-`present*` rule is the single-viewport shadow of the real invariant: one outcome stripe, one
transcription per affected viewport) and make the *affordances* actor-relative too (your turn to hit; the
dealer waits) — and it is where Clean DDD's advantage over canon is sharpest, scoped honestly: CQRS read
models answer per-actor *queries*, but a return value has exactly one recipient, making the caller the
distributor of a command's outcome (the `Result<T>` anti-pattern generalized); N void presenter ports make
the *use case* the distributor — one decision, N transcriptions, each pinned in core. *The enforcement
gradient:* the use-case tests pin the license **grant** (the captured live-view arguments exclude the hole
card — a use case that drifted into licensing it fails in core, where the decision lives); the renderer's
**compliance** is convention plus review (no renderer tests) — enforcement weakening outward matches the
trust gradient, coherently, since the outermost ring holds the least decision content. One tripwire: the
round's Lombok `toString` includes the hole card and the deck — the license discipline extends to **log
surfaces**. Finally, this is the price tag on "remove the affordance": remove when free or cheap; when
removal would break a load-bearing structural property, fall back to licensed contract, record the trust,
and test the grant — §8's domain-objects-to-presenters relaxation was already this trade; the hole card is
its sharpest instance because the misuse would harm an *actor's game*, not the code. Emergence triggers, for
later: a `visibleToPlayer()` projection SEFF on the round when the visible face grows a third element (the
DTO-when-structure rule); stored facing only when a game makes flipping a *move* (an independent degree of
freedom), and then on a dealt-card placement wrapper, never on `Card`. (Promotion candidate, flagged not
promoted: *when a secret must transit a trusted channel, control the license, not the access — split the
signature into renderable arguments and unlicensed custody; the asymmetry rule is domain, the per-stripe
licensing is the use case's, the transcription is the presenter's; escalate the license ladder only at a
trust boundary, and expect the asymmetry to become structural by itself when actors diverge into their own
viewports.*)

**Parked: the string-envelope variant — deliberated, deferred by owner decision, shape agreed.** `[thread #4]`
The one asterisk the object envelope leaves on "primitives inward": `BlackjackConversation.resume` names a
model type (the `(BlackjackRound)` cast — legal, infra→core, license-disciplined, but a rider the showcase
must explain). The deliberated alternative encodes the round to a compact string (FEN precedent — a round
notation is legitimately the *lib's* competence, independently useful for save/replay/network later): the
buffer arms a `String`, `Affordance.payload` narrows `Object → String`, the whole terminal layer goes
model-free with no rider, and — the strengthening that emerged in deliberation — the **encode happens in the
use case**, not the presenter (the `ItemId`-flatten precedent is distinguished: there the presenter needed
the model to render anyway; here live views render only the visible arguments, so handing the round over
just to flatten it would be over-supply of the very object the license discipline guards). Live-view
presenter signatures become *(visible args + encoded string)* — which incidentally upgrades hole-card
custody to the ladder's labeled rung, mechanically. **The refusal that must survive any implementation:**
the string changes the carrier, not the provenance — a decode failure, like a busted round arriving, stays a
*wiring fault*; the decode checkpoint is therefore **catch-less** (`InvalidDomainObjectError` rides to the
outermost catch-all; no `presentInvalidParametersError` costume). The absent catch *is* the three-signal
taxonomy (§12) made visible: authored input gets caught-and-presented, provenance-trusted reconstruction
does not. Why deferred: in-process the string is a fake wire — codec machinery and a new fault surface for
zero behavioral gain today, and a compact cleartext string is *more* log-leakable than an object reference.
Revisit triggers: save-game/replay, a networked front-end — or a deliberate choice for demonstration
crispness (the variant buys three demonstrations for one codec: exceptionless primitives-inward, mechanical
secrecy, the wire-ready shape). Parked, not rejected.

## 10. Orchestration vs computation — the use case owns the rule, the model computes it (Law of Demeter)

This refines §4. An **inter-aggregate consistency rule** (every exit target resolves to an authored scene;
every item's candidate spawn scenes resolve) is the *use case's* responsibility — it is not on any single
entity, and it yields a domain *outcome*, presented. But "owning the rule" is not the same as "computing it,"
and conflating them produces a Law-of-Demeter train wreck. The first cut of the item check read:

> `item.getTemplate().getSpawnRule().getCandidateScenes().stream().filter(id -> !known.contains(id))`

The use case was walking the model's **internal composition** (an item *has-a* template *has-a* rule *has-a*
candidate list) to do work *about* that data. The smell is structural coupling: the use case knows how an
`ItemTemplate` is built, not just what it can answer.

**The fix is Tell-Don't-Ask with a side-effect-free function on the model.** The VO answers about its own
state — `SpawnRule.candidateScenesNotIn(known)`, `Scene.exitsWithTargetNotIn(known)` — delegated outward so a
caller never reaches *through* a holder (`ItemTemplate` and the use-case-private `AuthoredItem` each forward
one level). The use case keeps only what is genuinely its job: assemble the known-id set, collect the
unresolved across items, and **present** the outcome. Orchestration stays in the use case; the per-object
computation moves to the object that owns the data.

**The crux — identity is the decoupling seam, so "this couples `ItemTemplate` to `Scene`" is a false alarm.**
The fear is real *only if the parameter is `Set<Scene>`*. It is `Set<SceneId>` — identities the rule already
holds (its candidates *are* `SceneId`s) — so no new dependency is introduced, and the VO never touches the
`Scene` aggregate. This is the §2/§3 rule paying off twice: aggregates reference one another **by identity**,
and an aggregate reasoning about another *through identities it already holds* collaborates without coupling.
The use case computes the world's identity-set; each VO answers against it; no object ever holds another
aggregate's instance.

**Consequences.** Entropy stays flat — no new type, behaviour merely relocated onto an existing VO — and
*testability rises*: the relocated SEFFs (`candidateScenesNotIn`, `exitsWithTargetNotIn`) get direct unit
tests, where before the logic was only reachable through the use-case test. That is Evans's standing argument
for side-effect-free functions: safe to call, trivial to test. (Promotion candidate for the methodology —
flagged, not promoted, per Prompt-4 discipline.)

**The spawn loop resolved — the whole stochastic policy pushed onto the model, fed only a `Dice`.**
`[thread #1]` `[thread #2]` The spawn roll loop is now pushed down. The use case had been driving the algorithm
itself — `item.getTemplate().getSpawnRule()`, then a `maxTries` loop interleaving `isHitBy`/`pickScene` with the
randomness and id-generator *port* calls. The fix is the **batch form**: `SpawnRule.rollPlacements(Dice)` owns
the entire placement policy (the attempt count, the hit and scene decisions, *and* the ordering — one roll per
attempt, a pick only on a hit, knowledge that had leaked into the use case); `ItemTemplate.spawnInto(Dice)`
turns each placement into a valid `Item`, **minting its id from the same dice** (`ItemId.mint(Dice)`) only for
an actual placement (no eager minting for misses); the use-case-private `AuthoredItem` forwards `spawnInto` one
level, exactly as it forwards `candidateScenesNotIn`. `spawnItems` collapses to a loop that holds *only* the
`Dice` (a domain collaborator) and collects — pure orchestration. **The id supplier is gone (#53):** an earlier
form threaded `idGeneratorOps::generateItemId` in as a second argument — the last camouflaged output-port
closure crossing into a model method — and removing it is what made `spawnInto` take the dice alone (§2's
dissolution, §4's "id minting followed the dice").

This is game-clean's instance of the now-promoted doctrine: the computation lives in the domain, fed values,
JDK suppliers, and the model's own collaborators, never infrastructure ports; the use case keeps the
orchestration (§3's boundary currency one layer in — values inward, valid model out). The general rule —
functional core / imperative shell, the home test, value-by-default /
supplier-or-source-only-when-the-core-owns-the-cardinality, and why the instability objection *dissolves*
rather than relocates — lives canonically in `clean-ddd-core` → *Where inter-aggregate business rules live*,
promoted out of this project and not restated here. **The draw source evolved from a `DoubleSupplier` to a
domain `Dice`** (§4's reversal): a supplier was first reached for because `SpawnRule` owns *exactly the
cardinality* the rule names (one roll per attempt, a pick only on a hit, a count the domain owns), so a *value*
would not do — but the cardinality argument's conclusion is to own the **source** outright as a domain `Dice`,
not to thread a port-closure (`randomnessOps::nextDouble`) through the loop. **The same conclusion then retired
the id port-closure (#53):** `idGeneratorOps::generateItemId` was the one remaining adapter-function threaded
into a model method, and once the model rolls its own dice it mints its own ids too (`ItemId.mint(Dice)` via
`Ids`), so `spawnInto` is fed *only* the domain `Dice`. The `maxTries` leak closes; the "rolls run outside the
transaction" property is untouched, since the use case still chooses *where* to call `spawnInto`.

**`Dice` sharpens the vague application-service / domain-service line — and testability is the operational
litmus.** `[thread #2]` The use case is the **application service** (the imperative shell — orchestrate, hold
ports, demarcate the tx, present); `Dice` is a **domain service** — a stateless domain operation
(`roll(Chance)`, `pick(List)`) consumed by *several* aggregates' methods (`SpawnRule.rollPlacements`,
`DayPhase.pickMessage`, `ItemId.mint`). That boundary is classically fuzzy — both are "stateless services" —
and `Dice` makes it concrete on three axes:

- **Inject-vs-`new`: testability is the litmus.** The model never does `new SystemDice()`; the composition
  root does (`UseCaseConfig`), injects it into the use case (a `Dice dice` field), which *hands it to the
  model* (`rollPlacements(dice)`). The forcing criterion is **testability** — substitute a
  `SeededDice`/`ScriptedDice` and the domain logic is deterministic, both in the use-case test and in a direct
  VO test. But testability is the *detector*, not the law: the law is **functional-core purity** (entropy is
  an *input*, never something a domain method conjures) plus **no ambient global state in core**
  (`ThreadLocalRandom` is sealed inside one labelled `SystemDice`, never reached for statically by a rule). A
  domain rule you can't unit-test deterministically without infrastructure has an un-injected environment
  dependency — the failing test is the signal, injection the fix.
- **"Domain service" classifies the *logic*, not the *wiring*.** `Dice`'s type lives in `core/model/dice/`,
  yet it is *wired by the composition root* and *flows through the application service*. Wiring location ≠
  conceptual layer — conflating them is half the original vagueness.
- **Consumption locus splits domain-service from port** — testability alone does not, since *both* are
  injected and substitutable. A **domain service** is consumed *inside the model* (handed in as a collaborator
  the model calls — `SpawnRule` rolls the dice); an **output port** is consumed *by the shell* (the use case
  calls it and hands the *value* inward — `GameTimeSource.elapsedSessionSeconds()`). This operationalizes the
  §4 *part-of-the-game vs world-outside* split: dice are part of the game → a domain service handed to the
  model; wall-clock time is the world outside → a port called by the shell. The app service's whole
  relationship to `Dice` is **provision, not computation** — hold and forward; a use case that *itself* rolled
  the dice to decide a domain outcome would be domain logic leaking into the shell.

(Promotion candidate, flagged not promoted: *resolve the application-service/domain-service boundary on two
axes — testability is the litmus for inject-vs-`new` (a domain rule must be deterministically unit-testable,
so its environment-coupled collaborators are injected, never `new`ed in the model), and consumption locus
splits the injected collaborators (a domain service is consumed inside the model and handed in; an output port
is consumed by the shell, its result handed in as a value). "Domain service" names the logic, not the wiring.*)

**Why `AuthoredItem` is *not* promoted to the model.** It looks like it embodies a Domain-Entity rule once it
has `spawnInto`, but it does not — it *forwards* to `ItemTemplate`, which already is the domain model, and a
forwarder is a client of a rule, not its owner. `AuthoredItem` is the *application* half: the pairing of a
domain template with its `authoredId` — a seed-file handle used only for the unknown-spawn-scene diagnostic and
discarded the moment spawning succeeds (instances get generated `ItemId`s, never the handle). So it stays in
the use-case layer. The promotion test is **not** "does it carry behaviour" but "**does the domain need this
thing's identity/lifecycle**" — and item templates are still transient (no aggregate references "the kind",
nothing is looked up by it). The named trigger to watch (§2 emergence): a respawn timer ("scene X respawns
`itm1` every N ticks") or stacked inventory ("3× `itm1`") would make the *template* a referenced, persistent
thing — *then* it earns an `ItemKindId`, the authored handle graduates into that id, and the use-case wrapper
dissolves. Until a domain reference exists, promoting would invent an identity on speculation.

**The stacking trigger fired, and the prediction was half right (#124).** Stacked inventory arrived, and it did
make the kind *referenced*: every item now carries its kind as `kindRef`, persisted, and countable items are
grouped by it. It did not make the template *persistent* or *looked up*: nothing resolves a kind to a template,
and grouping needs only equality between two handles. So the handle entered the model as a plain opaque
`String` (the `corpseRef` / `opens` precedent), not as an `ItemKindId`. The VO would buy nothing equality does
not already give, and consistency points the same way: `Offer.itemRef`, which names the same kind of handle and
*is* resolved (by the ware port, at purchase time), is a `String` too, so an `ItemKindId` would have to retype it
in the same breath. The lesson for the trigger list: "referenced" and "persistent, looked up" are two thresholds,
not one. A reference which is only compared stays a handle; the identity earns its VO when the domain resolves
through it. `AuthoredItem` stays in the use case, for the reason above.

**Batch over per-attempt — why the seam is the whole kind, not a single roll.** A per-attempt
`spawn(id, hitRoll, sceneRoll)` was the tempting shape, but it keeps `maxTries` in a use-case loop
(re-fragmenting the one policy `SpawnRule` deliberately unifies) and mints an id for every attempt including
misses. The batch `spawnInto` encapsulates the whole policy and mints only on a hit. The testability
dividend: `SpawnRule.rollPlacements` and
`ItemTemplate.spawnInto` get direct unit tests (a fixed draw-sequence pins the draw-ordering; a throwing
id-supplier proves a miss mints nothing), where before the spawn logic was reachable only through the
use-case test.

**Deferred and parked.**
- The derived `Set<SceneId>` of "scenes that exist in the world being built" is reconstructed for *both* the
  exit and the spawn checks — an **implicit concept** (Evans: *make implicit concepts explicit*). A
  `KnownScenes` / `SceneCatalog` VO with `contains` / `unknownAmong` would unify both resolvers, but minting
  it on two uses spends entropy the parameter already covers; held until a *third* resolver appears or until
  "scene existence" grows behaviour (resolving to actual `Scene`s, world-wide dangling reports).

---

## 11. Time as a mixed-radix value — the calendar owns the arithmetic

**Principle.** Game time is authored as a calendar of *uniform fixed radices* — seconds per hour, hours per
day, days per month, and the ordered named cycles of weekdays and months (the year's length *is* the month
count). Because one real second is one game second, a date is a **pure function of elapsed seconds**: a
mixed-radix positional number, decomposed on demand by repeated `divmod` down the ladder, never ticked and
never stored. The decomposition lives on `GameCalendar.placeInstant`, **not** in a use case, because the
calendar owns the radices — this is §10 in a new guise: the eventual "what is the date?" use case will
*orchestrate* (fetch elapsed seconds, ask the calendar to place them, hand the result to a presenter) while
the arithmetic stays computation on the model.

**The companion that proved the principle wasn't yet complete — `absoluteHourOf`.** `[thread #3]` The dawn/dusk
announcement needed not the *cyclic* hour-of-day but the *monotonic* absolute hour since the epoch (its dedup
watermark must climb, never wrap — §5/§8). The first cut computed it in the use case as
`elapsed / calendar.getSecondsPerHour()` — exactly the §10 leak this principle warns against: the use case
reaching for a radix *getter* and doing the arithmetic itself. ("Use `placeInstant`'s `hourIndex`" is *not* the
fix — that is the wrong coordinate, cyclic where the watermark needs monotonic; and re-deriving the absolute
hour from a `GameDate` would multiply back through *more* radices in the use case, worse still.) The fix is a
second calendar SEFF, `absoluteHourOf(elapsed)` — the un-wrapped companion to `placeInstant`, consistent by
construction (`placeInstant(e).getHourIndex() == absoluteHourOf(e) % hoursPerDay`). Now the use case
orchestrates both (ask for the date *and* the absolute hour) and never touches `secondsPerHour`. The lesson:
*"the calendar owns the arithmetic" is not satisfied by `placeInstant` alone — only when **every** derivation
that needs a radix lives on the calendar, the coarse un-decomposed ones (an absolute hour) as much as the full
decomposition.* A radix *getter* called from a use case that then computes on the result is the tell that an
arithmetic has leaked outward.

**A domain choice decided where a computation lives — the sharpest finding.** `[thread #1]` `GameDate` is a
pure positional tuple `{year, monthIndex, dayIndex, hourIndex, secondOfHour}` and is minted minimal: it stores
no month or weekday *names* (resolved against the calendar — `monthOf`, `weekdayOf`), and — the cutting case —
no weekday *index* either. The reason is not tidiness, it is the week's semantics. Under a **per-month-reset**
week, weekday is `dayIndex % weekLength` — local to the date, cheap to store on it. We chose a **continuous**
week instead (weekday = absolute days since the epoch, modulo week length, unbroken across month and year
boundaries), and that choice *moved the weekday off the value*: a continuous weekday is a total derivation
from *all* the positional fields plus the radices, i.e. a multi-field computation that belongs on the
radix-owner as a side-effect-free function, never duplicated onto the value where it could drift from the
year/month/day it is read off. So a semantic decision about the *domain* (continuous vs reset) settled an
*architectural* one (stored field vs calendar SEFF), via §2 (do not store derivable state) and §10
(computation lives with the data it is about). The same logic that keeps the month *name* off the date keeps
the weekday off it.

**Factory shape A — the range invariant has one knower.** `GameCalendar` is the *sole* factory of `GameDate`
(`placeInstant`), and `GameDate`'s own construction gate checks only **non-negativity**. Whether a
`monthIndex` is *within range* needs the calendar's month count — knowledge the value neither holds nor should
— so the bound is guaranteed by the factory, not re-checked on the value. This is the §2 single-source-of-
truth resolution wearing different clothes (cf. the `SceneId` prefix-vs-alphabet split): the value owns what
it can judge alone, the calendar owns the invariant that needs the radices, and there is no drift because
there is exactly one knower. The deviation from strict always-valid self-sufficiency is deliberate and
bounded — a `GameDate` is unreachable except by placing an instant.

**Deferred, and the forward fit it sets up.** `[thread #3]` The first slice is VOs + arithmetic only;
`placeInstant` takes a plain `long`, so the whole calendar is unit-testable with no port, clock, or database.
Two pieces are parked with their shapes already chosen. (1) When time becomes a *live* query, `now` enters as
an **output port** — the wall-clock is non-deterministic infrastructure, so stubbing it keeps the use case
deterministic; the persisted real epoch is the anchor that port's readings are measured against. (This time
port and game *dice* sit on opposite sides of a deliberate line — see §4: wall-clock time is the world outside
the game, a value read once, so it stays a port; dice are part of the game, a domain capability the model owns.
An earlier version of this note compared the time port to a now-deleted randomness *port*; that comparison no
longer holds, which is itself the §4 lesson.) (2) The authored `calendar:` block is *world
content*, so it flows through the existing seed carrier and is constructed into a `GameCalendar` at the
`InitializeGame` gate (§3/§4 — invalid-capable carrier in, valid model out), distinct from operational
`game.*` configuration. A consequence worth stating because it confirms the wall-clock-derived design: closing
the game does **not** pause time — elapsed real seconds keep accruing — which is right for a persistent world
and is the reason the clock is derived rather than stored.

**Model B realized — the clock is *stored and paused*, reversing the wall-clock lean.** `[thread #3]` The
deferred slice above leaned wall-clock-derived ("closing the game does not pause time… the clock is derived
rather than stored"). Building the first time-facing interaction (`now`/`time`) **reversed that to Model B —
accumulated play-time**: game time advances only *while playing*, so the clock is a persisted `GameClock`
aggregate holding the banked total, and current time is that total *plus* the live session's elapsed seconds.
The reversal is a **UX call, not an architectural one** — for a sporadically-played single-player game, a
spell or a store schedule measured against real wall-clock time (with the game closed for days) is surprising;
pausing on quit is what a player expects. The point that matters for the showcase: **the choice lived entirely
behind the time-source port and what persistence stored.** `placeInstant(long)` is identical either way, so
Model A↔B is a localized swap (read an anchor vs bank an accumulator), vindicating the deferral — the model
needed no change. Banking happens on an explicit `bye` only (no ticker yet); a hard kill loses the current
session's unbanked seconds, accepted until an autosave/ticker arrives (its teardown is the §6 shutdown-ordering
forward fit). The session-elapsed figure is wall-clock derived behind `GameTimeSourceOutputPort` (one real
second = one game second), kept off the model so the time-reading use cases stay deterministic under test —
the role randomness plays for spawning. And the banking arithmetic (`elapsedWith`/`accumulate`) is the
**model's**, not the use case's (§10): the use case orchestrates (load clock, ask the session length, save);
`GameClock` computes.

**The calendar is load-each-boot, and that moved its validity from a presented outcome to a boot fault.**
`[thread #2]` The authored calendar is *world content* like the scenes, but — decision taken here — it is **not
persisted**: a `CalendarSourceOperationsOutputPort` loads and constructs it once at boot, held in memory. That
forced a *documented departure from §3's boundary-currency rule*. §3 says untrusted authored data crosses as an
invalid-capable carrier so its invalidity is a **presented** outcome; the calendar instead **returns a valid
`GameCalendar` from the port**, because a non-persisted, cached, multi-reader authored singleton behaves like
*configuration*, not per-interaction input — re-validating it on every `now` is pointless, and a malformed
calendar is a boot-time config fault, not something to show a player. So the adapter constructs it eagerly and
**fails fast at startup**. This adds a *third* discriminator to §3's "provenance decides the currency" finding:
*persistence* (valid-by-provenance → model out) and *untrusted-pulled-and-presented* (the seed → carrier out)
are now joined by *untrusted-pulled-but-cached-as-config* (the calendar → model out, fail-fast). The cost was
chosen with eyes open: load-each-boot over persisting traded a *presented* authoring-validity outcome for a
*boot* one, and **parked the drift hazard** — radices that change between runs silently reinterpret a stored
clock; persisting or hashing the calendar is the future guard, taken up if it bites.

**One prefix, content split from config — `game.time.*`.** The calendar's *content* (radices, named cycles) is
authored YAML flowing through the domain gate; only its *location* (`game.time.calendar-location`) is
operational `game.*` configuration. Every game property shares the one memorable `game.<area>.*` prefix
(`world`/`terminal`/`player`/`time`), grouped by subsystem — so the directory a file sits in (by content kind)
and the config prefix (by subsystem) are deliberately decoupled, exactly as `game.world.seed-location` already
points at `world/scenes.yaml`.

**Day phases are co-authored with the calendar but kept *out* of it — narrative is not structure.** `[thread #1]`
The dawn/dusk feature could have bolted `dawnHour`/`duskHour` + messages onto `GameCalendar`. It did not:
`GameCalendar` stays pure mixed-radix arithmetic + named cycles, and day phases became their own model
(`DayPhase`/`DayPhaseSchedule` in `core/model/daytime/`). The cut is *what kind of thing* each is — a day phase
carries player-facing *prose* and triggers an announcement, which is narrative, not the fabric of time (§2:
keep the VO minimal; don't let a new concern bloat an existing one). They are still co-authored in one
`calendar.yaml` (a dawn hour is meaningless without `hoursPerDay`), so one adapter (`YamlCalendarSource`) reads
the file and serves **two** ports returning **two** carriers — the calendar and the schedule — with the
inter-model check (every phase hour `< hoursPerDay`) done once, fail-fast at boot, in the adapter that holds
both (the same load-each-boot, return-a-valid-model §3 deviation the calendar itself takes; each port still
owns its own boundary error). Generalizing to a *set* of phases rather than two hard-coded fields is not
speculation — dawn and dusk are literally two instances of one shape (`{name, hourOfDay, messages}`), and the
list is less code than two special-cased fields.

---

## Open hazards / stances (genuinely unresolved)

- **Testability stance.** Game logic lives in unit-testable **use cases**, not in the
  terminal adapter. Headless app-driving (recipe in `project-context-extended.md`) is
  reserved for adapter smoke checks and the wall-clock / concurrency exploration of
  `[thread #3]`, where unit tests are weak — and it verifies output *content and ordering*,
  not visual rendering.
- **Shutdown ordering — first case resolved (§6).** The dawn/dusk ticker, the first async writer, is a
  `@Scheduled` task, so it stops before the `Terminal` bean is destroyed *for free*: Spring's scheduling is
  lifecycle-managed (≥6.1) and cancels tasks (waiting for an in-flight run) at context close, before
  plain-singleton destruction — no hand-numbered phases (verified against the Spring reference). The hazard
  reopens only if a *second* async writer must stop in a defined order *relative to the ticker* (e.g. the outbox
  relay), at which point explicit `SmartLifecycle` phases return. Confirmed by docs; the runtime path
  (`@Scheduled` firing + `printAbove` over the live prompt) runs only in the real app (tests disable the
  terminal), so it is asserted by inspection/app-run, not yet by an automated test.

## 12. Stripes vs. the state machine — sequencing decompressed out of the model

This section names the theory the blackjack vertical surfaced (§9's ephemeral-conversation passages are its
evidence): **Cockburn outcome stripes substitute for the refusal half of an aggregate state machine**, and the
substitution is not a trick but a consequence of Clean DDD's layering. It extends §2's failure-category
doctrine and carries the emergence discipline (`[thread #1]`) from structure into dynamics.

**Sharpen the substitution first — stripes replace guards, not transitions.** The meaningful transitions
remain, as interactions calling copy-on-write methods on the position/aggregate. What disappears is the
**guard matrix**. A classical state machine is *state-major*: N states × M operations, every cell needs a
decision, most cells are "illegal," each illegal cell a guard whose only vocabulary is `throw`. A Cockburn
spec is *scenario-major*: it enumerates walks, not cells — and the walks partition the matrix into three
categories with three different fates:

- **Walked cells** (main success scenario + extensions) → interactions, with presented outcomes.
- **Attemptable-but-out-of-turn cells** (a player *can* type it at the wrong moment) → *also* extensions —
  "player attempts to raise after the cards are down → the dealer declines" — presented stripes, decided by
  branch-and-present on domain predicates inside the interaction. The guard became conversation, and got
  *richer* in the process: `IllegalStateException` can only say no; a stripe answers in ubiquitous language.
- **Unreachable cells** (no actor can produce them, because routing/arming/dispatch excludes them) → **never
  written at all.** At most a wiring tripwire per interaction entry (`requireLiveRound`), which is not a
  business rule but an assertion that the routing guarantee still holds. This is where whole families of
  guards go: not relocated — unwritten.

Blackjack is the degenerate proof sitting in the repo: no `RoundStatus` field, no state enum, no State
pattern, yet the live/bust/settled machine is fully enforced — bust is a derivable predicate, settled-ness
lives in the arming lifecycle (terminal presentations disarm), and the one domain guard (`playerDraws` on a
bust hand) protects the *position's own coherence*, not process order. Classically that would have been a
three-state enum with guards on every method.

**The thesis underneath: the aggregate-as-state-machine is a compression artifact of an anemic application
layer.** Canonical DDD compresses the entire process defense into the aggregate because it *distrusts the
layer above* — in the anemic-service world the application layer is transaction scripts, untraceable and
untested, so "make illegal transitions impossible *in the model*" is the only defensible position; the
aggregate is the last trench. Clean DDD removes the premise: the use case is a first-class, spec-traceable,
unit-tested artifact *inside the hexagon*. With a trustworthy ring one step out, the machine can decompress
into its natural strata — **validity stays in the model** (construction gates, self-guarding transitions,
sealed phase types where phases carry different data), **sequence moves to the interactions** (where it reads
as the spec, stripe by stripe), and **the enabled-set projection ships outward as affordance data** (§9's
arm-time completeness). The State pattern's awkwardness — behavior scattered across state classes, or the
inline-branching swamp — was the pain of forcing scenario-shaped logic into a state-shaped container: the
§10 Delivery critique, temporal edition (a full state machine is *process reified as structure*). A caution
inside the model too: a generic `round.apply(command)` dispatcher — the State pattern absorbing command
routing — would collapse the distinct interactions into one pass-through and kill the Cockburn traceability
that is the point; the domain owns per-transition legality, never command dispatch.

**The emergence parallel, made operational.** `[thread #1]` Aggregates are minted only when interactions
reveal an invariant that must hold in one transaction. States, symmetrically, are minted only when
interactions must *branch on the distinction* — and the criterion is crisp: two positions are the same state
precisely when they afford the same continuations (Myhill–Nerode: a state *is* an equivalence class of
futures; the affordance set is the state made visible without being reified). So: don't name a phase until
two positions with different afforded-continuation sets force the name; prefer a derivable predicate until
then; reach for a sealed phase type only when the phases carry different *data* (the `Location` precedent,
§2). A speculative status enum is exactly as illegitimate as the speculative exit-visibility field §2
refused.

**A lock is a derived predicate: the rule's first instance in world state (#115).** `[thread #1]`
`[thread #3]` A locked exit carries no open/closed state. The exit names a lock (an authored ref), an item
names the lock it `opens`, and passability is computed in `Move` from what the mover holds. The speculative
alternative, a door-state field toggled by an `unlock` interaction, is this section's status enum in world
form. It would add a transition which is nobody's goal (the player wants to pass, not to unlock), a
world-shared mutable which every mover and the ticker contend on (a version, a lost race, a stripe for it),
and a reset problem (who relocks, and when). Derived, the key in the pocket *is* the state: access is per
holder for free, revocation is taking the key back (a dawn eviction needs no door to relock), and NPCs, who
hold nothing, are kept out by leaving locked exits out of their wander set. A door state is minted only by
the continuation-set criterion above: when two positions must afford different continuations which
possession cannot express (a door left open behind the player for others to use).

**Three bounds keep the theory honest.**

- **Integrity guards never move.** "Never draw from an empty deck," "hit points never negative" — these
  protect the data's validity, not the process's order, and stay in the model under any amount of
  stripe-thinking. The escape is from the *process half* of the machine only. This adds a **third signal** to
  §2's two failure categories: `InvalidDomainObjectError` for construction, plain throws for caller bugs and
  broken *wiring guarantees* (tripwires), and **presented stripes for attemptable out-of-turn process** — and
  the stripe category *shrinks* the throw category, which is the discovery.
- **Multi-writer state re-involves the domain — but not the old way.** `[thread #3]` When a second actor
  races the conversation (the ticker vs. the player), routing cannot guarantee freshness, so the domain must
  detect the moved state — optimistic versions, live re-validation. But the concurrency doctrine already made
  the lost race an *outcome* (`presentItemGotAway`, `presentTargetNoLongerAvailable`), not a fault: detection
  is domain-side, the refusal is still conversational.
- **The model alone becomes more permissive — own that.** A raw caller of the position VO could walk
  sequences no scenario permits. The defense has not left the core: it sits at the use-case ring, inside the
  hexagon, covered by the interaction tests that assert stripes. What *is* per-adapter is the routing
  guarantee — a future GUI must rebuild its own arming discipline, and the tripwires catch it if it doesn't.
  The semantic defense (interactions re-validating and presenting "not now") is adapter-neutral; only the
  unreachability optimization is not.

**Situating against typed-functional DDD.** Wlaschin's "make illegal states unrepresentable" already moved
*validity* into types — our sealed phases are that move. What it lacks, having no Cockburn layer, is an
answer to *who speaks when a step is refused*. That is the genuinely new axis here: the refusal cells of the
state machine are reassigned from the type system and the guard clauses to the **conversation**, where they
were always going to end up rendered anyway.

**The theory in one line:** *a use-case spec is the scenario-major projection of the state machine; Clean DDD
implements the projection instead of the matrix, recovers the matrix's safety from routing guarantees
(tripwired) plus live re-validation, and gets richer refusal semantics for free because refusals were stripes
all along.*

**Falsification test:** the future haggle/negotiation exemplar — a genuinely sequenced, multi-goal, likely
aggregate-backed conversation. If its interaction tests stay readable without a status enum sprouting in the
model, the theory holds; if a phase type emerges, it must arrive by the continuation-set criterion above, not
by upfront state-charting. (Promotion candidate, flagged not promoted: *stripes substitute for the guard
matrix, not the transitions — walked cells become interactions, attemptable-out-of-turn cells become
presented extensions, unreachable cells go unwritten behind tripwired routing guarantees; the
aggregate-as-state-machine was a compression artifact of an anemic application layer, and a first-class
use-case ring decompresses it into validity-in-model / sequence-in-interactions /
enabled-set-as-affordance-data; states are minted by the divergent-continuation criterion, the emergence
discipline extended from structure to dynamics.*)

**Coda — mental-model alignment is the why-it-matters, and it is manufactured, not conjured.** `[thread #4]`
The blackjack vertical also tested the project's founding premise (DCI: users hold a mental model of the
*procedure*, and OOP scatters it, so the code never contains an artifact the user could recognize). The
finding is about the *mechanism* of the naturalness observed while building it: reaching for the `orient`
prologue in `playerSitsDownToPlay` was not a design decision but the absence of alternatives — sitting down
is a scene-grounded act like `take` or `hit`, so the doctrine had already removed every other option, and the
whole decision budget was spent on the one genuinely novel seam (the opaque envelope). **Naturalness is a
discipline output, and therefore reproducible**: the quality signal for an accumulating methodology is that
decision entropy at the point of use falls with each vertical.

Two consequences worth keeping. *The generic subdomain's runtime seam.* Evans' generic-subdomain guidance is
packaging advice (separate it, don't pollute the core) and near-silent on the runtime relationship. Here the
relationship distributed itself into three one-liners, each in its owning home: the **world names** the game
(a scene attribute), the **interaction grounds** it (the `scene.offers(BLACKJACK)` checkpoint after the
orient prologue), the **library plays** it (world-blind rules). No mini-game framework, no engine interface,
no anti-corruption layer — and the three-way split is isomorphic to the player's phenomenology: "there's a
table here" (world fact), "I sit down" (my act), "now we play by the cards' rules" (the game's own logic).
The architecture nested a game inside a game because the player's mental model nests exactly there.

*The alignment chain is auditable, not a vibe.* Blackjack's procedure is culturally fixed, so the DCI premise
becomes checkable: the player's head → the Cockburn spec → the input-port methods (`playerSitsDownToPlay`,
`playerAsksDealerForHitCard`, `playerRequestsToStand`) → the test names
(`aHitCardBustingThePlayerSettlesTheHand`) → the affordance line the presenter prints ("Say 'hit me' or
'stand'") — five representations, each a projection of the same procedure, each mechanically traceable to the
next. The §12 scenario-major choice is what keeps the chain unbroken at the code link: no player thinks in
transition matrices, so a state-major implementation would have snapped it there. Alignment and the
state-machine decompression are the same phenomenon seen from two sides — give the procedure one home shaped
like a procedure, and the user recognizes it *and* the guard matrix dissolves. A vocabulary corollary, almost
a lint rule: every identifier in the vertical is speakable at the table (deal, hit me, stand, bust, push,
upcard, hole card, sweep); architect vocabulary survives only in the infra ring (`AffordanceContext`,
`continuedBy`), whose "user" is the delivery mechanism — **the vocabulary boundary coincides with the hexagon
boundary**, extending ubiquitous language from Evans' nouns to procedures. Even the one vocabulary collision
(`hit`) resolved where a human would resolve it: by phrasing, in the parser — the system's ear.

Two pressure points keep the claim honest. Blackjack is a best case — shared procedure, closed vocabulary,
bounded arc; where mental models are *contested* (an enterprise process whose requester, validator, and
officer each hold a different procedure of the "same" flow), alignment must be per-actor, and Cockburn's
primary-actor-plus-extensions structure is the arbitration mechanism — asserted by the methodology,
not yet stress-tested in this project. And the evidence so far is construction-side; the DCI promise is about
*maintenance*. Hence the shared falsifier for this coda and §12 proper: **double down**. It should land as
one new interaction plus its stripes, one affordance entry, one transition on the position — no
restructuring, no new state field. If instead the round must be refactored into phases to admit it, the
best-case worry was real. (Promotion candidate, flagged not promoted: *mental-model alignment is an
architectural consequence, not a talent — a procedure given one home shaped like a procedure is recognizable
to its actor and needs no guard matrix; audit alignment as a representation chain (mental model → spec →
interactions → tests → affordance), and check the vocabulary boundary against the hexagon boundary.*)

## 13. The methodology as the human-AI alignment layer

This section names `[thread #5]`, surfaced when the containers vertical (#90) — a 37-file slice spanning
every ring — landed essentially without runtime surprises, authored largely by an LLM under close human
review. Either the model out-performs its reputation, or the doctrine does something identifiable. The claim
here: identifiable — and it is the *same* thing the doctrine was already doing for humans. Nothing below was
designed for AI; the dial was turned to its limit and the design held.

**The LLM is the limiting case of the returning maintainer.** Clean DDD's target reader was always the
maintainer who arrives without the original context — six months later, or newly hired. An LLM arrives with
*zero* context, every session, by construction (patched by these memory files). Whatever recovers intent from
artifacts for the human — use cases mirroring the Cockburn spec, screaming packages, presenter methods that
name their outcome — is life support for the LLM; and these notes cache the one thing code underdetermines,
the rationale. The collaborator is not a new kind of reader; it is the reader the methodology assumed, at
maximum amnesia.

**The load-bearing mechanism: aligning "plausible" with "correct".** `[thread #5]` An LLM's native operation
is generating the continuation that looks right given its context. In most codebases plausible and correct
diverge — the plausible completion forgets the transaction boundary, presents twice, mutates shared state.
This codebase is engineered so the locally-plausible continuation *is* the correct one (the checkpoint shape,
the presenter grammar, always-valid construction, one-stripe-one-presentation), and where style cannot
guarantee, structure enforces. Rice's theorem — every non-trivial *semantic* property of arbitrary programs
is undecidable — is why this must be construction, not verification: the doctrine simply never writes
arbitrary programs. Semantic properties are converted, one by one, into syntactic or structural facts: an
invalid aggregate is *inexpressible* (always-valid); a missing persistence case is a *compile error* (the
sealed `Location`'s exhaustive switch — fired literally when `Inside` arrived, §2); a layering violation
*fails the build* (ArchUnit); the largest class of enterprise runtime error — ORM session and lifecycle — is
*deleted as a category* (no ORM); wiring is one statically-typed file (the composition root). What remains
irreducibly semantic — the statics-to-runtime seams: MapStruct generation, derived-query resolution, YAML
parsing, schema drift — is exactly where the round-trip ITs sit. "Correct without running the app" is
therefore mislabelled: it is *targeted* execution at the seams plus purity between them, which makes
whole-app execution nearly redundant.

**Runtime errors are only the detectable residue — the Ubiquitous Language guards the silent kind.**
`[thread #5]` A crash is the good failure mode: loud, located, cheap. The failure to fear is legal-but-wrong
— code that runs, presents, persists, and silently means the wrong thing — and structure alone does not
prevent it. Identifiers are the densest conditioning signal an LLM generates from:
`presentErrorWhenExitTargetUnknown` carries its specification in its name, so every usage site restates the
requirement in-context. Rename it `err4` and every structural guarantee survives, while errors migrate into
the silent category nothing catches. The UL also removes the analysis→implementation translation step —
Evans' original argument — which the LLM re-performs from scratch every session, and which is a known place
to hallucinate a mapping: when the request says "examine a container and see its contents" and the code
already says `Examine`, `Item`, `Location.Inside`, the requirement arrives nearly pre-compiled. Granular
ports compound this: a use case's constructor is a one-line spec of its footprint, and a port method with its
failure-currency javadoc is a contract too narrow to over-reach (ISP as documentation). Structure bounds
*where* errors can live; language shrinks *whether* they are written at all.

**The economics inversion — the strongest practical implication.** The standing objection to explicit
architecture is ceremony, and a 37-file vertical *is* the ceremony. But ceremony's cost falls on writing,
and its benefit on reading and verification. A human-AI pairing makes writing nearly free while verification
— review, the executable spec, the structural gates — remains the scarce resource. So the pairing does not
merely *benefit from* Clean DDD; it shifts the cost-benefit of explicitness itself. "Too much typing" is
close to void as an argument against doing it right.

**Confounds, kept honest.** (a) Mere *consistency* helps any sequence predictor: a rigorously uniform
transaction-script codebase would also be extended fluently — bugs, idioms and all. The distinctive claim is
that this uniformity is **load-bearing**: the patterns encode correctness properties, so fluent extension is
*correct* extension, not merely consistent extension. (b) The doctrine is silent precisely at tool-level
seams (builder-default polarity — which drove §2's `anchored`/`portable` inversion — mapper selection
semantics, dice-script arithmetic); tests catch those, not doctrine. (c) A single disciplined author reviews
everything; human review is part of the verification stack, and this thread's evidence cannot yet be
separated from it. (d) Genuinely novel doctrine — container capacity's check-then-write race (§2) — is
*flagged* by pattern-recognition but settled only by dialectic. The methodology tells the pairing where the
problem is hard; it does not yet answer it.

(Promotion candidate, flagged not promoted: *the dependency rule, always-valid construction, Ubiquitous
Language and interaction-first use cases jointly convert semantic correctness into syntactic checkability —
which serves a bounded-context, pattern-completing collaborator (an LLM) for the same reason it serves a
returning human maintainer; and the pairing inverts the ceremony economics, since explicitness costs writing
(now cheap) and pays in verification (still scarce).*)

**The first unsupervised vertical — `talk <npc>` (#104) — turns the dial one notch further.** The author
handed over the *choice* of feature as well as its implementation, with no mid-course review: pick something
`take`-sized, design the content, build it through every ring, try it in the running game, open the PR. The
issue body was written as a design note *before* the first line of code, precisely so the decisions taken
alone could be critiqued afterwards; this paragraph is the matching record from the other side. What the
doctrine delivered unsupervised: the vertical landed in one pass (23 new unit tests, one extended IT, no
failing build at any step), and the *only* runtime surprise came from the live app, not from any test — a
leading article (`talk to the wanderer`) defeating the domain's substring match. That is a delivery-grammar
fact no use-case test could surface, which is exactly the testability stance's own prediction (headless
adapter smoke checks exist for this class of defect). The decisions made without dialectic, in the order they
mattered: (1) a new summary goal, `parley`, rather than an arm of `combat` or `npc` — the same `orient` +
`select`-NPC opening, a different player intent, so the package name should scream the intent; (2) sayings
as a bare `List<String>` on `Npc` with no `Saying` value object — authored prose with no behaviour of its
own; the NPC owns the *pick* (`pickSaying(Dice)`, the `DayPhase.pickMessage` precedent) and the fact
(`hasSayings()`), the use case owns the *branching*, the presenter only phrases; (3) "hostility outranks
eloquence" — a struck NPC refuses even when it has lines — is an interaction-shape decision taken in the use
case by reading `isHostile()`, rendered as one generic refusal, authored snarls deferred by emergence; (4)
the construction gate normalizes a `null` list to the empty list (the `Scene.miniGames` precedent) instead
of demanding one — the honest hesitation: the *convenience* argument (every existing `Npc.builder()` site
keeps compiling) is not a domain argument; the domain argument that carried it is that authored absence is a
valid state, like `corpseRef`, so the gate normalizes rather than rejects; (5) the child table is a
`List` keyed by position, not a `Set` — authored order and deliberate repetition are the author's to control;
(6) the article-stripping went into the one shared target-joining helper, so `hit`/`take`/`examine`/`drop`
gained it too — consistency across verbs beat the minimal diff, the single place scope was widened. Where the
missing dialectic shows: whether talking to a hostile NPC should *do* something (calm it, provoke it) is a
game-design question answered here by the budget ("read-only, `take`-sized") rather than by the domain
expert; and `pickSaying` on a silent NPC throws (the behaviour-guard convention) rather than returning an
`Optional`, which forces the use case to ask `hasSayings()` first and so makes the nothing-to-say stripe
explicit — defensible, but chosen, not discussed. The thread's evidence (c) above is therefore no longer
fully entangled with human review: this slice had none until the PR.

**The verifiable ladder — and the exact two rungs where it stops being mechanical.** `[thread #5]` `put …
into …` (#128) prompted the sharpest statement yet of this thread's operational thesis. Where the pairing is
*mechanically verifiable*, it is so because each translation step of the Cockburn pipeline produces an
artifact checkable for correspondence without taste: text → ports (each "the system…" clause becomes an
interaction method or a `present*` — the presenter port is the textual outcome list typeset as an interface,
and completeness is diffable: every branch terminates in exactly one `present*`); ports → orchestration (a
pure-orchestration use case body reads line-for-line like the procedure — faithful transcription, a genre the
pattern-completer is native to); orchestration → tests (the obligations are *derived, not invented*: one test
per `present*`, one per checkpoint, one `verify` per coordinate handed to a subcase — and *omission is
detectable*, an outcome without a test is a visible set-difference); and the compiler carries the prose's
share (sealed `Command`/`Location`/`Affordance` turn the LLM's signature failure — silently incomplete — into
a build failure). For the core, "LLM-writable" and "mechanically verifiable" therefore coincide. The claim
holds exactly as far as it does, and the two places it stopped this session are worth pinning by name. **(1)
The text underdetermines the port.** Cockburn's extensions say *refuse when nothing matches*; they do not say
whether *several* destinations refuse or menu — `take-from`'s identical cardinality searches them all because
its question is unanswerable, while a destination's is answerable with one more word. That distinction came
from no artifact; it arrived through the pairing's one `question()` moment of the whole slice — the {1a/1b,
2a/2b/2c} decisions. The tell generalizes: *the human's load-bearing position is exactly where the text runs
out and the port is not yet determined.* **(2) Doctrine coverage bounds the mechanical.** The transaction
shape, present-after-commit, the single-writer argument — all applied mechanically this session because the
rule table already contained them; the new fact (version checks guard written rows, a by-reference
destination needs a liveness checkpoint) was *not* in the table and required dialectic — and once ratified
into these notes it **joins the mechanical set**, so the next by-reference destination costs nothing. The
boundary of "mechanical all the way" is a function of doctrine coverage, and every settled judgment is a
ratchet pushing it outward. One scope corollary, kept honest: the claim is a *core* property, earned by the
dependency rule — the driving edge sits outside the verifiable span, since Cockburn's text says nothing about
menu-resume state and the remembered container fragment had to be reasoned on the adapter side, where no
use-case test can see it. Reframed: the pairing is a **two-audience protocol** — the LLM works reliably in
the mechanical region of text↔port↔use-case↔test correspondence; the human works the two gaps the machinery
cannot close, authoring/reviewing the procedure and extending the doctrine — and these notes are what make
the second gap shrink, which makes them load-bearing infrastructure, not documentation. (Promotion candidate,
flagged not promoted: *the Cockburn-to-code chain is mechanically verifiable over the core because each layer
has a checkable correspondence with the next and test obligations are derivable from port signatures; the
residual judgment concentrates at exactly two points — port determination and doctrine extension — and
ratified judgments there migrate into the mechanical set, so the LLM's domain of reliable operation expands
with the doctrine library.*)

## 14. Where canonical DDD keeps the process — combat as the comparative exemplar

`FightNpc` is the most sophisticated interaction so far — multi-actor (the NPC retaliating from another
thread), multi-interaction, with a cross-aggregate atomic consequence (#93's corpse) — which makes it the
right site for the comparative question the showcase exists to answer. Staring at `Npc` and `ItemTemplate`
reveals nothing about how a fight happens; reading the use case top-to-bottom, stopping at the first relevant
`return`, reveals everything. Canonical DDD (rich aggregates, thin application services) must keep that
process *somewhere*. Where?

**Four homes, honestly inventoried.** (a) **Reified as derived state** — the `Delivery` move (the
methodology's category-error critique, temporal edition): a `Combat` aggregate, or a bank's `FundsTransfer`
status enum, is the *minutes of the meeting* — a record of the process mutated by something else, pretending
to be the process. (b) **Sagas / process managers** — the one honest first-class answer the canon developed
(Axon sagas, process managers, BPMN engines; actual banks run on Camunda). It genuinely solves durability and
long-running coordination, but writes the process *inside-out*: a state machine scattered across event
handlers plus correlation state, unreadable top-to-bottom — to learn what happens when the NPC dies, you grep
handlers. (c) **The de-facto answer** — fat application services everyone politely calls thin: 200-line
methods doing what `strikeResolvedNpc` does with none of the discipline (no presenter, blanket transaction,
leaking exceptions, no named actor), over anemic aggregates, beneath rich-model rhetoric. (d) And this design
also has a process manager — the animate policy — reduced to its minimum (below).

**The representation argument.** The saga represents the process as *data* (an event log) or as a *state
machine* (saga states, a BPMN diagram); both must be reconstructed to answer "what happens when X". The use
case represents the process as **control flow**: text order is scenario order, each `return` closes one
stripe. That is the real competition — a representation choice, not a purity contest — and it is the precise
content of the "stop at the first relevant return" reading property.

**The `Combat`-aggregate thought experiment fails on four independent axes.** *Boundary:* `Player` and `Npc`
already own their hit points and lifecycles; `Combat` either duplicates that state (two sources of truth) or
holds their ids and enforces nothing — a correlation record wearing an aggregate costume. *The open world:*
combat is not an enclosed episode — `move` and wander must stay possible mid-fight, so the aggregate must
either give up its invariants or become a lock every scene-affecting interaction checks in with, serializing
the very parallelism the design showcases (the aggregate-as-lock "solves" contention by eliminating it; the
§5 doctrine detects it and gives the loss per-scenario meaning instead). *Initiative:* an aggregate cannot
act; the retaliation needs a scheduler and a dispatcher outside the model in every possible design —
canonical DDD just has no first-class name for where (§8 does: the policy and the command channel).
*Entropy:* inject `Dice` into the aggregate, or roll outside and hand values in — at which point the rich
aggregate has degenerated into a functional core fed values, i.e. this methodology without admitting it. What
the model rightly keeps is the process's **residue in state** — the dispositions `hostile`, `HitPoints`,
`provoked()` — and nothing else: §12's thesis running live (no `CombatStatus` enum anywhere, yet
struck/provoked/slain/got-away fully enforced).

**The policy is a saga reduced to memorylessness.** The animate policy carries no correlation id, no step
counter, no process instance: intent is *re-derived from persisted stance every tick*, and the executing
interaction *re-validates at execution* (`npcStrikesPlayer`'s presence/alive/co-location checks — the general
shape of any decision-executed-later; a fraud re-check at clearance time is the same block). Saga state is
replaced by re-derivation — the reconciliation-loop shape §8 records — and the substitution is available
*because* the dispositions live in the model where the loop can re-read them. This is (d) above given its
name: not "no process manager", but the process manager with its state dissolved into the domain.

**The §12 thesis, generalized.** §12: the aggregate-as-state-machine is a compression artifact of an anemic
application layer. The combat comparison generalizes it: **the fat aggregate is a compensation artifact of a
distrusted application layer.** The canon says thin service, rich aggregate; the gravity of cross-aggregate
rules, ports, and transactions says otherwise, so in practice the process lands in the service
*unacknowledged*. Clean DDD's move is to stop being embarrassed about that gravity: name the procedure, give
it discipline (void interactions, checkpoints, terminal presentation, a named initiating actor), and test it
against its spec.

**The distrust was rational — the compensation has a history, and its premise has expired.** The thesis above
is not a charge of ideology against the canon. When the Blue Book appeared, the era's use-case class *was* the EJB
stateless session bean — the J2EE Session Facade over anemic entity beans, DTOs everywhere (the pattern catalog's
first edition even called them "Value Objects"), transactions declared per method — and it was bound to its
container: no dependency injection into a plain core, mocking in its infancy, so the only way to verify the
application layer was to deploy it. A layer verifiable only by deployment *deserves* distrust, and moving the
defense into the model — the one place a plain unit test could reach — was the sound response, not a doctrinal
error. What followed compounded it. The POJO reaction (Spring, Hibernate, the anemic-model critique) discarded
the use-case layer along with EJB, because it *looked like* the facade; the enterprise-patterns taxonomy offered
Transaction Script *or* Domain Model, framing procedure as the simple-domain choice and leaving no name for
procedural orchestration over a rich functional core; and the ORM's Unit of Work erased the procedure's own
text — the save step dissolved into dirty checking, the transaction boundary into an annotation (§5's explicit
demarcation had nowhere left to live). Every condition that made the application layer untestable is now gone —
a framework-free core, constructor injection, mocked ports, ArchUnit gates — so the move above is *available*,
not merely argued for; the compensation outlived its cause as doctrine.

Two refinements keep this honest. **One force survives: distribution.** A procedure cannot hold a transaction
across services, so where aggregates live in different stores, aggregate-local consistency plus events is a
requirement, not a compensation — the same bound "consistency scoped by scenario" (below) draws at the single
transactional resource. **And the revival came back at the wrong grain.** When the procedure returned —
hexagonal ports, the Clean Architecture interactor, CQRS command handlers — it returned as a single-method
`execute()` or one handler per command: Larman's *system operation*, not Cockburn's *user goal* (§4's lineage).
The goal level — several interactions under one goal, several actors, the outcome stripes — never came back, and
it is the piece this project restores. `[thread #5]` Finally, the doctrine was *thinkable* in the late 1990s but
not *affordable*: always-valid immutable VOs meant hand-written `equals`/`hashCode`/withers against a JavaBeans
convention that demanded no-arg constructors and setters, `doInTransaction(() -> …)` meant anonymous inner
classes, and §13's compile-time exhaustiveness waited for sealed types. §13's economics inversion therefore has a
pre-LLM first half — modern Java, Lombok, Mockito, ArchUnit, Testcontainers — which the human-AI pairing
completes. (Promotion candidate, flagged not promoted: *the canon's fat aggregate was a rational compensation for
an application layer that could not be tested in isolation (the EJB session facade); the POJO reaction discarded
the use-case layer with EJB, the Transaction-Script-vs-Domain-Model taxonomy left procedural orchestration over a
functional core unnamed, and the ORM's Unit of Work erased the procedure's text; the testability premise has
expired, distribution is the one force that still binds, and the procedure's revival returned at the
system-operation grain, leaving the user-goal grain unrestored.*)

**Consistency scoped by scenario, not by aggregate.** `[thread #3]` Vernon's one-aggregate-per-transaction
rule is a consequence, not a principle: when the aggregate is the *only* construct that can declare "these
commit together", a transaction cannot be allowed to span two of them, and cross-aggregate consistency is
exiled to events and eventual consistency. Use-case-owned demarcation dissolves the premise: the slain
branch's version-checked `Npc` delete + `Item` inserts is a **scenario invariant** ("no death without a
corpse, no corpse without a death") declared by the layer that owns it. The canonical alternative — an
`NpcSlain` event and a corpse-spawning handler — forces an observable half-state (a `look` between the two
transactions sees a dead NPC and no remains) as ceremony, not choice. Eventual consistency becomes something
chosen where genuinely wanted, not imposed by the building blocks.

**Two honest bounds, so the showcase does not overclaim.** *A `Combat` aggregate could still earn
existence* — by §12's continuation-set criterion, on evidence of episode-scoped state with real invariants:
turn order, initiative, aggro tables, multi-NPC coordination, flee cooldowns. Combat today is memoryless
between blows, so the aggregate would be speculation; the claim is "evidenced, never presumed", not "never".
*And the bank analogy holds for shape, not durability:* a strike command is re-derivable from persisted
stance (lost, it costs one round — §8's loop-is-the-retry), while a transfer leg is a fleeting fact whose
loss is unrecoverable; §8's durability-follows-the-source rule answers differently there, and the saga's
durability machinery is a legitimate answer to a requirement this domain lacks. The critique of the saga
stands on readability and process representation — which is where it should stand, because on durability the
saga wins. (Promotion candidate, flagged not promoted: *canonical DDD keeps the process as reified derived
state, in sagas/process managers, or in fat application services pretending to be thin; the use case is the
readable alternative — process as control flow, text order = scenario order — and a polling policy over
persisted dispositions is a saga reduced to memorylessness; the fat aggregate is a compensation artifact of a
distrusted application layer, and one-aggregate-per-transaction is an artifact of the aggregate being the
only consistency-declaring construct — a first-class use case scopes the consistency unit by scenario
outcome, with the honest bounds that episode-state invariants can still mint a process aggregate by the
continuation-set criterion, and fleeting facts still need the saga's durability machinery.*)

## Non-doctrinal project decision

- **`.claude/` is versioned.** The memory files capture the Clean DDD reasoning, which is
  itself part of what the project shares with the community, and the author wants them backed
  up for reinstalls. Only `settings.local.json` stays git-ignored (machine-local paths,
  username, JDK location). Committed `.claude/` content is kept institution-neutral; the
  methodology `@`-refs in the project `CLAUDE.md` are author-local provenance that will not
  resolve in a fresh clone. (Not Clean DDD doctrine — recorded here only because it explains
  why these notes are public.)
