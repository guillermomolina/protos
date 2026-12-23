- PERF081: The terminal desktop measures the horizontal extent of long editor
  lines in bounded batches of complete graphemes instead of one Screen call per
  grapheme. Widths stay exact, including tabs and unsupported graphemes. Adds
  the `protos/benchmarks/ui/LongLine.protos` workload.
