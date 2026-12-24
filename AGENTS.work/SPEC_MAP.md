# Protos canonical specification map

## Canonical specification authority

The normative specifications under spec/ define Protos. Everything else
implements, tests, explains, records, or uses them. Not every file under
spec/ is normative: changelogs, ledgers, agent instructions, OPEN/PENDING
material, and exploratory documents do not become language semantics merely
by residing there. If implementation, tests, or documentation disagree with
the normative specification, investigate and report the contradiction.

Core documents: spec/PROTOS_LANGUAGE_SPEC.md (language model and observable
semantics) and spec/PROTOS_GRAMMAR.md (lexical structure, syntax, precedence,
parsing rules, mandatory desugarings, canonical semantic AST).
spec/runtime/ABSTRACT_RUNTIME.md is an informative execution model, not
normative authority.

Domain owners:

- spec/semantics/OBJECT_MODEL.md — object-model semantics.
- spec/semantics/EXECUTION_AND_CONTROL.md — execution contexts,
  lookup/evaluation, iteration/control semantics.
- spec/semantics/CALLABLES.md — Closure capture and callable/invocation
  semantics.
- spec/semantics/MODULES.md — module semantics.
- spec/semantics/ERRORS.md — Error semantics.
- spec/semantics/VALUES_AND_COLLECTIONS.md — value-family, equality/identity,
  indexing, and collection semantics.
- spec/auth/JWT.md — strict HS256 compact JWT issuance/verification, policy, time, claims, limits and authenticated-output boundary (D246-C).
- spec/encoding/BASE64URL.md — strict, unpadded, canonical reusable Base64url codec (D246-C).
- spec/semantics/CRYPTO.md — ordinary Actor-local Standard Library
  HMAC-SHA256 module operations, exact Bytes admission, limits, full-tag
  verification, and private backend failure semantics (D244-C).
- spec/semantics/XML.md — secure DTD-free XML 1.0 Standard Library processing,
  namespace-aware data records, incremental parsing and serialization,
  resource budgets, and explicit text-I/O composition (D268-R1).
- spec/semantics/SOURCE_ANALYSIS.md — Standard Library lossless lexical analysis, highlighting and written Surface AST parsing.
- spec/semantics/HTML.md — std:html structured HTML generation, ordinary
  frozen node data, contextual escaping, compact serialization, conservative
  URI admission and deterministic resource limits (D267-C1-R1).
- spec/semantics/INTERNATIONALIZATION.md — ordinary std:i18n/locale,
  std:i18n/catalog, std:i18n/translator and std:i18n/plural Standard Library
  language tags, immutable catalogs, ordered translation, strict templates,
  CLDR 49 cardinal plurals and resource limits (D289-C1-R1).
- spec/semantics/MATCHING.md — matching protocol, matcher outcomes,
  structural projection.
- spec/semantics/OBSERVABLES.md — ordinary std:observable Standard Library
  explicit Actor-local Observable values, identity-based synchronous
  subscriptions, per-source emission guard and on-demand Computed values with
  explicit invalidation (D288-C1).
- spec/io/IO_CORE.md — cross-cutting I/O capability, commitment, lifecycle,
  wrapper semantics.
- spec/io/BYTE_IO.md — byte-I/O protocol semantics.
- spec/io/TEXT_IO.md — encoding and text-I/O semantics.
- spec/io/FILESYSTEM.md — filesystem authority, File, Path, file-URL
  semantics.
- spec/io/PROCESS_IO.md — Process I/O bootstrap, environment/arguments,
  standard streams, Process-local I/O authority.
- spec/io/EXTERNAL_PROCESS.md — independently granted external OS
  execution capability, direct child launch, byte endpoints,
  child lifecycle, cancellation, custody and cleanup semantics.
- spec/io/COMMANDS.md — ordinary std:io/commands Standard Library
  external command descriptions and ordered byte pipelines over an
  explicitly supplied execution capability.
- spec/io/TERMINAL.md — ordinary std:terminal/screen Standard Library
  interactive Screen: explicit controlling-terminal acquisition, RootActor
  ownership and exclusivity, logical cells, Unicode admission, explicit
  presentation, synchronous input events and Closable close (D260-B1).
- spec/io/CLIPBOARD.md — ordinary std:clipboard Standard Library explicit
  synchronous UTF-8 text exchange with the CLIPBOARD selection of one Wayland
  seat over ext-data-control-v1, cooperative poll() service and idempotent
  synchronous close (D287, I205).
- spec/ui/WIDGETS.md — ordinary std:ui and std:ui/terminal Standard Library
  semantic widget prototypes and keyboard-only modal terminal presentation
  (D290-C1-R1).
- spec/io/TIMING.md — independently granted monotonic Timing capability,
  one-shot timers, Future deadline observation, lifecycle and delegation.
- spec/io/NETWORK.md — network I/O semantics.
- spec/io/ENTROPY.md — independently granted secure Entropy capability,
  operation, security and transfer-boundary semantics.
- spec/io/HTTP.md — Standard Library HTTP/1.1 facilities: single-request
  server std:http/Server (D215, §§1–13), optional continuous hosting
  std:http/Host (D216, §15) and single-exchange client std:http/Client
  (D218-B, §16) semantics.
- spec/io/TLS.md — Standard Library client TLS std:tls/Client (D220–S12)
  semantics.
- spec/concurrency/FUTURES_AND_TASKS.md — Core Future/task semantics.
- spec/concurrency/ACTORS.md — Core Actor semantics.
- spec/concurrency/PARALLEL_EXECUTION.md — Core isolated-parallel (P)
  semantics.
- spec/concurrency/DISTRIBUTED_RUNTIME.md — Process/Node/Cluster/Group/
  distributed-runtime semantics.

protoslang/protos-project-docs:docs/project/history/protos-docs-2026-11-15/docs/design/CONCURRENCY_DESIGN.md
is entirely non-normative.
