- PERF085: The compiler now knows that a materialized activation is never null,
  so large Closures with name-based lexical reads no longer compile first into
  code that is discarded immediately. Observable behavior is unchanged.
