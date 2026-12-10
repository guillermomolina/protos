/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/guillermomolina/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class ProtosTestToolFileSelectionMainAdoptionTest {
    private static final Path MAIN =
            Path.of("protos", "tools", "test", "Main.protos");

    @Test
    void selectionOccursAfterPlanMaterializationAndBeforeScheduling()
            throws Exception {
        String source =
                Files.readString(MAIN, StandardCharsets.UTF_8);

        int plansFrozen = source.indexOf("plannedSuites.freeze()");
        int fileResolver =
                source.indexOf("fileSourceResolver(filePath)");
        int directoryResolver =
                source.indexOf("directorySourceResolver(directoryPath)");
        int filter =
                source.indexOf(
                        "FileSelection.selectPlanWithDirectories(");
        int zeroMatch =
                source.indexOf("(selectedSuites.size() == 0)");
        int suiteNativeValidation =
                source.indexOf(
                        "(Manifest.caseExpectation(spec) == \"suite-native\")");
        int logicalDiscovery =
                source.indexOf("invocation.discovery(");
        int progressBinding = source.indexOf("suiteProgress:");
        int progress =
                source.indexOf("startProgress(", progressBinding);
        // BUG010: every suite's D120 progress state is now created before
        // scheduling, so the scheduling call site itself is the correct
        // anchor for "before scheduling" rather than the removed post-run
        // per-suite result grouping. "logicalCompletions:" is the binding
        // that immediately precedes the LogicalCaseRunner.run(...) call and,
        // unlike that call's own text, does not also match an earlier
        // explanatory comment referencing the same runner.
        int scheduler =
                source.indexOf("logicalCompletions:");

        assertTrue(plansFrozen >= 0);
        assertTrue(fileResolver > plansFrozen);
        assertTrue(directoryResolver > fileResolver);
        assertTrue(filter > directoryResolver);
        assertTrue(zeroMatch > filter);
        assertTrue(suiteNativeValidation > zeroMatch);
        assertTrue(logicalDiscovery > suiteNativeValidation);
        assertTrue(progressBinding > logicalDiscovery);
        assertTrue(progress > progressBinding);
        assertTrue(scheduler > progress);
    }

    @Test
    void everyExplicitSelectorMustMatchBeforeUnionFiltering()
            throws Exception {
        String source =
                Files.readString(MAIN, StandardCharsets.UTF_8);

        assertTrue(
                source.contains(
                        "for(filePath in filePaths) {"));

        assertTrue(
                source.contains(
                        "for(directoryPath in directoryPaths) {"));

        assertTrue(
                source.contains(
                        """
                        selectorMatchesAnyPlan(
                                    resolvedAssociations,
                                    []
                                ).ifFalse(() => {
                                    Error().signal()
                                })
                        """.strip()));

        assertTrue(
                source.contains(
                        """
                        selectorMatchesAnyPlan(
                                    [],
                                    resolvedAssociations
                                ).ifFalse(() => {
                                    Error().signal()
                                })
                        """.strip()));
    }

    @Test
    void unfilteredInvocationRetainsOriginalPlannedSuites()
            throws Exception {
        String source =
                Files.readString(MAIN, StandardCharsets.UTF_8);

        assertTrue(
                source.contains(
                        "filePaths: options[2]"));

        assertTrue(
                source.contains(
                        "directoryPaths: options[3]"));

        assertTrue(
                source.contains(
                        "executionSuites: plannedSuites"));

        assertTrue(
                source.contains(
                        "if(selectorsActive) {"));

        assertTrue(
                source.contains(
                        "while(suiteIndex < executionSuites.size()) {"));

        assertTrue(
                source.contains(
                        "names: suiteGroupNames[suiteIndex]"));
    }

    @Test
    void oneOptionsParseFeedsAllBindingsBeforeAcquisitionDiscoveryOrScheduling()
            throws Exception {
        String source = Files.readString(MAIN, StandardCharsets.UTF_8);
        String bindings = """
                options: Options.parse(arguments)
                jobs: options[0]
                resourceCatalogPath: options[1]
                filePaths: options[2]
                directoryPaths: options[3]
                listCases: options[4]
                caseRefs: options[5]
                shardCount: options[6]
                shardRun: options[7]
                """;
        String invocation = "Options.parse(arguments)";
        int parse = source.indexOf(invocation);
        int arguments = source.indexOf("arguments: process.args()");
        int bindingsStart = source.indexOf(bindings);
        int bindingsEnd = bindingsStart + bindings.length();

        assertTrue(arguments >= 0);
        assertTrue(parse > arguments);
        assertTrue(source.indexOf(invocation, parse + invocation.length()) < 0);
        assertTrue(bindingsStart > arguments);
        assertTrue(source.indexOf("catalogAcquirer(resourceCatalogPath)") > bindingsEnd);
        assertTrue(source.indexOf("fileSourceResolver(filePath)") > bindingsEnd);
        assertTrue(source.indexOf("directorySourceResolver(directoryPath)") > bindingsEnd);
        assertTrue(source.indexOf("invocation.discovery(") > bindingsEnd);
        assertTrue(source.indexOf("logicalCompletions:") > bindingsEnd);
    }

    @Test
    void oneShardStateSpansDiscoveryAndValidationPrecedesEveryPublicationOrAdmission()
            throws Exception {
        String source = Files.readString(MAIN, StandardCharsets.UTF_8);
        String construction = "CaseSelection.beginWithShard(caseRefs, shardCount, shardRun)";
        int state = source.indexOf(construction);
        int traversal = source.indexOf("for(planned in executionSuites)", state);
        int sourceTraversal = source.indexOf("for(spec in Manifest.planCases(planned.plan))", traversal);
        int nativeValidation = source.indexOf("Manifest.caseExpectation(spec)", sourceTraversal);
        int resourceValidation = source.indexOf("Manifest.caseRequirements(spec).size() == 0", nativeValidation);
        int authorityValidation = source.indexOf("Manifest.caseAuthorityDescriptor(spec)", resourceValidation);
        int duplicateSource = source.indexOf("sourceSpecs.containsKey(fixtureKey)", authorityValidation);
        int discovery = source.indexOf("invocation.discovery(", duplicateSource);
        int retain = source.indexOf("CaseSelection.retain(", discovery);
        int projection = source.indexOf("CaseSelection.projection(", retain);
        int complete = source.indexOf("CaseSelection.requireComplete(caseSelection)", projection);
        int listing = source.indexOf("CaseSelection.writeListing(\n            logicalProjections,\n"
                + "            CaseSelection.listingReferences(caseSelection),\n            listingWriter\n        )", complete);
        int groups = source.indexOf("suiteGroupAssignments: Array()", complete);
        int scheduler = source.indexOf("logicalCompletions:", groups);

        assertTrue(state >= 0);
        assertTrue(source.indexOf(construction, state + construction.length()) < 0);
        assertTrue(traversal > state);
        assertTrue(sourceTraversal > traversal);
        assertTrue(nativeValidation > sourceTraversal);
        assertTrue(resourceValidation > nativeValidation);
        assertTrue(authorityValidation > resourceValidation);
        assertTrue(duplicateSource > authorityValidation);
        assertTrue(discovery > duplicateSource);
        assertTrue(retain > discovery);
        assertTrue(source.indexOf("caseSelection.shardActive", sourceTraversal) > discovery);
        assertTrue(projection > retain);
        assertTrue(source.contains("logicalProjectionsAccumulator,\n                    selectedProjection"));
        assertTrue(complete > projection);
        assertTrue(listing > complete);
        assertTrue(groups > complete);
        assertTrue(scheduler > groups);
        assertTrue(source.contains("if(caseSelection.active || caseSelection.shardActive) {"));
        assertTrue(source.contains("(caseSelection.active || caseSelection.shardActive).ifFalse"));
        assertTrue(source.contains("""
                LogicalCaseRunner.run(
                                    logicalProjections,
                """.strip()));
        // A selected interactive empty plan still crosses the runner's terminal
        // barrier and publishes completed empty progress. Plain empty plans
        // retain their no-scheduling path.
        assertTrue(source.contains("if((logicalProjections.size() > 0) || tui) {"));
        int runnerGate = source.indexOf("if((logicalProjections.size() > 0) || tui) {", groups);
        int startPresentation = source.indexOf("InteractiveScreen.start(presentation, interactiveModel, timing)", groups);
        assertTrue(startPresentation > groups && startPresentation < runnerGate);
        assertTrue(runnerGate < scheduler);
    }

    /** PERF048-A: listing and execution share discovery; execution-only work is mode-guarded. */
    @Test
    void listingReusesRetainedReferencesAndSkipsExecutionOnlyConstruction() throws Exception {
        String source = Files.readString(MAIN, StandardCharsets.UTF_8);
        String selection = Files.readString(
                MAIN.resolveSibling("CaseSelection.protos"), StandardCharsets.UTF_8);

        // Execution-only accumulators start absent and are created only outside listing.
        assertTrue(source.contains("logicalExecutionSuites: null"));
        assertTrue(source.contains("logicalCaseMetadataAccumulator: null"));
        assertTrue(source.contains("logicalCaseReferencesAccumulator: null"));
        assertTrue(source.contains("presentationIdentitiesAccumulator: null"));
        assertTrue(source.contains("logicalSuiteProgressCaseKeys: null"));
        assertTrue(source.contains("corpusExecutionRequirements: null"));
        assertTrue(source.contains("logicalProjectionsAccumulator: ArrayAccumulator.create()"));
        assertTrue(source.contains("logicalSourceSpecs: Map()"));
        assertTrue(source.contains("""
                if(listCases == false) {
                        logicalExecutionSuites = ArrayAccumulator.create()
                        logicalCaseMetadataAccumulator = ArrayAccumulator.create()
                        logicalCaseReferencesAccumulator = ArrayAccumulator.create()
                        if(tui) { presentationIdentitiesAccumulator = ArrayAccumulator.create() }
                        logicalSuiteProgressCaseKeys = ArrayAccumulator.create()
                        if(showOutput || tui) {
                            outputCaseRefsAccumulator = ArrayAccumulator.create()
                        }
                        corpusExecutionRequirements = Map()
                    }"""));

        // Listing references are enabled only for listing, on the one shared state.
        int state = source.indexOf("CaseSelection.beginWithShard(caseRefs, shardCount, shardRun)");
        int enable = source.indexOf(
                "listCases.ifTrue(() => {\n        CaseSelection.enableListingReferences(caseSelection)\n    })");
        int traversal = source.indexOf("for(planned in executionSuites)", state);
        assertTrue(enable > state);
        assertTrue(traversal > enable);
        assertEquals(1, occurrences(source, "CaseSelection.enableListingReferences("));

        // Per-suite and per-Case execution metadata is guarded by execution mode.
        int perSuite = source.indexOf(
                "        if(listCases == false) {\n            corpusExecutionRequirements[planned.leaf.corpus] =",
                traversal);
        int retain = source.indexOf("CaseSelection.retain(", traversal);
        int perCase = source.indexOf("            if(listCases == false) {\n                for(retainedCase in retainedCases) {", retain);
        int metadata = source.indexOf("logicalCaseMetadataAccumulator,\n                        metadata", perCase);
        int progressKey = source.indexOf("suiteProgressCaseKeysAccumulator,\n                        progressCaseKey", perCase);
        int suiteRecord = source.indexOf("if(retainSuite && (listCases == false)) {", perCase);
        int complete = source.indexOf("CaseSelection.requireComplete(caseSelection)", suiteRecord);
        assertTrue(perSuite > traversal);
        assertTrue(retain > perSuite);
        assertTrue(perCase > retain);
        assertTrue(metadata > perCase);
        assertTrue(progressKey > metadata);
        assertTrue(suiteRecord > progressKey);
        assertTrue(complete > suiteRecord);

        // Execution-only finishing is guarded and follows completeness; listing
        // consumes the retained references, and scheduling stays execution-only.
        int finishing = source.indexOf(
                "if(listCases == false) {\n        logicalExecutionSuites = ArrayAccumulator.finish(logicalExecutionSuites)",
                complete);
        int listing = source.indexOf("if(listCases) {", complete);
        int references = source.indexOf("CaseSelection.listingReferences(caseSelection)", listing);
        int executing = source.indexOf("listCases.ifFalse(() => {", listing);
        int scheduler = source.indexOf("LogicalCaseRunner.run(", executing);
        assertTrue(finishing > complete);
        assertTrue(listing > finishing);
        assertTrue(references > listing);
        assertTrue(executing > references);
        assertTrue(scheduler > executing);
        assertEquals(1, occurrences(source, "logicalCompletions:"));
        assertEquals(1, occurrences(source, "ArrayAccumulator.finish(logicalCaseMetadataAccumulator)"));
        assertEquals(1, occurrences(source, "ArrayAccumulator.finish(logicalCaseReferencesAccumulator)"));
        assertEquals(1, occurrences(source, "ArrayAccumulator.finish(presentationIdentitiesAccumulator)"));
        // Opaque output references are derived only for captured-output or interactive
        // presentation.
        String outputGuard =
                "                    if(showOutput || tui) {\n"
                + "                        ArrayAccumulator.append(\n"
                + "                            outputCaseRefsAccumulator,\n"
                + "                            CaseRef.ref(retainedCase)\n"
                + "                        )\n"
                + "                    }";
        int output = source.indexOf(outputGuard, perCase);
        assertTrue(output > perCase);
        assertTrue(output < complete);
        assertEquals(1, occurrences(source, "CaseRef.ref("));
        assertTrue(!source.substring(listing, executing).contains("CaseRef.ref("));

        // The listing serializer emits the supplied refs instead of deriving them again.
        int emit = selection.indexOf("emitListing: (projections, references, emit) => {");
        assertTrue(emit >= 0);
        assertTrue(selection.indexOf("CaseRef.ref(", emit) < 0);
        assertTrue(selection.indexOf("references[referenceIndex]", emit) > emit);
        assertTrue(selection.contains("writeListing: (projections, references, textWriter) => {"));
        assertEquals(1, occurrences(selection, "CaseRef.ref("));
        assertTrue(selection.contains("ArrayAccumulator.append(selection.listingReferences, ref)"));
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = text.indexOf(needle);
        while (index >= 0) {
            count++;
            index = text.indexOf(needle, index + needle.length());
        }
        return count;
    }
}
