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
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingFile;

/**
 * PERF088: summarizes JFR recordings of the Protos parser within given time windows.
 *
 * <p>Started by {@code tools/diagnostics/perf088_profile.py}. Each argument is
 * {@code <phase>,<epoch start ns>,<epoch end ns>,<recording>}; windows of one phase are merged.
 *
 * <p>Samples count only threads running Protos frames. Each one is attributed to the innermost
 * matching frame, so guest execution excludes parsing and lowering that it triggered. JFR sees Java
 * frames, not guest function names. Shares are of samples, not exact times.
 */
public final class Perf088ProfileReport {
    private static final String PROTOS = "com.guillermomolina.protos.";
    private static final int TOP = 15;

    private Perf088ProfileReport() {}

    private static final class Phase {
        int windows;
        long samples;
        long otherSamples;
        long allocated;
        long pauseNanos;
        final Map<String, Long> activity = new HashMap<>();
        final Map<String, Long> self = new HashMap<>();
        final Map<String, Long> protos = new HashMap<>();
        final Map<String, Long> allocatedClass = new HashMap<>();
        final Map<String, Long> allocatedBy = new HashMap<>();
    }

    public static void main(String[] args) throws Exception {
        Map<String, Phase> phases = new LinkedHashMap<>();
        for (String argument : args) {
            String[] parts = argument.split(",", 4);
            Phase phase = phases.computeIfAbsent(parts[0], ignored -> new Phase());
            phase.windows++;
            Instant start = Instant.ofEpochSecond(0, Long.parseLong(parts[1]));
            Instant end = Instant.ofEpochSecond(0, Long.parseLong(parts[2]));
            try (RecordingFile recording = new RecordingFile(Path.of(parts[3]))) {
                while (recording.hasMoreEvents()) {
                    RecordedEvent event = recording.readEvent();
                    Instant at = event.getStartTime();
                    if (!at.isBefore(start) && at.isBefore(end)) {
                        add(phase, event);
                    }
                }
            }
        }
        phases.forEach(Perf088ProfileReport::print);
    }

    private static void add(Phase phase, RecordedEvent event) {
        switch (event.getEventType().getName()) {
            case "jdk.ExecutionSample" -> {
                List<RecordedFrame> frames = frames(event);
                if (frames.stream().noneMatch(frame -> type(frame).startsWith(PROTOS))) {
                    phase.otherSamples++;
                    return;
                }
                phase.samples++;
                phase.activity.merge(activity(frames), 1L, Long::sum);
                phase.self.merge(name(frames.get(0)), 1L, Long::sum);
                phase.protos.merge(protosFrame(frames), 1L, Long::sum);
            }
            case "jdk.ObjectAllocationSample" -> {
                List<RecordedFrame> frames = frames(event);
                if (frames.stream().noneMatch(frame -> type(frame).startsWith(PROTOS))) {
                    return;
                }
                long weight = event.getLong("weight");
                RecordedClass allocated = event.getClass("objectClass");
                phase.allocated += weight;
                phase.allocatedClass.merge(allocated.getName(), weight, Long::sum);
                phase.allocatedBy.merge(protosFrame(frames), weight, Long::sum);
            }
            case "jdk.GarbageCollection" ->
                    phase.pauseNanos += event.getDuration("sumOfPauses").toNanos();
            default -> { }
        }
    }

    private static List<RecordedFrame> frames(RecordedEvent event) {
        return event.getStackTrace() == null ? List.of() : event.getStackTrace().getFrames();
    }

    private static String type(RecordedFrame frame) {
        return frame.getMethod().getType().getName();
    }

    private static String name(RecordedFrame frame) {
        String type = type(frame);
        return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethod().getName();
    }

    private static boolean isBytecodeLoop(RecordedFrame frame) {
        return type(frame).contains("ProtosBytecodeRootNodeGen$")
                && type(frame).contains("BytecodeNode")
                && frame.getMethod().getName().equals("continueAt");
    }

    private static String protosFrame(List<RecordedFrame> frames) {
        for (RecordedFrame frame : frames) {
            if (type(frame).startsWith(PROTOS)) {
                return name(frame);
            }
        }
        return "(none)";
    }

    private static String activity(List<RecordedFrame> frames) {
        for (int index = 0; index < frames.size(); index++) {
            RecordedFrame frame = frames.get(index);
            String type = type(frame);
            if (type.equals("java.lang.ClassLoader") || type.startsWith("jdk.internal.loader.")
                    || type.startsWith("java.lang.invoke.MethodHandleNatives")
                    || type.startsWith("java.lang.invoke.InnerClassLambdaMetafactory")) {
                return "class loading and linking";
            }
            if (type.startsWith(PROTOS + "lexer.") || type.startsWith(PROTOS + "parser.")) {
                return "Java lexer and parser";
            }
            if (type.startsWith(PROTOS + "semantic.") || type.startsWith(PROTOS + "analysis.")) {
                return "Java semantic processing";
            }
            // The lowering sources declare the execution package, so match their class names.
            if (type.startsWith(PROTOS + "execution.Canonical")
                    || type.contains("ProtosBytecodeRootNodeGen$Builder")) {
                return "lowering to bytecode";
            }
            if (isBytecodeLoop(frame)) {
                return tier(frames, index);
            }
        }
        return "other host work";
    }

    /** The first frame that is not inlined identifies the compiled code containing the loop. */
    private static String tier(List<RecordedFrame> frames, int loop) {
        for (int index = loop; index < frames.size(); index++) {
            RecordedFrame frame = frames.get(index);
            if (frame.getType().equals("Inlined")) {
                continue;
            }
            if (index > loop && type(frame).endsWith(".OptimizedCallTarget")) {
                return "guest: compiled by Truffle";
            }
            return frame.getType().equals("Interpreted")
                    ? "guest: bytecode interpreter, run by the JVM interpreter"
                    : "guest: bytecode interpreter, compiled by HotSpot";
        }
        return "guest: unknown (truncated stack)";
    }

    private static void print(String label, Phase phase) {
        System.out.printf("%n=== %s: %d window(s), %d samples on Protos threads, %d elsewhere%n",
                label, phase.windows, phase.samples, phase.otherSamples);
        System.out.printf("GC pauses: %.1f ms; sampled allocation: %.1f MiB%n",
                phase.pauseNanos / 1e6, phase.allocated / 1048576.0);
        table("Activity", phase.activity, phase.samples);
        table("Innermost Protos implementation method", phase.protos, phase.samples);
        table("Innermost Java method", phase.self, phase.samples);
        table("Allocated class, by estimated bytes", phase.allocatedClass, phase.allocated);
        table("Allocating Protos implementation method, by estimated bytes",
                phase.allocatedBy, phase.allocated);
    }

    private static void table(String title, Map<String, Long> counts, long total) {
        System.out.println("\n" + title);
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(TOP)
                .forEach(entry -> System.out.printf("  %5.1f%%  %s%n",
                        100.0 * entry.getValue() / total, entry.getKey()));
    }
}
