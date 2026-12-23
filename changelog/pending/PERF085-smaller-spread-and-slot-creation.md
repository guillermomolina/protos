- PERF085: Expand an Array argument with a direct copy, without publishing a
  snapshot of it, and create an object slot with one property access instead of
  two. Large functions that use them compile to less code.
