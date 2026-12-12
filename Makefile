# THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
# ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
# DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
# DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
# OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
# THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
# OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
# THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
# FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
# https://github.com/guillermomolina/protos
#
# Software distributed under the License is distributed on an "AS IS" basis,
# WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
# the specific language governing rights and limitations under the License.

# Repository-local developer entry points. Keep policy in Maven and repository scripts.
.DEFAULT_GOAL := help

MVN ?= mvn
BASH ?= bash
PYTHON ?= python3
SH ?= sh
MVN_FLAGS ?=
CC ?= cc
POSIX_PROCESS_LIBRARY := target/native-libs/libprotos_posix_process.so

DIST_VALIDATE_FLAGS ?= --require-clean-source
JAVA_TEST_JOBS ?= 6
PROTOS_TEST_JOBS ?= 8
PROTOS_REPOSITORY_TEST_SCOPE ?= all
override export PROTOS_REPOSITORY_TEST_SCOPE := $(value PROTOS_REPOSITORY_TEST_SCOPE)
export PROTOS_SELECTED_LIBRARY := $(value LIB)
export PROTOS_SELECTED_LIBRARIES := $(value LIBRARIES)
# Internal release admission may reuse its already identity-verified archive.
PROTOS_FOREIGN_TEST_ARCHIVE ?=
override export PROTOS_FOREIGN_TEST_ARCHIVE := $(value PROTOS_FOREIGN_TEST_ARCHIVE)
# CI consumers select an independently identified producer bundle.
PROTOS_CI_BUNDLE ?=
PROTOS_CI_MANIFEST_SHA256 ?=
PROTOS_CI_PRODUCER_ATTEMPT ?=
PROTOS_CI_FOREIGN_PARTITION ?=
PROTOS_CI_FOREIGN_ARTIFACT_ID ?=
override export PROTOS_CI_BUNDLE := $(value PROTOS_CI_BUNDLE)
override export PROTOS_CI_MANIFEST_SHA256 := $(value PROTOS_CI_MANIFEST_SHA256)
override export PROTOS_CI_PRODUCER_ATTEMPT := $(value PROTOS_CI_PRODUCER_ATTEMPT)
override export PROTOS_CI_FOREIGN_PARTITION := $(value PROTOS_CI_FOREIGN_PARTITION)
override export PROTOS_CI_FOREIGN_ARTIFACT_ID := $(value PROTOS_CI_FOREIGN_ARTIFACT_ID)
PROTOS_TEST_SHARD_COUNT ?= 1
PROTOS_TEST_SHARD_INDEX ?= 1
# The Test Tool validates every explicit non-default pair, including empty values.
ifeq ($(PROTOS_TEST_SHARD_COUNT):$(PROTOS_TEST_SHARD_INDEX),1:1)
PROTOS_TEST_SHARD_ARGS :=
else
PROTOS_TEST_SHARD_ARGS = --shard-count '$(subst ','"'"',$(PROTOS_TEST_SHARD_COUNT))' --shard-run '$(subst ','"'"',$(PROTOS_TEST_SHARD_INDEX))'
endif
# The principal CI selects an independently verified compiled JVM build.
PROTOS_CI_JAVA_BUILD ?= 0
PROTOS_CI_JAVA_BUILD_BUNDLE ?=
PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256 ?=
PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT ?=
override export PROTOS_CI_JAVA_BUILD_BUNDLE := $(value PROTOS_CI_JAVA_BUILD_BUNDLE)
override export PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256 := $(value PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256)
override export PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT := $(value PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT)

ifeq ($(PROTOS_CI_JAVA_BUILD),1)
JAVA_SHARD_TEST_GOAL := surefire:test@default-test
else ifeq ($(PROTOS_CI_JAVA_BUILD),0)
JAVA_SHARD_TEST_GOAL := test
else
$(error Invalid PROTOS_CI_JAVA_BUILD value)
endif

JAVA_TEST_SHARD_COUNT ?= 1
JAVA_TEST_SHARD_INDEX ?= 1
JAVA_TEST_SHARD_DIR ?= target/java-test-shards
JAVA_TEST_SHARD_TOOL := $(PYTHON) tools/ci_java_test_shards.py
JAVA_TEST_SHARD_PLAN := $(JAVA_TEST_SHARD_DIR)/plan.json
JAVA_TEST_SHARD_INCLUDES := $(JAVA_TEST_SHARD_DIR)/shard-$(JAVA_TEST_SHARD_INDEX).includes
JAVA_TEST_SHARD_REPORTS := target/java-test-reports/parallel-$(JAVA_TEST_SHARD_INDEX)
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
JAVA_SERIAL_REPORTS ?= target/java-test-reports/serial
else
JAVA_SERIAL_REPORTS ?= $(if $(filter 1,$(JAVA_TEST_SHARD_COUNT)),,target/java-test-reports/serial)
endif
JAVA_TEST_SHARD_ARGS = --directory $(JAVA_TEST_SHARD_DIR) --count $(JAVA_TEST_SHARD_COUNT) --index $(JAVA_TEST_SHARD_INDEX) --serial "$(JAVA_SERIAL_TESTS)" --excludes "$(JAVA_PARALLEL_EXCLUDES)"

# Explicit Native Image build, tests and clean; separate from regular make test.
NATIVE_TEST := scripts/native-test.sh
NATIVE_BIN := target/native/protos
NATIVE_INIT_ARGS := target/native-image-init.args
NATIVE_TLS_TESTS_BIN := target/native-tests
NATIVE_TLS_TEST_REPORTS := target/native-test-reports
NATIVE_TLS_TEST_IDS := target/maven-surefire-plugin-test-ids
NATIVE_TLS_TEST_PACKAGE := com.guillermomolina.protos.execution
NATIVE_TLS_TEST_CLASSES := ProtosTlsClientIntegrationTest ProtosTlsTrustTest

# DAP tests own Graal tooling state and are not safe in the class-parallel lane.
# Workspace service tests have shown cross-class parallel instability;
# keep their complete 13-test contract in the existing serial phase.
JAVA_SERIAL_TESTS := ProtosI026FDapBehaviorTest,ProtosI026FDapTransportTest,ProtosI116OptimizedDapAcceptanceTest,ProtosAud007DapPortOwnershipTest,ProtosTestToolPerf017AdmissionTest,ProtosWorkspaceRunCliTest
JAVA_SERIAL_TEST_EXCLUDES := **/ProtosI026FDapBehaviorTest.java,**/ProtosI026FDapTransportTest.java,**/ProtosI116OptimizedDapAcceptanceTest.java,**/ProtosAud007DapPortOwnershipTest.java,**/ProtosTestToolPerf017AdmissionTest.java,**/ProtosWorkspaceRunCliTest.java
JAVA_PARALLEL_EXCLUDES := $(JAVA_SERIAL_TEST_EXCLUDES)
JAVA_STRESS_TESTS := ProtosJsonParserStress

