- GITHUB028: Every `pull_request` CI execution now selects the exhaustive
  `FULL` validation profile (`scripts/validation_impact.py --event
  pull_request`), independent of changed paths; push and other non-PR callers
  keep impact-aware selection, and post-merge push validation is retained.
- GITHUB028: The distributed CI aggregate independently rejects non-`FULL`
  requirements and missing scoped requirements for Pull Requests, and reports
  under the stable check name `protos-pr-exhaustive` for PR executions.
- GITHUB028: Every ordinary integration into `main` now goes through a Pull
  Request for maintainers and contributors alike, with local focal checks plus
  `make check-all` and mandatory remote exhaustive validation; GitHub branch
  protection requiring the check is activated by the maintainer separately.
