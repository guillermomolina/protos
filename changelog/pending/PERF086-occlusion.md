- PERF086: the desktop of `std:ui/terminal` no longer paints cells that a later
  window or the overlay hides. A window whose interior is completely covered
  does not draw its content, and backgrounds and shadows skip covered cells.
  The final image is unchanged.