# TEST012: Standard Library ownership of ordinary Java tests. Core is the
# complement of this list within the ordinary suite; source layout is irrelevant.
JAVA_LIBRARY_TEST_CLASSES := \
	ProtosTlsClientEngineTest \
	ProtosTlsTrustTest \
	ProtosTlsClientIntegrationTest \
	ProtosHttpClientIntegrationTest \
	ProtosHttpHostFactoryIntegrationTest \
	ProtosHttpHostIntegrationTest \
	ProtosHttpLearningMaterialIntegrationTest \
	ProtosHttpServerIntegrationTest \
	ProtosHttpUrlClientIntegrationTest \
	ProtosHmacSha256FacilityTest \
	ProtosHmacSha256IntegrationTest \
	ProtosPasswordArgon2VectorsTest \
	ProtosPasswordFutureHandoffTest \
	ProtosPasswordHostedIntegrationTest \
	ProtosPasswordKdfExecutorTest \
	ProtosPasswordModuleIntegrationTest \
	ProtosResolverAuthorityTest \
	ProtosResolverBackendTest \
	ProtosResolverLookupFlowTest \
	ProtosI164ResolverCliTest \
	ProtosNetworkingIpAddressesModuleTest \
	ProtosNetworkingIpEndpointsModuleTest \
	ProtosStandardIpFamilyPlacementTest \
	ProtosStandardBufferedByteIoPlacementTest \
	ProtosStandardBufferedByteIoProtocolTest \
	ProtosBufferedByteIoPlat031FoundationTest \
	ProtosPerf006Plat031BufferedReaderCPrimeTest \
	ProtosPerf006Plat031BufferedWriterCPrimeTest \
	ProtosFilesystemLibraryConformanceTest \
	ProtosLoggingFacilityTest \
	ProtosRegexSemanticTransferTest \
	ProtosRegexUnicodeFacilityTest \
	ProtosTerminalPrivateSourcesTest \
	ProtosTerminalUnicodeConformanceTest \
	ProtosRuntimeMetadataEmbeddingTest \
	ProtosRuntimeMetadataFacilityTest \
	ProtosInspectEmbeddingTest \
	ProtosInspectFacilityTest \
	ProtosCli010InspectTest \
	ProtosUriModuleTest \
	ProtosMathIntegerModuleTest \
	ProtosMathModuleTest \
	ProtosMathSqrtAccuracyTest \
	ProtosStandardLinearAlgebraProtocolTest \
	ProtosI123CpuKernelEligibilityTest \
	ProtosCollectionsArrayAlgorithmsModuleTest \
	ProtosCollectionsArrayReduceSortModuleTest \
	ProtosCollectionsSetAlgebraModuleTest \
	ProtosCollectionsSetModuleTest \
	ProtosCollectionsSetMutationModuleTest \
	ProtosCsvModuleTest \
	ProtosJsonDataModelModuleTest \
	ProtosTomlClosureConformanceTest \
	ProtosTomlDataModelModuleTest \
	ProtosTomlEncoderDeepContainerRegressionTest \
	ProtosTomlParserArrayOfTablesRegressionTest \
	ProtosTomlParserFlatDocumentRegressionTest \
	ProtosTomlParserLexicalKeyRegressionTest \
	ProtosTomlParserLexicalStringTriviaRegressionTest \
	ProtosTomlParserNestedValueRegressionTest \
	ProtosTomlParserPathRegressionTest \
	ProtosTomlParserFloatTemporalRegressionTest \
	ProtosTomlParserIntegerRegressionTest \
	ProtosCommandLineModuleTest \
	ProtosCommandLineSpecModuleTest \
	ProtosCommandLineResultModelTest \
	ProtosLib029SqliteLifecycleTest \
	ProtosLib027CommandsIntegrationTest

JAVA_TEST_EMPTY :=
JAVA_TEST_SPACE := $(JAVA_TEST_EMPTY) $(JAVA_TEST_EMPTY)
JAVA_TEST_COMMA := ,

JAVA_LIBRARY_TEST_SELECTORS := $(subst $(JAVA_TEST_SPACE),$(JAVA_TEST_COMMA),$(strip $(JAVA_LIBRARY_TEST_CLASSES)))

JAVA_LIBRARY_TEST_EXCLUDES := $(subst $(JAVA_TEST_SPACE),$(JAVA_TEST_COMMA),$(strip $(foreach class,$(JAVA_LIBRARY_TEST_CLASSES),**/$(class).java)))

JAVA_CORE_PARALLEL_EXCLUDES := $(JAVA_PARALLEL_EXCLUDES),$(JAVA_LIBRARY_TEST_EXCLUDES)

# TEST012: exact Java smoke method selection (40 methods, 22 Core classes).
# The backslash keeps GNU Make from treating `#` as a comment.
JAVA_SMOKE_TEST_METHODS := \
	ProtosLexerTest\#lexesExactlyTheSixReservedWords+rejectsMalformedCommittedNumericSequences \
	ProtosParserFoundationTest\#parsesFoundationPrimaryExpressionsAcrossLogicalLines+parseErrorsCarryTheUnexpectedTokenSpan \
	ProtosParserMatchTest\#i176ParsesBasicContextualMatch \
	CanonicalizerFoundationTest\#canonicalizesProgramSequenceInSourceOrder \
	CanonicalizerCallTest\#lowersMemberCallToCanonicalSend+lowersContextualWhileToOrdinaryWhileTrueSend \
	ProtosSourceCompilerTest\#compilesCompleteSourceThroughParserCanonicalizerAndBytecodeLowerer+compiledObjectSourceUsesOrdinaryObjectExecution+boundedSourceCompilationPreservesClosureInvocation \
	CanonicalObjectExecutionTest\#bareObjectUsesObjectAsParentAndReturnsConstructedObject \
	CanonicalExplicitMemberMutationExecutionTest\#explicitCreationCreatesLocalSlotAndReturnsRhs+explicitAssignmentUpdatesLocalSlotAndReturnsRhs \
	ProtosPolymorphicInvocationTest\#objectCallAnswersExactCustomConstructIdentity+nestedCallInsideClosureUsesCallableLowering \
	CanonicalClosureMaterializationTest\#closureCapturesCurrentThenExistingLexicalContextsByReference+closureMaterializationDoesNotExecuteItsBody \
	ProtosLongRepresentationTest\#canonicalizesTheEntireSignedLongRangeToTheLongRepresentation+smallArithmeticStaysSmallAndOverflowPromotesExactly \
	ProtosFloatInteropTest\#finiteFloatExportsOnlyExactNumericConversions+negativeZeroPreservesSignAndNeverClaimsIntegralConversion \
	ProtosCoreBootstrapTest\#bootstrapsContextPrototypeFromDistributableCoreSource+publishesTheCompleteSharedStandardGraphFrozen \
	ProtosActorBootstrapTest\#canonicalBootstrapLoadsActorLocalModuleAndInstallsExactBehavior+executionDomainCarriesCurrentActorReferenceWithoutGlobalState \
	ProtosParallelPolyglotContextRoutingTest\#siblingAndNestedPUseTheOwningProcessContext \
	ProtosStandardFutureProtocolTest\#firstTerminalWinsUnderRace \
	ProtosStandardPolyglotEmbeddingTest\#standardJavaExampleExecutesATopLevelClosure+twoContextsAreIndependent+guestFloatAndBooleanRoundTripsPreserveTheirOrigin \
	ProtosCliTest\#cliPrintRunsProtosSourceThroughProcessStdoutWithoutDoubleEcho+printArityFailuresAreOrdinaryProtosErrors \
	ProtosTestToolCaseSelectionPublicIntegrationTest\#listCasesProjectsAuthoritativeCasePlanWithoutProgress+listCasesComposesWithExactSelectionInCasePlanOrder \
	ProtosByteIoReadDeliveryTest\#callbackInsideTheBackendCallKeepsItsSynchronousBehavior+duplicateLateCallbacksHaveOneSemanticEffect \
	ProtosStandardLibraryModuleResolverTest\#importAnswersThePublicObjectCachedPerActor \
	ProtosArrayInteropTest\#arrayExportsExactDenseIndexedState+arrayInteropIsReadOnlyEvenWhenGuestArrayIsMutable

JAVA_SMOKE_TEST_SELECTORS := $(subst $(JAVA_TEST_SPACE),$(JAVA_TEST_COMMA),$(strip $(JAVA_SMOKE_TEST_METHODS)))

# TEST012: class-parallel JUnit settings for the local scoped targets.
JAVA_LOCAL_PARALLEL_FLAGS = \
	-Djunit.jupiter.execution.parallel.enabled=true \
	-Djunit.jupiter.execution.parallel.mode.default=same_thread \
	-Djunit.jupiter.execution.parallel.mode.classes.default=concurrent \
	-Djunit.jupiter.execution.parallel.config.strategy=fixed \
	-Djunit.jupiter.execution.parallel.config.fixed.parallelism=$(JAVA_TEST_JOBS)
