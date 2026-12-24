- PERF085: A call site keeps its inline cache entry when the called function
  asks for its exact caller for the first time. Before, the entry died during
  that call, so a caller compiled before its next call was compiled as if the
  call had never run and its code was thrown away on reaching it. No observable
  behavior changes.
