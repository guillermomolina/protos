- GITHUB037: Only one FULL CI validation now runs at a time; the others wait in
  a queue without replacing each other, and any failure, cancellation or
  timeout lets the next one start. The lightweight acceptance of finalized Pull
  Requests stays outside the queue. A new push cancels the earlier run of the
  same Pull Request, and a candidate whose Pull Request was closed or whose
  head or base moved while it waited fails before any test starts. The FULL
  lanes moved to `.github/workflows/validation.yml`, with a time limit of 30
  minutes or less for each lane defined there.
