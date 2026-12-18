# Project boundaries and contribution policy

Protos-owned runtime and reusable library software belongs to Core or the
Standard Library. Bundled developer Tools remain part of the toolchain.

The Package System supports ordinary application distribution and dependency
management, including independently maintained first-party applications.

Official standalone applications may be developed and distributed independently
of the Protos toolchain, including through `guillermomolina/protos-tools`.
They consume documented public Protos contracts and receive no privileged
runtime access or implicit authority. Protos must not depend on these
applications.

No independently managed first-party package may replace Core or the Standard
Library. Reusable mechanisms and missing public capabilities belong to their
canonical owners in Protos.

Examples and test fixtures may exercise the Package System without becoming
production dependencies.

## Contributions

- Durable project records live in guillermomolina/protos-project-docs under
  its role-first layout (AGENTS.work/REFERENCE.md). A durable record MUST
  NOT be forced into a product commit: publish the product commit first,
  then the record naming the exact revision.
- AI-assisted and AI-generated contributions are allowed. Do not reject,
  devalue, or impose additional requirements on a contribution solely
  because AI produced it; do not require prompt transcripts or model logs.
  Include the AI-assistance disclosure requested by CONTRIBUTING.md; never
  fabricate human authorship or review. For substantive AI-generated work,
  seek an independent review when practical (a separate agent requires
  explicit human approval under Human-executor mode).