# TEST008: retained current-run log and slow-test guard for `make test-java`.
JAVA_TEST_LOG := target/test-java.log
JAVA_SUREFIRE_REPORTS := target/surefire-reports
JAVA_SLOW_TEST_GUARD := $(PYTHON) tools/java_slow_test_guard.py
JAVA_SLOW_TEST_BASELINE := tools/java_slow_test_baseline.txt
JAVA_SLOW_TEST_STATE := target/java-slow-test
JAVA_CONFIRM_TESTS ?=
# TEST008 follow-up: slow-test measurement is telemetry only. Slow-test
# policy, environment and measurement verdicts never own `make test`'s exit
# status. The real Java and Protos test phases remain fail-closed.
JAVA_CONFIRM_REPORTS ?= $(JAVA_SLOW_TEST_STATE)/confirmation-reports
# PERF030-F: static LocalRangeAccessor PE-index guard (check-local-range-index-pe).
LOCAL_RANGE_PE_GUARD_BASELINE := tools/java_local_range_pe_guard_baseline.json
# PERF030-G: exact expected PE reachability of every determinate sink.
LOCAL_RANGE_PE_REACHABILITY_BASELINE := tools/java_local_range_pe_reachability_baseline.json
LOCAL_RANGE_PE_GUARD_REPORT := target/local-range-pe-guard-report.json
# TEST009-A: static LocalRangeAccessor receiver/BytecodeNode PE guard.
LOCAL_RANGE_OPERAND_PE_BASELINE := tools/java_local_range_operand_pe_baseline.json
LOCAL_RANGE_OPERAND_PE_REPORT := target/local-range-operand-pe-guard-report.json
# TEST009-B: static LocalAccessor/MaterializedLocalAccessor PE guard.
LOCAL_ACCESSOR_PE_BASELINE := tools/java_local_accessor_pe_baseline.json
LOCAL_ACCESSOR_PE_REPORT := target/local-accessor-pe-guard-report.json
# TEST009-C: static Bytecode API (BytecodeNode/BytecodeRootNodes/BytecodeLocation) PE-argument guard.
BYTECODE_API_PE_BASELINE := tools/java_bytecode_api_pe_baseline.json
BYTECODE_API_PE_REPORT := target/bytecode-api-pe-guard-report.json
# TEST009-D: generated cached-dispatch BCI PE guard (static over generated Java,
# plus the dynamic real-compilation check of the exception-handler transition).
GENERATED_BYTECODE_BCI_PE_BASELINE := tools/java_generated_bytecode_bci_pe_baseline.json
GENERATED_BYTECODE_BCI_PE_REPORT := target/generated-bytecode-bci-pe-guard-report.json
GENERATED_BYTECODE_BCI_PE_CANDIDATE := target/generated-bytecode-bci-pe-candidate-baseline.json
GENERATED_BYTECODE_BCI_COMPILATION_REPORT := target/generated-bytecode-bci-compilation-report.json
# Global Native Image runtime-compilation analysis (check-native-runtime-compilation):
# reachability-only Native Image analysis with the Truffle compilation blocklist.
NATIVE_RUNTIME_COMPILATION_LOG := target/native-analysis/analysis.log
NATIVE_RUNTIME_COMPILATION_REPORT := target/native-analysis/report.json
# Applies to each analysis phase.
NATIVE_RUNTIME_COMPILATION_TIMEOUT ?= 1800

# Direct Native goals over an already prepared JVM package: staging, the
# initialization arguments and the Native Image build, without a new lifecycle.
NATIVE_PREPARED_BUILD_GOALS := antrun:run@stage-native-image-classes antrun:run@prepare-native-image-init-args native:compile-no-fork@build-stage1-native
# Native CI consumes the previously compiled JVM application classes.
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
NATIVE_CI_BUILD_GOALS := $(NATIVE_PREPARED_BUILD_GOALS)
else
NATIVE_CI_BUILD_GOALS := package
endif
# TEST009-F: strict Truffle compilation gate over the real Test Tool corpus
# (SYNC and BACKGROUND modes) and its manual textual diagnostic surface.
TRUFFLE_COMPILATION_DIR := target/truffle-compilation
TRUFFLE_COMPILATION_REPORT := $(TRUFFLE_COMPILATION_DIR)/gate-report.json
TRUFFLE_COMPILATION_DIAGNOSE_REPORT := $(TRUFFLE_COMPILATION_DIR)/diagnose-report.json
TRUFFLE_COMPILATION_TEST_ARGS ?= --jobs $(PROTOS_TEST_JOBS)
TRUFFLE_COMPILATION_TIMEOUT ?= 3600
# BUG016-B: concurrent per-Case diagnostic JVMs; independent of PROTOS_TEST_JOBS.
TRUFFLE_COMPILATION_SHARD_WORKERS ?= 1
# BUG016-B: each diagnose shard runs exactly one Case, so the Test Tool --jobs is not forwarded by default.
TRUFFLE_COMPILATION_DIAGNOSE_TEST_ARGS ?=
# TEST009-V: single-root diagnostic. Select one Case, list its stable root selectors with
# truffle-root-catalog, then compile only one of them with diagnose-truffle-root.
TRUFFLE_ROOT_TEST_ARGS ?=
TRUFFLE_ROOT_SELECTOR ?=
TRUFFLE_ROOT_EXPANSION ?= method
TRUFFLE_ROOT_DUMP_LEVEL ?= 1

.PHONY: prepare-java-test-shards prepare-java-test-dependencies prepare-native-maven-dependencies prepare-protos-tests help toolchain compile build test test-java java-test-phase test-java-parallel test-java-serial test-java-confirm test-java-stress test-java-core test-java-libs test-java-smoke test-smoke test-local-range-pe-guard check-local-range-index-pe check-local-range-operands-pe check-local-accessor-pe check-bytecode-api-pe check-generated-bytecode-bci-pe check-native-runtime-compilation check-static check-truffle-compilation diagnose-truffle-compilation truffle-root-catalog diagnose-truffle-root test-protos test-protos-libs test-protos-lib test-protos-integrated test-selective test-all check-all test-protos-suite test-protos-foreign check verify clean artifacts artifacts-verify artifacts-publish-d064 dist dist-validate build-native test-native test-native-tls test-native-tls-quick test-native-ci clean-native build-posix-process-library

