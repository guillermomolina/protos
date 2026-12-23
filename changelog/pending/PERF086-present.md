- PERF086: `present` of `std:terminal/screen` hands the native library only the
  cells that changed since the previous publication, instead of the whole image.
  The first publication, one after a resize and `forceRedraw: true` still write
  every cell. The published image and all Errors are unchanged.
