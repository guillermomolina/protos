- PERF085: Read the invocation owner once when a numeric operation looks up its
  Prelude. A long numeric loop whose exit had not run yet was compiled into code
  that was discarded immediately, up to the point where the loop stayed in the
  interpreter.
