- PERF091: Add an opt-in Regex benchmark, `protos/benchmarks/regex/Run.protos`,
  that separates subject decoding, impossible start positions, active threads
  and match construction.
- PERF091: Speed up `std:regex/regex` searches: skip positions whose scalar
  cannot begin a match, and stop keeping per-position counters and iteration
  identities for `+` and `*` over bodies that always consume input. Threads now
  advance in place, skipping states without effect, and allocate only when they
  branch or consume a scalar. Matching results are unchanged.
