- Eliminate redundant Maven lifecycle traversals in integrated local validation,
  reducing `make check-all` to one JVM package preparation and reusing its
  compiled artifacts for Native Image analysis, Java smoke tests and Protos
  Core validation.
- Reuse identical packaged Core resources through content-based comparison,
  preserving resource metadata and detecting missing, modified and residual
  files and directories.
- Preserve standalone target preparation, exhaustive CI validation and all
  existing Truffle compilation controls.
