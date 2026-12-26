# Protos benchmark corpus

The benchmark corpus is non-normative. It provides deterministic workloads for comparing Protos implementations without making performance characteristics part of language semantics or conformance.

Benchmark source files use `.protos`. The source-analysis harnesses in `source/` explicitly self-time with Clock authority; other portable workloads do not self-time: an external runner controls warm-up, repetitions, timing, profiling, and implementation-specific metrics. A measurement is valid only when the workload produces its documented result.

Benchmark correctness is exposed as the program's final expression value. The
external launcher/runner owns rendering and capture of that value; corpus
workloads do not depend on an unqualified `print` binding.

Runtime configuration must accommodate the canonical workload shape rather than
rewrite it to avoid host defaults. In particular, the fixed-count micro/runtime
drivers intentionally retain their recursive repetition structure. A benchmark
runtime may provision a larger call stack when required, but that runtime option
must be fixed and recorded as part of the retained run identity.

`bin/protos` (BUG008) satisfies this requirement by always dispatching guest
execution on a dedicated carrier thread with a fixed 64 MiB call stack,
regardless of the ambient stack size of whichever thread called into the CLI.
This keeps the corpus's checked-in recursive repetition counts, including the
10,000-deep micro/runtime drivers, executable on the reference runtime without
depending on host JVM/OS stack defaults. A companion or alternative runtime that
reports comparable measurements must record its own equivalent fixed call-stack
provisioning as part of its retained run identity.

The first corpus intentionally uses only mechanisms already defined clearly enough by the current normative specifications. Algorithm variants that require a standardized growable sequence or additional iteration protocols should be added only after those contracts are defined; benchmark code must not invent missing library semantics.

Initial families:

- `micro/` — small language/runtime mechanisms.
- `algorithms/` — implementation-independent algorithms.
- `runtime/` — workloads especially relevant to delegation and dispatch.
- `collections/` — sequential closed Core/Standard-Library collection workloads.
- `concurrency/` — reserved for concurrency workloads grounded in the normative concurrency model.
- `io/` — reserved for workloads grounded in the normative I/O model.

## PERF001-E collection workload contracts

The first PERF001-E corpus extension is intentionally limited to already-closed
sequential collection behavior. It adds no collection semantics.

| Workload | Fixed work shape | Expected final value |
|---|---|---:|
| `collections/array-map` | 500 eager maps over 16 Integers; transform `value * 3` | `408` |
| `collections/array-filter` | 250 eager filters over 32 Integers; retain values `< 17` | `136` |
| `collections/array-reduce` | 1000 eager left reductions over 32 Integers | `528` |
| `collections/array-sort` | 100 stable merge-sort runs over the same 32-Integer permutation | `321601` |
| `collections/map-lookup-update` | 1000 `Map.at`/`atPut` update-and-lookup steps over 16 Integer keys | `1250` |
| `collections/set-algebra` | 250 `union`/`intersection`/`difference` rounds over two overlapping 16-member Sets | `240808` |

Comparison-language implementations must preserve these explicit loops,
collection sizes, callback work, inputs and observable results. They must not
replace the Array or Set algorithms with host bulk primitives when that would
perform materially different work.

## PERF001 corpus ownership and external-runner boundary

This directory is the canonical Protos-language workload corpus for PERF work.
A benchmark run must pin the exact Protos Git commit from which these sources are
consumed.

External benchmark infrastructure may live in a companion repository. That
infrastructure owns containers, runners, comparison-language implementations,
raw measurements and reports; it does not replace these Protos workload sources
or own PERF lifecycle state.

For algorithm-equivalent comparisons, the companion implementation must preserve
the same logical input, work shape and observable result. Benchmark execution
must validate correctness before accepting timing data.

These `.protos` programs do not self-time. Startup, warmup and steady-state timing
boundaries are owned by the external runner. When Docker is used, container
creation/start latency is outside the Protos language-startup measurement unless
a separately labelled container-start metric is intentionally being measured.

