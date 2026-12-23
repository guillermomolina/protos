- PERF085: Read the invocation owner once when a numeric operation looks up its
  Prelude. A long numeric loop whose exit had not run yet was compiled into code
  that was discarded immediately, up to the point where the loop stayed in the
  interpreter.
- PERF085: Tell the compiler that a published activation is never null. A large
  root that reads names by lexical lookup, such as the JSON parser, could again
  be compiled first into code that was discarded.
