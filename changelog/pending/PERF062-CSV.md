- Optimize CSV parsing and encoding through indexed byte-range scanning,
  deferred field materialization, reusable chunked accumulators, and
  early quoting detection, preserving incremental parsing semantics,
  callback lifecycle, and text adapter contracts.
- Extend CSV regression coverage for arbitrary feed partitions,
  Unicode, large fields, wide rows, array independence, callback
  lifecycle, and asynchronous text adapters.
