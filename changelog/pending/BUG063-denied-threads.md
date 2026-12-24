- BUG063: `Closure.parallel(...)` now works in embeddings that do not permit
  guest thread creation. The isolated job runs inside the call, which returns an
  already terminal Future (D308-B2). A job that would actually suspend fails
  with an `Error` instead of an internal host exception, and a cancelling
  Context close interrupts a running job.
