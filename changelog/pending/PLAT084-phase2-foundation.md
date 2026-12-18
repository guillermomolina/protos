- PLAT084: Transport the effective Prelude in its own invocation header
  position, written before the callee is entered from the invoked Closure,
  otherwise from the caller. The caller slot carries only null or the exact
  caller Activation.
- Remove the caller Prelude demand (`NEEDS_CALLER_PRELUDE`), its lowering
  analysis and the stack-walk recovery of an untransported Prelude.
- Transport the caller's dynamic-control owner (Task, deferred I/O
  operation, deferred release or direct dynamic-control state) in its own
  invocation header position.
- Construct and signal standard Errors from the invocation's own effective
  Prelude and dynamic-control state: failing control conditions, loop Closure
  and Boolean result checks and unsupported numeric operands neither
  materialize nor publish an activation and no longer demand the exact caller
  activation; caller-side selection failures are constructed from the
  caller's effective Prelude; handler selection on root crossing reads the
  crossed invocation's own transported dynamic-control state.