help:
	@printf '%s\n' \
		'Protos developer targets:' \
		'  make prepare-java-test-shards JAVA_TEST_SHARD_COUNT=4' \
		'  make prepare-java-test-dependencies  Resolve and exercise Surefire using compiled tests' \
		'  make prepare-native-maven-dependencies  Resolve Native Image Maven dependencies without building' \
		'  make test-java-parallel JAVA_TEST_SHARD_COUNT=4 JAVA_TEST_SHARD_INDEX=1 JAVA_TEST_JOBS=2' \
		'  make prepare-protos-tests  Package CLI without running either Protos lane' \
		'  Sharding overrides: JAVA_TEST_SHARD_COUNT=... JAVA_TEST_SHARD_INDEX=... JAVA_TEST_SHARD_DIR=...' \
		'  Distributed serial reports: JAVA_SERIAL_REPORTS=target/java-test-reports/serial' \
		'  make toolchain      Verify the selected development toolchain contract' \
		'  make compile        Compile production sources only (incremental)' \
		'  make build          Clean and package without executing tests' \
		'  make build-posix-process-library  Build the Linux host process bridge only' \
		'  make build-native   Build the Native Image executable (explicit)' \
		'  make test-native    Rebuild Native and run CLI regression + Native TLS JUnit' \
		'  make test-native-tls  Build and run the O2 Native TLS JUnit test image' \
		'  make test-native-tls-quick  Same Native TLS JUnit tests, quick-build (-Ob)' \
		'                      test image (CI); production image unaffected' \
		'  make test-native-ci  CI Native lane: production O2 build gated by its own' \
		'                      runtime compilation inventory, then CLI regressions' \
		'  make clean-native   Remove Native-specific build and test artifacts' \
		'  make test           Run Java, core Protos and foreign-provider tests' \
		'  make test-smoke       Package once, then Java smoke tests and complete Protos Core tests' \
		'  make test-java-smoke  Run the selected Java/JUnit smoke methods' \
		'  make test-java      Run the ordinary Java/JUnit test suite' \
		'  make test-java-core   Run all ordinary Core Java/JUnit tests' \
		'  make test-java-libs   Run all ordinary Standard Library Java/JUnit tests' \
		'  make test-java-stress  Run explicit Java stress validation' \
		'  make check-local-range-index-pe  Static LocalRangeAccessor PE-index guard:' \
		'                      self-tests, baseline and PE-reachability checks' \
		'  make check-local-range-operands-pe  Static LocalRangeAccessor receiver and' \
		'                      BytecodeNode PE guard: self-tests and topology check' \
		'  make check-local-accessor-pe  Static LocalAccessor/MaterializedLocalAccessor' \
		'                      receiver/BytecodeNode/declaring-node PE guard' \
		'  make check-bytecode-api-pe  Static BytecodeNode/BytecodeRootNodes/BytecodeLocation' \
		'                      PE-argument guard: self-tests and topology check' \
		'  make check-generated-bytecode-bci-pe  Generated cached-dispatch BCI PE guard:' \
		'                      package, static generated-Java topology check and' \
		'                      real-compilation check of the exception-handler path' \
		'  make check-native-runtime-compilation  Global Native Image analysis of the' \
		'                      native profile up to reachability (no executable): strict' \
		'                      blocklist/neverPartOfCompilation inventory, plus a second' \
		'                      diagnostic analysis when needed for the full call tree;' \
		'                      reports detector, GraalVM analysis and global inventory' \
		'                      completeness separately; fails on any violation and' \
		'                      whenever GraalVM aborts before its official call tree' \
		'                      (no complete global inventory is then claimed)' \
		'  make check-truffle-compilation  Strict Truffle compilation gate: package, then run' \
		'                      the Test Tool corpus on the JVM with CompileImmediately,' \
		'                      ExitVM and performance warnings as errors, in SYNC and' \
		'                      BACKGROUND compilation modes (explicit full-corpus audit;' \
		'                      not part of make check)' \
		'  make diagnose-truffle-compilation  Manual per-Case compilation triage' \
		'                      (compilation, inlining, performance-warning traces) retained' \
		'                      under target/truffle-compilation; never changes product code' \
		'  make truffle-root-catalog  List the stable semantic-root selectors lowered by' \
		"                      TRUFFLE_ROOT_TEST_ARGS='--case <ref>' (no compilation)" \
		'  make diagnose-truffle-root  Compile only TRUFFLE_ROOT_SELECTOR (CompileOnly) with' \
		'                      TRUFFLE_ROOT_EXPANSION=method|node|none and a Graal' \
		'                      Dump=Truffle:TRUFFLE_ROOT_DUMP_LEVEL; stops at the fresh' \
		'                      BGV capture under target/ (handoff for external analysis)' \
		'  make test-local-range-pe-guard  Compatibility alias of check-local-range-index-pe' \
		'  make test-protos    Build once and run core/non-library Protos tests' \
		'  make test-protos-libs    Build once and run all Standard Library tests' \
		'  make test-protos-lib LIB=toml    Build once and run one library' \
		'  make test-all       Exhaustive Java, Protos and foreign-provider tests' \
		'  make check-all      Existing check controls, then the test-smoke consumers' \
		'                      reusing the package prepared by check (no new package)' \
		'  make check-build-reuse  Dry-run checks of the single-preparation Make traversals' \
		'  make test-core-resource-packaging  Focal Maven/Ant Core resource packaging test' \
		'  make test-protos-suite    Run the native Protos test suite (no build)' \
		'                      Sharding: PROTOS_TEST_SHARD_COUNT=1 PROTOS_TEST_SHARD_INDEX=1' \
		'                      Independent of local PROTOS_TEST_JOBS admission capacity' \
		'                      Example: make test-protos-suite PROTOS_TEST_SHARD_COUNT=4 PROTOS_TEST_SHARD_INDEX=2 PROTOS_TEST_JOBS=1' \
		'  make test-protos-foreign  Run the external foreign-provider tests (no build)' \
		'  make check          Run compilerability / PE bailout checks: toolchain,' \
		'                      static PE guards, generated-dispatch BCI and the global' \
		'                      Native Image analysis up to reachability (long-running);' \
		'                      never runs make test or check-truffle-compilation;' \
		'                      uses the prospective directory-file guard' \
		'  make check-static   make check without the standalone Native Image analysis' \
		'                      (CI compilerability lane; canonical Git-index' \
		'                      directory-file guard)' \
		'  make directory-file-check  Canonical Git-index directory-file guard (CI);' \
		'                      run after staging the intended candidate paths' \
		'  make directory-file-prospective-check  Index plus working-tree deletions' \
		'                      and non-ignored untracked regular files (local)' \
		'  make directory-file-report / directory-file-prospective-report  Reports only' \
		'  make verify         Run a clean Maven verify lifecycle' \
		'  make clean          Remove Maven build output' \
		'  make artifacts      Build the canonical exact-revision artifact set' \
		'                      (Native + portable JVM + D064 docs + manifest; not a release)' \
		'  make artifacts-verify  Re-verify target/artifact-set against its manifest' \
		'  make artifacts-publish-d064  Publish its D064 to GHCR as rev-<sha> (explicit;' \
		'                      needs GHCR_USERNAME/GHCR_TOKEN; never builds or releases)' \
		'  make dist           Build only the portable JVM distribution' \
		'  make dist-validate  Build and verify portable archive integrity (no tests)' \
		'' \
		'Overrides: MVN=... BASH=... PYTHON=... SH=... MVN_FLAGS=... JAVA_TEST_JOBS=... PROTOS_TEST_JOBS=... DIST_VALIDATE_FLAGS=...' \
		'           TRUFFLE_COMPILATION_TEST_ARGS=... TRUFFLE_COMPILATION_TIMEOUT=...' \
		'           TRUFFLE_COMPILATION_SHARD_WORKERS=... TRUFFLE_COMPILATION_DIAGNOSE_TEST_ARGS=...' \
		'           TRUFFLE_ROOT_TEST_ARGS=... TRUFFLE_ROOT_SELECTOR=... TRUFFLE_ROOT_EXPANSION=...' \
		'           TRUFFLE_ROOT_DUMP_LEVEL=... NATIVE_RUNTIME_COMPILATION_TIMEOUT=...'

toolchain:
	$(PYTHON) tools/verify_toolchain.py --mode check --scope development

compile:
	$(MVN) $(MVN_FLAGS) compile

build:
	$(MVN) $(MVN_FLAGS) clean package -DskipTests

# Host process library, also packaged by the Linux Maven resource phase.
build-posix-process-library: $(POSIX_PROCESS_LIBRARY)

$(POSIX_PROCESS_LIBRARY): src/main/native/process/protos_posix_process.c
	mkdir -p $(@D)
	$(CC) $(CPPFLAGS) $(CFLAGS) -std=c11 -O2 -Wall -Wextra -Werror -fPIC -shared -pthread $< $(LDFLAGS) -o $@

build-native:
	$(MVN) $(MVN_FLAGS) -Pnative -DskipTests package

# Local full Native validation: production O2 build, native executable
# regressions, then (sequentially, also under make -j) the O2 Native TLS JUnit image.
test-native: build-native
	$(BASH) $(NATIVE_TEST)
	$(MAKE) test-native-tls

# The restored test classes retain the existing Native JUnit selection.
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
NATIVE_TLS_TEST_GOALS := antrun:run@prepare-native-tls-tests-init-args surefire:test@default-test native:test@native-tls-tests
else
NATIVE_TLS_TEST_GOALS := test
endif

# Native TLS JUnit test-only image (never target/native/protos). One shared
# recipe; only the test image optimization level differs: O2 for
# test-native-tls, quick-build -Ob for test-native-tls-quick (CI).
test-native-tls: NATIVE_TLS_OPTIMIZATION := -O2
test-native-tls-quick: NATIVE_TLS_OPTIMIZATION := -Ob
test-native-tls test-native-tls-quick:
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif
	rm -rf $(NATIVE_TLS_TESTS_BIN) $(NATIVE_TLS_TEST_REPORTS) $(NATIVE_TLS_TEST_IDS)
	$(MVN) $(MVN_FLAGS) -Pnative-tls-tests \
		-Dprotos.native.tls.optimization=$(NATIVE_TLS_OPTIMIZATION) \
		-Dtest=ProtosTlsClientIntegrationTest,ProtosTlsTrustTest $(NATIVE_TLS_TEST_GOALS)
	@test -x $(NATIVE_TLS_TESTS_BIN) || \
		{ echo 'NATIVE_TLS_JUNIT_EXECUTABLE=MISSING' >&2; exit 1; }
	@for class in $(NATIVE_TLS_TEST_CLASSES); do \
		grep -rqF --include='*.xml' "classname=\"$(NATIVE_TLS_TEST_PACKAGE).$$class\"" \
			$(NATIVE_TLS_TEST_REPORTS) || \
			{ echo "NATIVE_TLS_JUNIT_CLASS_NOT_RUN=$$class" >&2; exit 1; }; \
	done
	@if grep -rqE --include='*.xml' '<(failure|error)[ >]' $(NATIVE_TLS_TEST_REPORTS); then \
		echo 'NATIVE_TLS_JUNIT=FAIL' >&2; exit 1; \
	fi
	@echo 'NATIVE_TLS_PEER_INTEGRATION=PASS'
	@echo 'NATIVE_TLS_TRUST_PROVENANCE=PASS'
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif

