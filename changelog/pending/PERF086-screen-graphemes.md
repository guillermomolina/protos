- PERF086: `std:terminal/screen` measures each distinct one-scalar grapheme
  once per Screen and reuses its record in later `put` and `textWidth` calls,
  instead of repeating the Unicode property lookups for every written cell.
  Widths, refusals, Errors and locale handling are unchanged.
