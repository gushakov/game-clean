-- Countable items (issue #124): every item remembers the authored kind it was minted from, and a
-- countable kind's instances are interchangeable.
--
-- `kind_ref` is the authoring handle of the item's template (the seed entry's id, e.g. `itm3`),
-- copied onto every instance like `opens` — an opaque handle, not a foreign key: there is no
-- persisted template for it to reference. The model only compares it, grouping countable items into
-- piles at read time. Each item keeps its own row; a pile is never stored.
--
-- The domain invariant (a countable item has a kind and is no container) is the construction gate's,
-- checked on every boot by the seed gate, not a database constraint — the `currency` precedent.
--
-- No backfill: the authoring handle was never stored, so existing rows keep a null kind and stay
-- non-countable, listed one by one as before. Reset the play volume to pick up the authored fact.

alter table item
    add column kind_ref varchar(64),
    add column countable boolean not null default false;
