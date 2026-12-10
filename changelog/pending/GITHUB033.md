- Compile the JVM product and Java tests once in CI and reuse the verified build
  across Java, Protos and Native Image build consumers. Run the existing foreign
  provider coverage in nine independent partitions against one portable JVM
  distribution and one external FFM provider. Reuse the production Native Image
  for independent Native regressions, with the exact portable JVM artifact
  for LSP parity. Require isolated real Wayland Clipboard
  interoperability for both JVM and Native in the pinned Fedora environment,
  with exact artifact identity, checksums, retained diagnostics, retry-aware
  evidence and aggregate acceptance.