# TOOL017 installed-toolchain acceptance of external project testing. Pass the
# portable JVM or the Native distribution archive explicitly, for example
# PROJECT_TEST_ARCHIVE=target/distributions/protos-X-posix-jvm.zip.
.PHONY: smoke-project-test-tool
smoke-project-test-tool:
	@test -n "$(PROJECT_TEST_ARCHIVE)" || \
		{ echo 'PROJECT_TEST_ARCHIVE is required' >&2; exit 1; }
	sh dist/smoke/smoke_project_test_tool.sh $(PROJECT_TEST_ARCHIVE)

# CI Native lane: one production O2 build that also emits the official runtime
# compilation inventory (-Pnative,native-ci-inventory, both Truffle policy checks
# enabled), gated by the detector in full-image mode (complete inventories, zero
# violations and a freshly generated executable), then the native executable
# regressions. The standalone analysis and graph commands run only to collect
# failure diagnostics. Builds the executable itself: no build-native prerequisite.
.PHONY: build-native-ci test-native-regressions

build-native-ci:
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif
	$(PYTHON) tools/tests/test_native_runtime_compilation_gate.py
	$(PYTHON) tools/native_runtime_compilation_gate.py check \
		--timeout $(NATIVE_RUNTIME_COMPILATION_TIMEOUT) \
		--log $(NATIVE_RUNTIME_COMPILATION_LOG) \
		--report $(NATIVE_RUNTIME_COMPILATION_REPORT) \
		--full-image $(NATIVE_BIN) \
		--strict-command '$(MVN) $(MVN_FLAGS) -Pnative,native-ci-inventory -DskipTests $(NATIVE_CI_BUILD_GOALS)' \
		--collection-command '$(MVN) $(MVN_FLAGS) -Pnative,native-analysis -DskipTests $(NATIVE_CI_BUILD_GOALS)' \
		--graph-command '$(MVN) $(MVN_FLAGS) -Pnative,native-analysis,native-analysis-graph -DskipTests $(NATIVE_CI_BUILD_GOALS)'
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif


# Integrated local validation keeps the original build/test ordering.
test-native-ci: build-native-ci
	$(BASH) $(NATIVE_TEST)

# CI regressions consume the production executable without rebuilding it.
test-native-regressions:
	@test -n "$$PROTOS_CI_BUNDLE" && \
	  test -n "$$PROTOS_CI_MANIFEST_SHA256" && \
	  test -n "$$PROTOS_CI_PRODUCER_ATTEMPT" && \
	  test -n "$$PROTOS_CI_JVM_BUNDLE" && \
	  test -n "$$PROTOS_CI_JVM_MANIFEST_SHA256" && \
	  test -n "$$PROTOS_CI_JVM_PRODUCER_ATTEMPT" && \
	  $(PYTHON) tools/ci_interop/artifacts.py test-native \
	    --bundle "$$PROTOS_CI_BUNDLE" \
	    --manifest-sha256 "$$PROTOS_CI_MANIFEST_SHA256" \
	    --producer-attempt "$$PROTOS_CI_PRODUCER_ATTEMPT" \
	    --jvm-bundle "$$PROTOS_CI_JVM_BUNDLE" \
	    --jvm-manifest-sha256 "$$PROTOS_CI_JVM_MANIFEST_SHA256" \
	    --jvm-producer-attempt "$$PROTOS_CI_JVM_PRODUCER_ATTEMPT"

clean-native:
	rm -rf target/native
	rm -f $(NATIVE_INIT_ARGS)
	rm -rf $(NATIVE_TLS_TESTS_BIN) $(NATIVE_TLS_TEST_REPORTS) $(NATIVE_TLS_TEST_IDS)

# TEST012: complete local Core JUnit coverage, preserving the serial lane.
test-java-core:
	rm -rf target/java-test-reports/local-core-parallel target/java-test-reports/local-core-serial
	$(MVN) $(MVN_FLAGS) \
		$(JAVA_LOCAL_PARALLEL_FLAGS) \
		"-Dsurefire.excludes=$(JAVA_CORE_PARALLEL_EXCLUDES)" \
		-Dprotos.surefire.reports=$(abspath target/java-test-reports/local-core-parallel) \
		-DfailIfNoTests=true \
		test
	$(MVN) $(MVN_FLAGS) \
		-Djunit.jupiter.execution.parallel.enabled=false \
		"-Dtest=$(JAVA_SERIAL_TESTS)" \
		-Dprotos.surefire.reports=$(abspath target/java-test-reports/local-core-serial) \
		-DfailIfNoTests=true \
		-Dsurefire.failIfNoSpecifiedTests=true \
		test

# TEST012: complete local Standard Library JUnit coverage.
test-java-libs:
	rm -rf target/java-test-reports/local-libs
	$(MVN) $(MVN_FLAGS) \
		$(JAVA_LOCAL_PARALLEL_FLAGS) \
		"-Dtest=$(JAVA_LIBRARY_TEST_SELECTORS)" \
		-Dprotos.surefire.reports=$(abspath target/java-test-reports/local-libs) \
		-DfailIfNoTests=true \
		-Dsurefire.failIfNoSpecifiedTests=true \
		test

# TEST012: bounded local JUnit smoke coverage.
JAVA_SMOKE_REPORTS := target/java-test-reports/local-smoke
JAVA_SMOKE_ARGS = \
	$(JAVA_LOCAL_PARALLEL_FLAGS) \
	"-Dtest=$(JAVA_SMOKE_TEST_SELECTORS)" \
	-Dprotos.surefire.reports=$(abspath $(JAVA_SMOKE_REPORTS)) \
	-DfailIfNoTests=true \
	-Dsurefire.failIfNoSpecifiedTests=true

# Standalone: the test lifecycle prepares what the selection needs.
test-java-smoke:
	rm -rf $(JAVA_SMOKE_REPORTS)
	$(MVN) $(MVN_FLAGS) $(JAVA_SMOKE_ARGS) test

# Smoke consumers of a JVM package prepared earlier in the same traversal:
# direct Surefire over the compiled tests, then the complete Protos Core suite.
# Never a lifecycle phase; callers own the preceding preparation.
define run-prepared-smoke
	rm -rf $(JAVA_SMOKE_REPORTS)
	$(MVN) $(MVN_FLAGS) $(JAVA_SMOKE_ARGS) surefire:test@default-test
	+$(MAKE) --no-print-directory test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=core PROTOS_TEST_SHARD_COUNT=1 PROTOS_TEST_SHARD_INDEX=1
endef

# TEST012: fast local feedback with full Protos Core coverage; prepares once.
test-smoke:
	$(MAKE) --no-print-directory prepare-protos-tests
	$(run-prepared-smoke)

# Recursive phases serialize Java and shared artifact preparation even under -j.
test test-all test-selective:
	$(MAKE) --no-print-directory test-java
	$(MAKE) --no-print-directory prepare-protos-tests
	$(MAKE) --no-print-directory test-protos-integrated PROTOS_REPOSITORY_TEST_SCOPE=$(if $(filter test-all,$@),all,core)
	@if [ '$@' = test-selective ]; then \
	  test -n "$$PROTOS_SELECTED_LIBRARIES" && \
	  { status=0; for library in $$PROTOS_SELECTED_LIBRARIES; do \
	    $(MAKE) --no-print-directory test-protos-suite "PROTOS_REPOSITORY_TEST_SCOPE=library:$$library" || status=$$?; \
	  done; [ $$status -eq 0 ]; }; \
	fi

# `make check` prepares the JVM package (check-generated-bytecode-bci-pe, or
# the verified CI artifact); the smoke consumers reuse it without a new lifecycle.
check-all:
	$(MAKE) --no-print-directory check
	$(run-prepared-smoke)

