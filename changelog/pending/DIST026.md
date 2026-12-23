- DIST026: `dist/install.sh --portable` installs the published Portable JVM
  distribution with manifest, checksum, layout and full-inventory verification.
  It uses the exact external GraalVM found through `PROTOS_JAVA`, `JAVA_HOME`
  or `PATH`, and never installs Java. Native remains the default, with no JVM
  fallback. Portable versions are managed as `vX.Y.Z-jvm` beside Native ones;
  `--portable` and `--native` switch explicitly, and an installation without
  either option is refused while Portable JVM is active.
