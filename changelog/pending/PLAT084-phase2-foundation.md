- PLAT084: Separate lexical provenance from invocation execution authority and
  transport Task independently of the method home and exact caller in the
  compact invocation header.
- Recover execution authorities without publishing unobserved ancestor
  activations or materializing virtual frames merely to locate them. Retain
  exact caller identity when explicitly required.
- Seal caller provenance into the source interpreter frame retained by a
  suspended continuation, including compiled invocations with profiled
  argument arrays. Preserve Task, ReturnHome and Context identity across
  suspension and resumption.
- Extend regression coverage for caller demand, invocation authority, lexical
  provenance, compiled argument profiling and continuation composition.
