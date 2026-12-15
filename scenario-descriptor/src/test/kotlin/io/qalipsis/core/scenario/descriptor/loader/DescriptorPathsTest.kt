/*
 * QALIPSIS
 * Copyright (C) 2022 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

package io.qalipsis.core.scenario.descriptor.loader

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasMessage
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

internal class DescriptorPathsTest {

    @TempDir
    lateinit var root: Path

    private lateinit var paths: DescriptorPaths

    private var stdinReads = 0

    @BeforeEach
    internal fun setUp() {
        listOf("b.yaml", "a.yml", "notes.txt", "sub/c.json", "sub/deeper/d.yaml", "other/e.yaml").forEach { file ->
            root.resolve(file).also { Files.createDirectories(it.parent) }.toFile().writeText("content of $file")
        }
        paths = DescriptorPaths(root) { stdinReads++; "content of stdin" }
    }

    @Test
    internal fun `given files and directories when resolving then the scenario files are read in order`() {
        val files = paths.resolve(listOf("other/e.yaml", "sub", "notes.txt"))

        assertThat(files.map { it.name }).containsExactly(
            "other/e.yaml", "sub/c.json", "sub/deeper/d.yaml", "notes.txt"
        )
        assertThat(files.first().content).isEqualTo("content of other/e.yaml")
    }

    @Test
    internal fun `given a directory when resolving then only the scenario files are read, sorted by path`() {
        assertThat(paths.resolve(listOf(".")).map { it.name }).containsExactly(
            "a.yml", "b.yaml", "other/e.yaml", "sub/c.json", "sub/deeper/d.yaml"
        )
    }

    @Test
    internal fun `given values separated by commas when resolving then all of them are read`() {
        assertThat(paths.resolve(listOf(" b.yaml , other/e.yaml,", "a.yml")).map { it.name })
            .containsExactly("b.yaml", "other/e.yaml", "a.yml")
    }

    @Test
    internal fun `given glob patterns when resolving then the matching files are read`() {
        assertThat(paths.resolve(listOf("*.y*ml")).map { it.name }).containsExactly("a.yml", "b.yaml")
        assertThat(paths.resolve(listOf("sub/**.yaml")).map { it.name }).containsExactly("sub/deeper/d.yaml")
        assertThat(paths.resolve(listOf("s?b")).map { it.name }).containsExactly("sub/c.json", "sub/deeper/d.yaml")
    }

    @Test
    internal fun `given the same file several times when resolving then it is read once`() {
        assertThat(paths.resolve(listOf("sub/c.json", "sub", root.resolve("sub/./c.json").toString())).map { it.name })
            .containsExactly("sub/c.json", "sub/deeper/d.yaml")
    }

    @Test
    internal fun `given the standard input when resolving then it is read once`() {
        val files = paths.resolve(listOf("-", "b.yaml", "-"))

        assertThat(files.map { it.name }).containsExactly("<stdin>", "b.yaml")
        assertThat(files.first().content).isEqualTo("content of stdin")
        assertThat(stdinReads).isEqualTo(1)
    }

    @Test
    internal fun `given a file outside the working directory when resolving then its name is absolute`(@TempDir other: Path) {
        val file = other.resolve("outside.yaml").also { it.toFile().writeText("outside") }

        assertThat(paths.resolve(listOf(file.toString())).map { it.name }).containsExactly(file.toRealPath().toString())
    }

    @Test
    internal fun `given a missing path or a pattern without match when resolving then it fails`() {
        assertThat(assertThrows<IllegalArgumentException> { paths.resolve(listOf("b.yaml", "missing.yaml")) })
            .hasMessage("The scenario file or directory 'missing.yaml' does not exist")
        assertThat(assertThrows<IllegalArgumentException> { paths.resolve(listOf("*.xml")) })
            .hasMessage("The pattern '*.xml' does not match any scenario file or directory")
        assertThat(assertThrows<IllegalArgumentException> { paths.resolve(listOf("missing/*.yaml")) })
            .hasMessage("The pattern 'missing/*.yaml' does not match any scenario file or directory")
    }
}
