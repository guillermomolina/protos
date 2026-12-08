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

import com.guillermomolina.protos.lexer.LexicalError;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Immutable former-recognizer observations; never recognizes or reconstructs source trees. */
final class HistoricalFrontendReferences {
    static final String STRICT = "protos.frontend.referenceCoverage.strict";
    private static final String ROOT = "/i190-oracle-retirement/";

    record Baseline(String source, String projection) {}
    record Corpus(String sourceDigest, String lexicalStatus, int rejectScalar,
                  String lexicalDigest, String parserStatus, String parserDigest) {}

    private static final Map<String, Baseline> BASELINE = loadBaseline();
    private static final Map<String, Corpus> CORPUS = loadCorpus();
    private static final Map<String, Integer> DOCUMENTS = loadDocuments();

    private HistoricalFrontendReferences() {}

    /** Explicit code units avoid Charset replacement of unpaired surrogates. */
    static byte[] units(String value) {
        byte[] bytes = new byte[value.length() * 2];
        for (int i = 0; i < value.length(); i++) {
            bytes[2 * i] = (byte) (value.charAt(i) >>> 8);
            bytes[2 * i + 1] = (byte) value.charAt(i);
        }
        return bytes;
    }

    static String hash(String value) {
        return digest(units(value));
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String decode(String value) {
        byte[] bytes = Base64.getDecoder().decode(value);
        require(bytes.length % 2 == 0, "odd UTF-16 fixture length");
        char[] chars = new char[bytes.length / 2];
        for (int i = 0; i < chars.length; i++) {
            chars[i] = (char) ((bytes[2 * i] & 255) << 8 | (bytes[2 * i + 1] & 255));
        }
        return new String(chars);
    }

    private static List<String> lines(String name, String checksum) {
        try (var input = HistoricalFrontendReferences.class.getResourceAsStream(ROOT + name)) {
            require(input != null, "missing historical fixture " + name);
            byte[] bytes = input.readAllBytes();
            if (checksum != null) require(checksum.equals(digest(bytes)), "fixture digest " + name);
            return new String(bytes, StandardCharsets.UTF_8).lines().toList();
        } catch (IOException failure) {
            throw new AssertionError("reading historical fixture " + name, failure);
        }
    }

    private static Map<String, Baseline> loadBaseline() {
        Map<String, Baseline> result = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (String line : lines("baseline.tsv",
                "172327ff1241773d24eb9efe515336c8916e9e161e3b26988fa33c855f5b2e37")) {
            String[] f = line.split("\t", -1);
            require(f.length == 5, "baseline field count");
            String source = decode(f[3]);
            String projection = decode(f[4]);
            require(f[1].equals(hash(source)) && f[2].equals(hash(projection)), "baseline binding");
            require(result.put(f[0] + ":" + f[1], new Baseline(source, projection)) == null,
                    "duplicate baseline");
            counts.merge(f[0], 1, Integer::sum);
        }
        require(counts.equals(Map.of("lexer", 110, "parser", 138, "lexical-diagnostic", 68,
                "syntax-diagnostic", 4, "tooling", 13, "canonical-parity", 25)), "baseline counts");
        return Map.copyOf(result);
    }

    private static Map<String, Corpus> loadCorpus() {
        Map<String, Corpus> result = new HashMap<>();
        for (String line : lines("corpus.tsv",
                "b15e9d364a027a65f9be08a97973ee2579cbfd92494149c5de843c3af8885763")) {
            String[] f = line.split("\t", -1);
            require(f.length == 7, "corpus field count");
            require(Set.of("OK", "LEXICAL").contains(f[2])
                    && Set.of("OK", "LEXICAL", "SYNTAX").contains(f[5]), "corpus classification");
            require("OK".equals(f[2]) ? "-1".equals(f[3]) : Integer.parseInt(f[3]) >= 0,
                    "corpus lexical rejection position");
            require(result.put(f[0], new Corpus(f[1], f[2], Integer.parseInt(f[3]),
                    f[4], f[5], f[6])) == null, "duplicate corpus label");
        }
        require(result.size() == 1978 && result.keySet().stream()
                .filter(key -> key.startsWith("file:")).count() == 1393, "corpus counts");
        return Map.copyOf(result);
    }

    private static Map<String, Integer> loadDocuments() {
        Map<String, Integer> result = new HashMap<>();
        for (String line : lines("markdown-inventory.tsv", null)) {
            String[] f = line.split("\t", -1);
            require(f.length == 2, "document field count");
            require(result.put(f[0], Integer.parseInt(f[1])) == null, "duplicate document");
        }
        require(result.size() == 116 && result.values().stream().mapToInt(Integer::intValue).sum() == 585,
                "Markdown inventory counts");
        return Map.copyOf(result);
    }

    static Baseline find(String family, String source) {
        Baseline found = BASELINE.get(family + ":" + hash(source));
        if (found != null) require(source.equals(found.source()), "baseline source mismatch");
        return found;
    }

    static String baseline(String family, String source) {
        Baseline found = find(family, source);
        require(found != null, "uncaptured bounded " + family + " source=" + hash(source));
        return found.projection();
    }

    static Corpus corpus(String label, String source) {
        Corpus found = CORPUS.get(label);
        return found != null && found.sourceDigest().equals(hash(source)) ? found : null;
    }

    static String label(String label) {
        String normalized = label.replace('\\', '/');
        for (String marker : List.of(" protos block ", " protos fragment ")) {
            int at = normalized.indexOf(marker);
            if (at >= 0) return "markdown:" + normalized.substring(0, at)
                    + "#" + normalized.substring(at + marker.length());
        }
        return "file:" + normalized;
    }

    static void unreferenced(String label, String source) {
        System.out.println("UNREFERENCED " + label + " sourceSha256=" + hash(source));
    }

    /** A bounded parser snapshot contains precisely one encoded String, not an AST decoder. */
    static String parserLine(String source) {
        String encoded = baseline("parser", source);
        return string(encoded, 0);
    }

    /** Checks the Native fixture transcription against the untouched independent capture. */
    static void verifyCanonicalReferences() {
        require(ProtosI190AFrontendProbe.PARITY_SOURCES.size() == ProtosI190CanonicalReferences.COUNT,
                "canonical reference count");
        for (int i = 0; i < ProtosI190CanonicalReferences.COUNT; i++) {
            ProtosI190CanonicalReferences.Expected expected = ProtosI190CanonicalReferences.at(i);
            require(expected.source().equals(ProtosI190AFrontendProbe.PARITY_SOURCES.get(i)),
                    "canonical reference source " + i);
            String encoded = "R" + observe("com.guillermomolina.protos.execution.ProtosI190AFrontendProbe$Outcome")
                    + "2:" + observe("status") + observe(expected.status())
                    + observe("canonical") + observe(expected.canonical());
            require(baseline("canonical-parity", expected.source()).equals(encoded),
                    "typed canonical reference differs from independent capture " + i);
        }
    }

    private static String string(String encoded, int start) {
        require(encoded.charAt(start) == 'S', "expected fixture String");
        int colon = encoded.indexOf(':', start);
        int length = Integer.parseInt(encoded.substring(start + 1, colon));
        return encoded.substring(colon + 1, colon + 1 + length);
    }

    static int lexerRejection(String encoded) {
        int at = encoded.lastIndexOf("DS17:java.lang.IntegerS");
        require(at >= 0, "missing lexer rejection offset");
        return Integer.parseInt(string(encoded, at + "DS17:java.lang.Integer".length()));
    }

    /** Reads only the captured diagnostic tuple; no source recognition or object reconstruction. */
    static LexicalError lexicalError(String source) {
        String encoded = baseline("lexical-diagnostic", source);
        String prefix = "L3:S7:LEXICALIDS17:java.lang.Integer";
        require(encoded.startsWith(prefix), "expected former lexical rejection");
        String offset = string(encoded, prefix.length());
        int colon = encoded.indexOf(':', prefix.length());
        String message = string(encoded, colon + 1 + offset.length());
        return new LexicalError(message, Integer.parseInt(offset));
    }

    /**
     * The capture's narrow structural observation format. Records are observed in declaration
     * order, including every field; unknown values fail closed. JVM tests only: never staged in
     * the Native probe, production classes or product JAR. This is not a deserializer.
     */
    static String observe(Object value) {
        StringBuilder out = new StringBuilder();
        append(out, value);
        return out.toString();
    }

    private static void append(StringBuilder out, Object value) {
        switch (value) {
            case null -> out.append("N;");
            case String s -> out.append('S').append(s.length()).append(':').append(s);
            case Boolean b -> out.append(b ? "B1;" : "B0;");
            case Number n -> {
                out.append('D');
                append(out, n.getClass().getName());
                append(out, n.toString());
            }
            case Enum<?> e -> {
                out.append('E');
                append(out, e.getDeclaringClass().getName());
                append(out, e.name());
            }
            case Optional<?> o -> {
                out.append('O');
                append(out, o.orElse(null));
            }
            case OptionalInt o -> {
                out.append('I');
                append(out, o.isPresent() ? o.getAsInt() : null);
            }
            case List<?> list -> {
                out.append('L').append(list.size()).append(':');
                for (Object element : list) append(out, element);
            }
            case Record record -> {
                out.append('R');
                append(out, record.getClass().getName());
                var components = record.getClass().getRecordComponents();
                out.append(components.length).append(':');
                for (var component : components) {
                    append(out, component.getName());
                    try {
                        var accessor = component.getAccessor();
                        accessor.setAccessible(true);
                        append(out, accessor.invoke(record));
                    } catch (ReflectiveOperationException failure) {
                        throw new AssertionError("cannot observe fixture record", failure);
                    }
                }
            }
            default -> throw new AssertionError("unsupported fixture observation " + value.getClass());
        }
    }

    /** Per-exhaustive-test accounting, including missing entries and zero-block documents. */
    static final class Coverage {
        private final Set<String> matched = new HashSet<>();
        private final List<String> unreferenced = new ArrayList<>();
        private final Map<String, Integer> documents = new HashMap<>();

        void source(String label, String source) {
            if (corpus(label, source) != null) {
                require(matched.add(label), "duplicate corpus input " + label);
            } else {
                unreferenced.add(label);
            }
        }

        void document(Path path, int blocks) {
            String label = path.toString().replace('\\', '/');
            require(documents.put(label, blocks) == null, "duplicate document input " + label);
        }

        void finish() {
            Set<String> missing = new java.util.TreeSet<>(CORPUS.keySet());
            missing.removeAll(matched);
            System.out.println("Historical reference coverage: matching=" + matched.size()
                    + "/1978 newOrChanged=" + unreferenced.size()
                    + " unmatchedHistorical=" + missing.size()
                    + " markdownInventoryMatches=" + DOCUMENTS.equals(documents));
            if (!unreferenced.isEmpty()) System.out.println("New or changed inputs: " + unreferenced);
            if (!missing.isEmpty()) System.out.println("Unmatched historical inputs: " + missing);
            if (!DOCUMENTS.equals(documents)) System.out.println("Current Markdown inventory: " + documents);
            if (Boolean.getBoolean(STRICT)) {
                require(unreferenced.isEmpty() && missing.isEmpty() && DOCUMENTS.equals(documents),
                        "strict historical reference coverage incomplete");
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
