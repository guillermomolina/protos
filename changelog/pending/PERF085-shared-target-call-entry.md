- Calls to different Closures that share the same code now check the language and
  lowering phase of the Closure's execution plan once, when the call site caches
  the target. A cache hit compares only the call target and checks the phase on
  the cached root. On the JVM, in steady state, tokenizing a large source with
  `std:source/lexer` takes about 6 % less time and parsing one with
  `std:source/parser` about 5 % less.
