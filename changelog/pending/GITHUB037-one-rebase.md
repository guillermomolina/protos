- GITHUB037: The integration coordinator now rebases one Pull Request at a time.
  It waits until the CI run of the current candidate ends, with any result,
  before it rebases the next one, and a Pull Request that failed its FULL
  validation goes after the others. Every wait has a limit, and an execution
  every 30 minutes recovers from missed events. A finalized Pull Request whose
  acceptance failed, or one that GitHub does not allow the coordinator to
  update, no longer stops the rest of the queue.
