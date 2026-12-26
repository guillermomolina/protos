- `GITHUB039`: a Pull Request can now open the next implementation minor
  series. It adds `changelog/pending/NEXT_SERIES` with the first version of the
  series, and its finalization sets that version, archives the closed series in
  `changelog/CHANGELOG-X.Y.md` and starts `CHANGELOG.md` again. Only the owner
  approves a series, in `tools/merge_metadata/approved_series.txt` on `main`;
  0.5.0 is approved. Other Pull Requests still increment PATCH.
