- Optimized the Standard Library TOML parser and encoder entirely in Protos:
  - Eliminated redundant UTF-8 conversions through byte-range parsing.
  - Unified key recognition, string decoding and chunked collection builders.
  - Optimized arbitrary-precision integer parsing, decimal conversion,
    temporal fractions and canonical floating-point serialization.
  - Reduced intermediate allocations and repeated collection lookups.
  - Preserved semantic U+FEFF content and restricted document BOM handling
    to the document boundary.
  - Expanded TOML 1.0 and 1.1 conformance and regression coverage.
