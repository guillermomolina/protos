- Add Protos-first `std:io/files.readBoundedBytes(fs, path, maxBytes)` for strict
  existing regular-file loading with an explicit inclusive octet limit,
  sequential bounded reads, no partial result and retained File cleanup custody.
