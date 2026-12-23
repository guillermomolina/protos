- Return directly from the running function when `^` or `return` targets its own
  invocation, instead of raising an internal control transfer that the caller
  catches. Returns to an outer invocation and `InvalidReturn` are unchanged.