The complete PERF001 methodology and cross-repository publication contract are
recorded in [`PERF001 benchmarking methodology`](https://github.com/protoslang/protos-project-docs/blob/main/docs/project/work/PERF001/PERF001_BENCHMARKING.md).

Source-analysis workloads live in `source/`. Run `protos --allow-clock protos/benchmarks/source/Run.protos 5` or `protos --allow-clock protos/benchmarks/source/ParserRun.protos 5 2` from the repository root. See [the source-analysis guide](../../docs/guide/library/source.md).

## SHA-256 diagnostic benchmark

`crypto/Run.protos` is an opt-in diagnostic for the ordinary Protos
`std:crypto/sha256` implementation. It is not part of the portable correctness
corpus or of the integrated test suite. Run it from the repository root:

    protos --allow-timing protos/benchmarks/crypto/Run.protos [repetitions]

`repetitions` defaults to 3 and must lie in `1..100`. Each payload is built
before measurement with the deterministic pattern `byte[i] = i.mod(256)`. The
program times only the `digest` invocation with the explicitly granted
monotonic Timing capability (`timing.monotonicNanoseconds()`); input
generation, hexadecimal conversion, comparison and reporting are outside the
measured interval. Without `--allow-timing` every digest is still validated and
durations are reported as zero.

For each payload the first invocation is reported as `sample=first` and the
later invocations over the same input as `sample=subsequent`. A first
invocation inside a running process is not a cold process start. Every line
reports the payload size, sample category, repetition index, elapsed
nanoseconds and the validated digest. No throughput threshold is asserted.

| Bytes | Expected SHA-256 |
|---:|---|
| 6932 | `1194c764c79e1b4157dd706929b4e91393d7252635ccf98f15ea189bc984c285` |
| 65536 | `7daca2095d0438260fa849183dfc67faa459fdf4936e1bc91eec6b281b27e4c2` |
| 1550857 | `a42fba004fe0128f50efc0c64cbb2f0f8f01a82e0ddb16b31de543fe8770535e` |

The 6932- and 1550857-byte sizes reproduce payload sizes reported during
website acceptance; their contents are the deterministic pattern, not the
website files.

## Regex diagnostic benchmark

`regex/Run.protos` is an opt-in diagnostic for `std:regex/regex`. It is not part
of the portable correctness corpus or of the integrated test suite. Run it from
the repository root:

    protos protos/benchmarks/regex/Run.protos [workload] [lines] [rounds]

The defaults are `all`, 1024 lines of 93 scalars, and 3 rounds. Select one
workload per process when the first round matters: with `all`, later workloads
run on code that earlier ones already warmed up. Every round validates its
result count. There are no timing thresholds.

| Workload | Isolates |
|---|---|
| `decode` | Decoding the subject, with no search |
| `absent-literal`, `absent-sequence` | Start positions where no match can begin |
| `selective` | A narrow set of first scalars, one match per line |
| `alternatives` | Three literal alternatives |
| `words` | Word boundaries and many short matches |
| `broad` | A thread active at almost every position |
| `split` | Field construction without captures |
| `short-lines`, `short-lines-absent` | One search per 92-scalar subject |

## Long-line desktop workloads

`ui/LongLine.protos` draws one document holding a single long logical line in a
desktop, for ASCII, tabs, mixed Unicode and unsupported graphemes, with a
short-line control of equal size. Its Screen uses the public grapheme
segmenter with fixed widths. Model construction, first draw, second draw and the
draw after an edit are timed separately, and attribution phases compare
individual with batched measurement:

    protos --allow-timing protos/benchmarks/ui/LongLine.protos

The final value must be true. The argument `limit` runs one size near the
payload limit instead of 16 KiB and 64 KiB. There are no timing thresholds.

## Editor workloads

`ui/Editor.protos` uses the real std:ui/editor and std:ui/terminal modules with a
bounded counting Screen backend. It covers 1 KiB, 64 KiB and 1 MiB
long-line/many-short-line documents, repeated typing/navigation, bounded inverse
undo/redo, a small viewport over a large document, an extensive combining
cluster, and near-limit mixed ASCII and mixed Unicode documents with insertion
and deletion at the beginning, middle and end, replacement, undo/redo, and
edits followed by presentation refresh and redraw. Run it from the repository
root:

    protos --allow-timing protos/benchmarks/ui/Editor.protos

Initial segmentation, construction, first draw, redraw, navigation, long-line
scrolling, replacement, insertion, deletion, undo, redo and presentation phases
are timed separately with the explicitly granted monotonic Timing capability;
without `--allow-timing` every workload is still validated and durations are
reported as zero. A progress line precedes every expensive phase, and repeated
phases report progress at bounded intervals (at most every 5 rounds for
replacement, undo and redo). The final value must be true. There are no timing
thresholds.

A small deterministic latency diagnostic runs instead of the stress workload
when the first application argument is `latency`:

    protos --allow-timing protos/benchmarks/ui/Editor.protos latency

For near-limit mixed ASCII and mixed Unicode documents it separately measures
complete initial segmentation, construction, first draw, and, at the beginning,
middle and end, one single-character replacement of a whole grapheme cluster,
its undo and redo, one single-character insertion, the draw of that new
revision, an unchanged-revision redraw and one single-character deletion. Each
operation validates its exact resulting content and selection. The diagnostic
does not replace the complete workload, and its durations include the remaining
whole-document work (String reconstruction, logical lines, highlighting and
projection), not only incremental segmentation.
