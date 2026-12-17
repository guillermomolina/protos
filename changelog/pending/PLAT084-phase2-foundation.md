- PLAT084: Separate lexical provenance from invocation execution authority and
  transport Task independently of the method home and exact caller in the
  invocation header.
- Transport each invocation's execution authorities independently, in fixed
  invocation header positions prepared before the callee is entered: Task,
  effective Prelude, effective module key, ActorModuleState, ExecutionDomain,
  and the Task-free direct dynamic-control state, deferred I/O operation and
  deferred release execution, each in its own position. An unpublished
  invocation materializes its activation from its own arguments, without
  recovering or publishing its caller.
- Define the invocation header as Closure or published Activation, receiver
  or direct-call marker, method home, exact caller Activation or null,
  ReturnHome, Task, effective Prelude, effective module key, ActorModuleState,
  ExecutionDomain, direct dynamic-control state, deferred operation and
  deferred release, followed by the supplied arguments.
- The specialized Task transport of proven roots skips only the general Task
  preparation; the Task identity is always transported.
- Seal the exact caller at the yielding source frame, through a custom
  Bytecode DSL yield operation, before the continuation result is created.
- Remove the caller Prelude demand: the effective Prelude is always read from
  its own invocation header position. Exact caller demand is unchanged.
- Keep the lexical module origin of created Closures, including those created
  during object construction, as an immutable activation property independent
  of the effective module used for resolution.
- Construct and signal standard Errors from the invocation's own effective
  Prelude and dynamic-control state: failing control conditions, loop Closure
  and Boolean result checks and unsupported numeric operands neither
  materialize nor publish an activation and no longer demand the exact caller
  activation; caller-side selection failures are constructed from the
  caller's effective Prelude; handler selection on root crossing reads the
  crossed invocation's own transported dynamic-control state.
