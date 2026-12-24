- PLAT084: Method calls and indexed reads, writes and `size` on Maps and other
  objects with their own internal representation, and other method calls on
  Arrays, now reuse the selected method at each call site. Before, they
  repeated the complete lookup on each call. No semantic change.
