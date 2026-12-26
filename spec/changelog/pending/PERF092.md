### PERF092 — Reflective admission in Array range operations

- `semantics/VALUES_AND_COLLECTIONS.md`: `slice`, `take`, `drop` and `zip` of
  `std:collections/array` may send `parent()` to a source Array that has no
  local `parent` slot. An override of `parent` inherited from a descendant Array
  factory may run, and one that hides overrides of `at` or `size` is outside the
  guarantee that overriding slots does not change the result. Local slots of the
  source still never affect the result.