# TEST008/PLAT047: slow-test controls and classification are telemetry only.
# Their setup and verdict cannot fail `make test`. The two real Java test phases
# below remain authoritative and preserve their own non-zero status unchanged.
test-java:
	-$(JAVA_SLOW_TEST_GUARD) reset --reports $(JAVA_SUREFIRE_REPORTS) --log $(JAVA_TEST_LOG) --state $(JAVA_SLOW_TEST_STATE)
	-$(JAVA_SLOW_TEST_GUARD) controls --state $(JAVA_SLOW_TEST_STATE) --jobs $(JAVA_TEST_JOBS)
	@$(MAKE) --no-print-directory java-test-phase JAVA_TEST_PHASE=test-java-parallel
	@$(MAKE) --no-print-directory java-test-phase JAVA_TEST_PHASE=test-java-serial
# CI retains live Maven output, Surefire per-class timings, controls and phase
# timings. The TEST008 baseline was calibrated on a 16-core local workstation;
# CI confirmation re-executes slow classes and cannot provide comparable evidence.
# Keep full reduced-contention confirmation available for local runs.
ifeq ($(GITHUB_ACTIONS),true)
	@echo 'JAVA_SLOW_TEST_GUARD=CI_ADVISORY_CONFIRMATION_SKIPPED'
	@echo 'JAVA_SLOW_TEST_REPORTS=$(JAVA_SUREFIRE_REPORTS)'
	@echo 'JAVA_SLOW_TEST_PHASE_TIMINGS=$(JAVA_SLOW_TEST_STATE)/phases.txt'
else
	-$(JAVA_SLOW_TEST_GUARD) check --reports $(JAVA_SUREFIRE_REPORTS) --baseline $(JAVA_SLOW_TEST_BASELINE) \
		--state $(JAVA_SLOW_TEST_STATE) --jobs $(JAVA_TEST_JOBS) --log $(JAVA_TEST_LOG) \
		--confirm-command "$(MAKE) --no-print-directory test-java-confirm" --advisory
endif

# Streams one test-java phase live to the terminal while appending it to the
# retained log, records its wall time, and fails with the phase's own
# unchanged exit status.
java-test-phase:
	@$(JAVA_SLOW_TEST_GUARD) run --log $(JAVA_TEST_LOG) \
		--timing $(JAVA_SLOW_TEST_STATE)/phases.txt --phase $(JAVA_TEST_PHASE) -- \
		$(MAKE) --no-print-directory $(JAVA_TEST_PHASE)

# The ordinary one-shard path deliberately has no planning/build prerequisite.
prepare-java-test-shards:
	$(MVN) $(MVN_FLAGS) test-compile
	$(JAVA_TEST_SHARD_TOOL) prepare $(JAVA_TEST_SHARD_ARGS)

.PHONY: prepare-java-ci

# Produce the packaged JVM build and its compiled test inventory once.
prepare-java-ci:
	$(MVN) $(MVN_FLAGS) package -DskipTests
	$(JAVA_TEST_SHARD_TOOL) prepare $(JAVA_TEST_SHARD_ARGS)

.PHONY: restore-java-ci verify-java-ci

# Restore and verify use the same explicit producer identity.
restore-java-ci verify-java-ci:
	@test -n "$$PROTOS_CI_JAVA_BUILD_BUNDLE" && \
	  test -n "$$PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256" && \
	  test -n "$$PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT" && \
	  $(PYTHON) tools/ci_interop/java_build.py $(patsubst %-java-ci,%,$@) \
	    --bundle "$$PROTOS_CI_JAVA_BUILD_BUNDLE" \
	    --manifest-sha256 "$$PROTOS_CI_JAVA_BUILD_MANIFEST_SHA256" \
	    --producer-attempt "$$PROTOS_CI_JAVA_BUILD_PRODUCER_ATTEMPT"

# Exercise dynamic Surefire provider resolution using an existing fast test.
# The caller must have compiled the tests; keep probe reports separate from
# the authoritative Java partition reports.
prepare-java-test-dependencies:
	$(MVN) $(MVN_FLAGS) \
		'-Dtest=com.guillermomolina.protos.lexer.ProtosLexerTest#lexesExactlyTheSixReservedWords' \
		-DfailIfNoTests=true \
		-Dsurefire.failIfNoSpecifiedTests=true \
		"-Dprotos.surefire.reports=$(abspath target/java-test-reports/maven-cache-probe)" \
		surefire:test

# Resolve the Native Build Tools extension and dynamically selected
# metadata/JUnit artifacts without generating either Native Image.
# The pinned coordinates must match the Native and JUnit versions in pom.xml;
# test_verify_toolchain.py verifies that correspondence.
prepare-native-maven-dependencies:
	$(MVN) $(MVN_FLAGS) -Pnative -DskipNativeBuild=true native:compile-no-fork
	$(MVN) $(MVN_FLAGS) dependency:get \
		-Dartifact=org.graalvm.buildtools:graalvm-reachability-metadata:1.1.14:zip:repository
	$(MVN) $(MVN_FLAGS) dependency:get \
		-Dartifact=org.graalvm.buildtools:junit-platform-native:1.1.14
	$(MVN) $(MVN_FLAGS) dependency:get \
		-Dartifact=org.junit.platform:junit-platform-console:1.10.2
	$(MVN) $(MVN_FLAGS) dependency:get \
		-Dartifact=org.junit.platform:junit-platform-reporting:1.10.2

ifeq ($(JAVA_TEST_SHARD_COUNT):$(JAVA_TEST_SHARD_INDEX):$(PROTOS_CI_JAVA_BUILD),1:1:0)
test-java-parallel:
	$(MVN) $(MVN_FLAGS) \
		-Djunit.jupiter.execution.parallel.enabled=true \
		-Djunit.jupiter.execution.parallel.mode.default=same_thread \
		-Djunit.jupiter.execution.parallel.mode.classes.default=concurrent \
		-Djunit.jupiter.execution.parallel.config.strategy=fixed \
		-Djunit.jupiter.execution.parallel.config.fixed.parallelism=$(JAVA_TEST_JOBS) \
		"-Dsurefire.excludes=$(JAVA_PARALLEL_EXCLUDES)" \
		test
else
test-java-parallel:
	@$(PYTHON) -c 'import sys; c=int(sys.argv[1]); i=int(sys.argv[2]); sys.exit(0 if c>0 and 1<=i<=c else 1)' "$(JAVA_TEST_SHARD_COUNT)" "$(JAVA_TEST_SHARD_INDEX)"
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
	@test -f $(JAVA_TEST_SHARD_PLAN)
else
	@if [ ! -f $(JAVA_TEST_SHARD_PLAN) ]; then \
		$(MAKE) --no-print-directory prepare-java-test-shards; \
	else \
		$(MVN) $(MVN_FLAGS) test-compile; \
	fi
endif
	$(JAVA_TEST_SHARD_TOOL) validate $(JAVA_TEST_SHARD_ARGS)
	$(JAVA_TEST_SHARD_TOOL) begin $(JAVA_TEST_SHARD_ARGS) --reports $(JAVA_TEST_SHARD_REPORTS)
	@status=0; \
	$(MVN) $(MVN_FLAGS) \
		-Djunit.jupiter.execution.parallel.enabled=true \
		-Djunit.jupiter.execution.parallel.mode.default=same_thread \
		-Djunit.jupiter.execution.parallel.mode.classes.default=concurrent \
		-Djunit.jupiter.execution.parallel.config.strategy=fixed \
		-Djunit.jupiter.execution.parallel.config.fixed.parallelism=$(JAVA_TEST_JOBS) \
		"-Dsurefire.excludes=$(JAVA_PARALLEL_EXCLUDES)" \
		-Dsurefire.includesFile=$(abspath $(JAVA_TEST_SHARD_INCLUDES)) \
		-Dprotos.surefire.reports=$(abspath $(JAVA_TEST_SHARD_REPORTS)) \
		-DfailIfNoTests=true $(JAVA_SHARD_TEST_GOAL) || status=$$?; \
	validation=0; $(JAVA_TEST_SHARD_TOOL) report $(JAVA_TEST_SHARD_ARGS) \
		--reports $(JAVA_TEST_SHARD_REPORTS) --maven-status $$status || validation=$$?; \
	[ $$status -eq 0 ] || exit $$status; exit $$validation
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif
endif

