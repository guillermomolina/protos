- `PERF092`: `slice`, `take` and `drop` of `std:collections/array` no longer copy
  the whole source Array to read a part of it. Their cost now depends on the size
  of the result, and the cost of `zip` on the shorter Array. Arrays made by a
  descendant of `Array`, and Arrays with their own `at`, `size` or `parent` slot,
  are still copied in full. Results are still fresh, open and shallow.
