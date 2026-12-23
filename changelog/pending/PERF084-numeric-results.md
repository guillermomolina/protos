- Numeric and comparison operations answer their value directly on the operand
  stack instead of storing it in a result local, answering a discarded status
  and reloading it. Primitive fast paths no longer look up the executing
  bytecode node or store the bytecode index. Ordering comparisons
  require a canonical Boolean of a redefined operator themselves, without a
  separate instruction. No observable change (PERF084).