ifeq ($(strip $(JAVA_SERIAL_REPORTS)):$(PROTOS_CI_JAVA_BUILD),:0)
test-java-serial:
	$(MVN) $(MVN_FLAGS) -Dtest=$(JAVA_SERIAL_TESTS) test
else
# CI serial evidence uses the same revision-bound plan, without shard includes.
test-java-serial:
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
	@test -f $(JAVA_TEST_SHARD_PLAN)
else
	@if [ ! -f $(JAVA_TEST_SHARD_PLAN) ]; then \
		$(MAKE) --no-print-directory prepare-java-test-shards; \
	else \
		$(MVN) $(MVN_FLAGS) test-compile; \
	fi
endif
	$(JAVA_TEST_SHARD_TOOL) validate $(JAVA_TEST_SHARD_ARGS)
	$(JAVA_TEST_SHARD_TOOL) begin $(JAVA_TEST_SHARD_ARGS) --lane serial --reports $(JAVA_SERIAL_REPORTS)
	@status=0; \
	$(MVN) $(MVN_FLAGS) -Dtest=$(JAVA_SERIAL_TESTS) \
		-Djunit.jupiter.execution.parallel.enabled=false \
		-Dprotos.surefire.reports=$(abspath $(JAVA_SERIAL_REPORTS)) \
		-DfailIfNoTests=true $(JAVA_SHARD_TEST_GOAL) || status=$$?; \
	validation=0; $(JAVA_TEST_SHARD_TOOL) report $(JAVA_TEST_SHARD_ARGS) --lane serial \
		--reports $(JAVA_SERIAL_REPORTS) --maven-status $$status || validation=$$?; \
	[ $$status -eq 0 ] || exit $$status; exit $$validation
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif
endif

# The single reduced-contention confirmation run for slow-test suspects.
test-java-confirm:
	$(MVN) $(MVN_FLAGS) \
		-Djunit.jupiter.execution.parallel.enabled=false \
		"-Dtest=$(JAVA_CONFIRM_TESTS)" \
		-Dprotos.surefire.reports=$(abspath $(JAVA_CONFIRM_REPORTS)) \
		test

test-java-stress:
	$(MVN) $(MVN_FLAGS) \
		-Djunit.jupiter.execution.parallel.enabled=false \
		-Dtest=$(JAVA_STRESS_TESTS) \
		test

check-local-range-index-pe:
	$(PYTHON) tools/tests/test_java_local_range_pe_guard.py
	$(PYTHON) tools/java_local_range_pe_guard.py check \
		--source src/main/java \
		--baseline $(LOCAL_RANGE_PE_GUARD_BASELINE) \
		--reachability-baseline $(LOCAL_RANGE_PE_REACHABILITY_BASELINE) \
		--report $(LOCAL_RANGE_PE_GUARD_REPORT)

check-local-range-operands-pe:
	$(PYTHON) tools/tests/test_java_local_range_operand_pe_guard.py
	$(PYTHON) tools/java_local_range_operand_pe_guard.py check \
		--source src/main/java \
		--baseline $(LOCAL_RANGE_OPERAND_PE_BASELINE) \
		--report $(LOCAL_RANGE_OPERAND_PE_REPORT)

check-local-accessor-pe:
	$(PYTHON) tools/tests/test_java_local_accessor_pe_guard.py
	$(PYTHON) tools/java_local_accessor_pe_guard.py check \
		--source src/main/java \
		--baseline $(LOCAL_ACCESSOR_PE_BASELINE) \
		--report $(LOCAL_ACCESSOR_PE_REPORT)

check-bytecode-api-pe:
	$(PYTHON) tools/tests/test_java_bytecode_api_pe_guard.py
	$(PYTHON) tools/java_bytecode_api_pe_guard.py check \
		--source src/main/java \
		--baseline $(BYTECODE_API_PE_BASELINE) \
		--report $(BYTECODE_API_PE_REPORT)

# Packages first: the static guard reads the generated sources and the dynamic
# check runs the packaged CLI with real synchronous Truffle compilation.
check-generated-bytecode-bci-pe:
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
else
	$(MVN) $(MVN_FLAGS) package -DskipTests
endif
	$(PYTHON) tools/tests/test_truffle_jvm_launch.py
	$(PYTHON) tools/tests/test_java_generated_bytecode_bci_pe_guard.py
	$(PYTHON) tools/tests/test_java_generated_bytecode_bci_compilation_check.py
	$(PYTHON) tools/java_generated_bytecode_bci_pe_guard.py check \
		--generated target/generated-sources \
		--baseline $(GENERATED_BYTECODE_BCI_PE_BASELINE) \
		--report $(GENERATED_BYTECODE_BCI_PE_REPORT) \
		--candidate $(GENERATED_BYTECODE_BCI_PE_CANDIDATE)
	$(PYTHON) tools/java_generated_bytecode_bci_compilation_check.py \
		--report $(GENERATED_BYTECODE_BCI_COMPILATION_REPORT)
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif

# Strict Native Image analysis inventory of the native profile (stops after
# reachability; no executable); when neverPartOfCompilation violations stop it
# before the call tree, a second sequential diagnostic analysis completes the
# graph. Fails on any blocklist or neverPartOfCompilation violation and on any
# incomplete GraalVM analysis or global inventory (an aborted GraalVM run is
# classified and recorded under target/native-analysis/, never treated as a
# complete inventory). check-generated-bytecode-bci-pe prepares the JVM package
# (or verifies the CI artifact); the analysis phases then run only the direct
# Native staging and build goals over target/classes, never a new lifecycle.
check-native-runtime-compilation: check-generated-bytecode-bci-pe
	$(PYTHON) tools/tests/test_native_runtime_compilation_gate.py
	$(PYTHON) tools/native_runtime_compilation_gate.py check \
		--timeout $(NATIVE_RUNTIME_COMPILATION_TIMEOUT) \
		--log $(NATIVE_RUNTIME_COMPILATION_LOG) \
		--report $(NATIVE_RUNTIME_COMPILATION_REPORT) \
		--strict-command '$(MVN) $(MVN_FLAGS) -Pnative,native-analysis -DskipTests $(NATIVE_PREPARED_BUILD_GOALS)' \
		--graph-command '$(MVN) $(MVN_FLAGS) -Pnative,native-analysis,native-analysis-graph -DskipTests $(NATIVE_PREPARED_BUILD_GOALS)'

# TEST009-F: packages once, then runs both strict modes; fail-closed.
check-truffle-compilation:
	$(MVN) $(MVN_FLAGS) package -DskipTests
	$(PYTHON) tools/tests/test_truffle_compilation_gate.py
	$(PYTHON) tools/truffle_compilation_gate.py check \
		--timeout $(TRUFFLE_COMPILATION_TIMEOUT) \
		--artifacts $(TRUFFLE_COMPILATION_DIR) \
		--report $(TRUFFLE_COMPILATION_REPORT) \
		-- $(TRUFFLE_COMPILATION_TEST_ARGS)

# TEST009-F: manual escalation only; narrow TRUFFLE_COMPILATION_DIAGNOSE_TEST_ARGS to the
# failing selection, the traces are large.
diagnose-truffle-compilation:
	$(MVN) $(MVN_FLAGS) package -DskipTests
	$(PYTHON) tools/truffle_compilation_gate.py diagnose \
		--timeout $(TRUFFLE_COMPILATION_TIMEOUT) \
		--shard-workers $(TRUFFLE_COMPILATION_SHARD_WORKERS) \
		--artifacts $(TRUFFLE_COMPILATION_DIR) \
		--report $(TRUFFLE_COMPILATION_DIAGNOSE_REPORT) \
		-- $(TRUFFLE_COMPILATION_DIAGNOSE_TEST_ARGS)

# TEST009-V: manual single-root escalation; observation only, never a compiler-policy change.
truffle-root-catalog:
	$(MVN) $(MVN_FLAGS) package -DskipTests
	$(PYTHON) tools/tests/test_truffle_root_diagnostic.py
	$(PYTHON) tools/truffle_root_diagnostic.py catalog \
		--timeout $(TRUFFLE_COMPILATION_TIMEOUT) \
		--artifacts $(TRUFFLE_COMPILATION_DIR) \
		-- $(TRUFFLE_ROOT_TEST_ARGS)

