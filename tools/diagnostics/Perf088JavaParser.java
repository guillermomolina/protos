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

import com.guillermomolina.protos.parser.ProtosParser;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PERF088: times the Java parser over given source files, in the output format of
 * {@code protos/benchmarks/source/FrontendCompare.protos}.
 *
 * <p>Normally started by {@code tools/diagnostics/perf088_compare.py}. Run directly from the
 * repository root with {@code java -cp <built jar> tools/diagnostics/Perf088JavaParser.java
 * <rounds> <file>...}. The first file's round 0 includes loading the parser classes.
 */
public final class Perf088JavaParser {
    private Perf088JavaParser() {}

    public static void main(String[] args) throws Exception {
        int rounds = Integer.parseInt(args[0]);
        String[] sources = new String[args.length - 1];
        for (int index = 0; index < sources.length; index++) {
            sources[index] = Files.readString(Path.of(args[index + 1]));
        }
        for (int index = 0; index < sources.length; index++) {
            String source = sources[index];
            int scalars = source.codePointCount(0, source.length());
            for (int round = 0; round < rounds; round++) {
                long before = System.nanoTime();
                var program = new ProtosParser(source).parseProgram();
                long elapsed = System.nanoTime() - before;
                System.out.println("frontend=java file=" + args[index + 1]
                        + " round=" + round + " scalars=" + scalars
                        + " expressions=" + program.expressions().size()
                        + " nanos=" + elapsed);
            }
        }
    }
}
