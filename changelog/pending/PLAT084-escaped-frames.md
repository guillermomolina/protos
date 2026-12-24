- Function calls keep their local variables alive after returning only when a
  Closure, an object body or `context` can still reach them. Calls whose
  internal activation only passed information to another call no longer pay for
  it. Language behavior does not change.