diagnose-truffle-root:
	$(MVN) $(MVN_FLAGS) package -DskipTests
	$(PYTHON) tools/tests/test_truffle_root_diagnostic.py
	$(PYTHON) tools/truffle_root_diagnostic.py diagnose \
		--selector '$(TRUFFLE_ROOT_SELECTOR)' \
		--expansion '$(TRUFFLE_ROOT_EXPANSION)' \
		--dump-level '$(TRUFFLE_ROOT_DUMP_LEVEL)' \
		--timeout $(TRUFFLE_COMPILATION_TIMEOUT) \
		--artifacts $(TRUFFLE_COMPILATION_DIR) \
		-- $(TRUFFLE_ROOT_TEST_ARGS)

# Historical PERF030-F name, kept for compatibility.
test-local-range-pe-guard: check-local-range-index-pe

# One package build, then both phases. A failing phase never prevents the
# other from running; the target fails when either phase failed.
prepare-protos-tests:
	$(MVN) $(MVN_FLAGS) package -DskipTests

test-protos test-protos-libs: prepare-protos-tests
	$(MAKE) --no-print-directory test-protos-suite PROTOS_REPOSITORY_TEST_SCOPE=$(if $(filter test-protos-libs,$@),libraries,core)

test-protos-lib:
	@test -n "$$PROTOS_SELECTED_LIBRARY"
	$(MAKE) --no-print-directory prepare-protos-tests
	@$(MAKE) --no-print-directory test-protos-suite "PROTOS_REPOSITORY_TEST_SCOPE=library:$$PROTOS_SELECTED_LIBRARY"

test-protos-integrated:
	@foreign=0; suite=0; \
	$(MAKE) --no-print-directory test-protos-foreign || foreign=$$?; \
	$(MAKE) --no-print-directory test-protos-suite || suite=$$?; \
	[ $$foreign -eq 0 ] || printf 'test-protos-foreign FAILED (exit %s)\n' "$$foreign"; \
	[ $$suite -eq 0 ] || printf 'test-protos-suite FAILED (exit %s)\n' "$$suite"; \
	[ $$foreign -eq 0 ] && [ $$suite -eq 0 ]

test-protos-suite:
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif
	@start=$$(date +%s); \
	PROTOS_REPOSITORY_TEST_SCOPE="$$PROTOS_REPOSITORY_TEST_SCOPE" bin/protos test --jobs $(PROTOS_TEST_JOBS) $(PROTOS_TEST_SHARD_ARGS); \
	status=$$?; \
	end=$$(date +%s); \
	printf 'Protos tests total time: %s s\n' "$$((end - start))"; \
	exit $$status
ifeq ($(PROTOS_CI_JAVA_BUILD),1)
	$(MAKE) --no-print-directory verify-java-ci
endif


# I085-B: external foreign providers exercised from Protos programs on a
# development portable distribution built from the already-packaged jar.
test-protos-foreign:
	@if [ -n "$$PROTOS_CI_BUNDLE$$PROTOS_CI_MANIFEST_SHA256$$PROTOS_CI_PRODUCER_ATTEMPT$$PROTOS_CI_FOREIGN_PARTITION$$PROTOS_CI_FOREIGN_ARTIFACT_ID" ]; then \
	  printf '%s\n' 'CI foreign validation requires test-protos-foreign-ci' >&2; \
	  false; \
	elif [ -n "$$PROTOS_FOREIGN_TEST_ARCHIVE" ]; then \
	  $(PYTHON) dist/test_external_foreign_providers.py --archive "$$PROTOS_FOREIGN_TEST_ARCHIVE"; \
	else \
	  $(PYTHON) dist/build_portable.py --skip-project-build --allow-dirty && \
	  $(PYTHON) dist/test_external_foreign_providers.py; \
	fi

.PHONY: test-protos-foreign-ci

# Each CI partition consumes the same verified producer bundle.
test-protos-foreign-ci:
	@test -z "$$PROTOS_FOREIGN_TEST_ARCHIVE" && \
	  test -n "$$PROTOS_CI_BUNDLE" && \
	  test -n "$$PROTOS_CI_MANIFEST_SHA256" && \
	  test -n "$$PROTOS_CI_PRODUCER_ATTEMPT" && \
	  test -n "$$PROTOS_CI_FOREIGN_PARTITION" && \
	  test -n "$$PROTOS_CI_FOREIGN_ARTIFACT_ID" && \
	  $(PYTHON) tools/ci_interop/artifacts.py test-foreign \
	    --bundle "$$PROTOS_CI_BUNDLE" \
	    --manifest-sha256 "$$PROTOS_CI_MANIFEST_SHA256" \
	    --producer-attempt "$$PROTOS_CI_PRODUCER_ATTEMPT" \
	    --partition "$$PROTOS_CI_FOREIGN_PARTITION" \
	    --artifact-id "$$PROTOS_CI_FOREIGN_ARTIFACT_ID" \
	    --output target/ci-foreign-evidence

# TEST009: compilerability validation is independent from functional tests.
# `make check` aggregates the static PE guards, the generated-dispatch BCI guard
# and the global Native Image runtime-compilation analysis (up to reachability).
# TEST009-AM: the strict full-corpus Truffle compilation gate is an explicit
# audit target (`make check-truffle-compilation`)
# and is never a prerequisite of `make check`; neither is `make test`.
# `make check` uses the prospective (pre-staging) directory-file guard;
# `make check-static` keeps the canonical Git-index guard for CI.
check: toolchain check-local-range-index-pe check-local-range-operands-pe check-local-accessor-pe check-bytecode-api-pe check-generated-bytecode-bci-pe check-native-runtime-compilation check-prospective-directory-file-limit check-build-reuse

# Every prerequisite of `make check` except the standalone Native Image
# reachability analysis (CI compilerability lane; the CI native-image lane
# owns the runtime compilation inventory of the production build).
check-static: toolchain check-local-range-index-pe check-local-range-operands-pe check-local-accessor-pe check-bytecode-api-pe check-generated-bytecode-bci-pe check-directory-file-limit check-build-reuse

.PHONY: check-build-reuse test-core-resource-packaging

# Static dry-run (make -n) inspection of the prepared-artifact traversals;
# never runs Maven or product tests.
check-build-reuse:
	$(PYTHON) tools/tests/test_build_reuse.py

# Focal Maven/Ant integration test of scripts/package-core-resources.xml over
# isolated fixture directories under target/; not part of check or check-all.
test-core-resource-packaging:
	MVN='$(MVN)' $(PYTHON) tools/tests/test_core_resource_packaging.py

verify:
	$(MVN) $(MVN_FLAGS) clean verify

clean:
	$(MVN) $(MVN_FLAGS) clean

# DIST010: one clean revision -> Native + portable JVM + D064 + manifest.
# Building an artifact set never creates a tag, GitHub Release, or upload.
artifacts:
	$(PYTHON) dist/build_artifact_set.py

artifacts-verify:
	$(PYTHON) dist/build_artifact_set.py --verify target/artifact-set

# DIST010-B: explicit, demand-driven D064 publication from an already-built
# set. Never builds, regenerates D064, deletes, tags, or creates a release.
artifacts-publish-d064:
	$(PYTHON) dist/publish_d064_oci.py --artifact-set target/artifact-set

dist:
	$(PYTHON) dist/build_portable.py

dist-validate: dist
	$(SH) dist/validate_portable.sh $(DIST_VALIDATE_FLAGS)

# I103-A: canonical Git-index inventory. This is the CI guard used by
# `make check-static`; run `make directory-file-check` after staging.
.PHONY: directory-file-report directory-file-check check-directory-file-limit
directory-file-report:
	$(PYTHON) scripts/directory_file_limit.py report

directory-file-check:
	$(PYTHON) scripts/directory_file_limit.py check

check-directory-file-limit: directory-file-check

# Prospective local guard used by `make check` (and therefore `make check-all`):
# the canonical index adjusted by working-tree deletions and type changes plus
# every non-ignored untracked regular file. Read-only; never stages anything.
.PHONY: directory-file-prospective-report directory-file-prospective-check check-prospective-directory-file-limit
directory-file-prospective-report:
	$(PYTHON) scripts/directory_file_limit.py report --prospective

directory-file-prospective-check:
	$(PYTHON) scripts/directory_file_limit.py check --prospective

check-prospective-directory-file-limit: directory-file-prospective-check
