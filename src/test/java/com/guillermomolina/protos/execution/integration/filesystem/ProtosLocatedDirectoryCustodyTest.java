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
package com.guillermomolina.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.guillermomolina.protos.runtime.ProtosFileFlow;
import com.guillermomolina.protos.runtime.io.ProtosFilesystemOpenOptions;
import com.guillermomolina.protos.runtime.io.ProtosPathComponents;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** I222: located directories share one custody, which revokes them and their open Files. */
final class ProtosLocatedDirectoryCustodyTest {
    @TempDir Path temporary;

    private static boolean opens(ProtosOrdinaryTreeFilesystemBackend directory) {
        boolean[] opened = new boolean[1];
        directory.open(
                new ProtosPathComponents(List.of("file.txt")),
                ProtosFilesystemOpenOptions.defaults(),
                new ProtosStandardFilesystemProtocol.OpenCompletion() {
                    @Override
                    public boolean commitPortableEffect() {
                        return true;
                    }

                    @Override
                    public void succeeded(
                            ProtosFileFlow.Resource resource,
                            ProtosFileFlow.Capabilities capabilities,
                            Runnable releaseIfUntransferred) {
                        opened[0] = true;
                    }

                    @Override
                    public void failed() {}
                });
        return opened[0];
    }

    @Test
    void closingTheCustodyReleasesFilesAndRevokesEveryDirectory() throws Exception {
        Path root = temporary.toRealPath();
        Path first = Files.createDirectory(root.resolve("first"));
        Path second = Files.createDirectory(root.resolve("second"));
        Files.writeString(first.resolve("file.txt"), "1");
        Files.writeString(second.resolve("file.txt"), "2");
        // The base is never observed, so an absent one does not matter.
        ProtosOrdinaryTreeFilesystemBackend custody =
                ProtosOrdinaryTreeFilesystemBackend.custodyForLocatedDirectories(
                        root.resolve("absent"));
        ProtosOrdinaryTreeFilesystemBackend one = custody.locatedDirectory(first);
        ProtosOrdinaryTreeFilesystemBackend two = custody.locatedDirectory(second);

        assertTrue(opens(one));
        assertTrue(opens(two));
        assertEquals(2, custody.openResourceCountForTesting());

        custody.close();
        assertEquals(0, custody.openResourceCountForTesting());
        assertFalse(opens(one));
        assertFalse(opens(two));
        assertThrows(IOException.class, () -> custody.locatedDirectory(first));
    }
}
