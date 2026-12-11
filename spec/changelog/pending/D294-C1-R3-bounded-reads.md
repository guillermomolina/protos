### D294-C1-R3 — Bounded regular-file reads

- Extend the Standard Library file operations in `spec/io/FILESYSTEM.md`
  with `readBoundedBytes`.
- Require an explicit inclusive byte limit, strict existing-file selection,
  bounded reads with at most one extra octet, and existing File custody and
  cancellation semantics.
- Preserve the Core Filesystem surface and all existing library operations.
