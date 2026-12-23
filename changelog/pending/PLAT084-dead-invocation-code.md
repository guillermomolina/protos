- PLAT084: Remove the invocation-header constructors and accessors that no
  production path used, and the call-node branches whose two outcomes were
  identical. Tests that enter a call target directly now build their headers
  through the dispatcher's own operations. Caller recovery no longer handles
  resumed continuations, because a suspended Task keeps its callers on its own
  thread's stack. No behavior change.
