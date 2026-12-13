The APL Part 5 notice below also covers `repl-future-progress.txt`, whose exact REPL input format is preserved. This input is a reproduction witness, not a conformance suite. Piped input cannot measure progress while waiting for the next input; the staged JUnit witness does that.

These resources and the related tests serve distinct purposes:

- **Historical reproduction of BUG057.** `repl-future-progress.txt` and
  `ProtosReplTest.nativeReproductionInputCharacterization` record the original
  failure as observed input; they are not acceptance criteria.
- **Ratified acceptance under D298-C2-R1.** The staged `ProtosReplTest`
  regressions encode the contract of `spec/concurrency/FUTURES_AND_TASKS.md`
  §29 (Persistent CLI REPL execution and suspension), `ACTORS.md` §24C and
  `spec/io/PROCESS_IO.md` §22/§25: progress while awaiting input (Q1), pending
  observation suspending and resuming a submitted unit (Q2), and absence of
  guest stdin in the persistent REPL (R1). `standalone-control.protos` is the
  non-REPL positive control. The `--allow-timing` tests use a long monotonic
  timer only as a genuinely pending prerequisite, never as synchronization.
- **Termination evidence.** The real CLI quit/EOF cases establish producer
  admission, timely normal exit and absence of success-path execution. They do
  not use stdout after Process termination as a mandatory cleanup witness:
  Process I/O authority is revoked during termination. The retained-state
  `ProtosActorBootstrapTest.replProcessTerminationUnwindsASuspendedProducerExactlyOnce`
  integration case establishes actual Task suspension inside `ensure` before
  requesting termination and checks exactly-once cleanup, Task/RootActor/Process
  termination, reservation release and removal of the producer's pending wait
  and continuation. A terminated suspended submitted unit's cleanup-only
  admission remains a separate audit concern; these assertions do not validate it.
- **Invalidation of suspended Task-free submitted units (pending execution).**
  `FUTURES_AND_TASKS.md` §29 rule 8: termination invalidates a suspended
  submitted unit; its continuation is never resumed, it produces no successful
  result and its wait registration is released. Each `ProtosActorBootstrapTest`
  case below runs one unit through `evaluatePersistentReplUnit` on a dedicated
  host thread, without `future()` or any Task, and establishes through
  `ProtosHostEntrySuspension.suspendedForTesting` its suspension on the exact
  pending Future, one host observer, one Task-free execution reservation, no
  implicit Task, `HostEntryExtent.NONE` and released ordinary admission (an
  observation permit is acquirable) before requesting termination. The pending
  Future is never resolved, cancelled or completed to make a case pass.
  - `replProcessTerminationAbandonsSuspendedSubmittedUnit`: Process termination.
  - `replRootActorTerminationAbandonsSuspendedSubmittedUnit`: RootActor
    termination alone invalidates the unit; the Process is then terminated by
    the host, since a graceful RootActor stop does not itself change Process
    policy.
  - `replTerminationWinsBeforeSuspendedUnitResumes`: the Future becomes ready
    through ordinary resolution while a held observation permit keeps the unit
    waiting for admission (observed by thread state and the scheduler wait
    frame); Process termination is requested before the permit is released,
    and the unit must then be abandoned under cleanup-only admission without a
    deadlock.
  - `replSuspendedSubmittedUnitAbandonmentDoesNotExecuteEnsure`: the unit is
    abandoned, not unwound, so the suspended `ensure` body does not run.

  All four require a host-side termination failure, no successful or guest-Error
  presentation, no execution after the suspension point, observer and
  reservation release, and TERMINATED RootActor and Process. This differs from
  `replProcessTerminationUnwindsASuspendedProducerExactlyOnce`, where an actual
  producer Task is cancelled and its cleanup runs exactly once. These tests have
  not yet been executed; the cleanup-only admission concern remains open until
  they are validated.
- **Standard embedding characterization pending D299.**
  `ProtosHostEntryFutureSuspensionTest` characterizes same-RootActor dispatch
  during a suspended standard Polyglot entry. It is governed by HOST-FUT-1, not
  by D298-C2-R1, and its classification is unchanged pending D299.

THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
https://github.com/guillermomolina/protos

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
the specific language governing rights and limitations under the License.
