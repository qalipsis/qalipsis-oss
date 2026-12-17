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

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import kotlin.streams.toList

/**
 * Resolves the paths of the scenario files given at start-up into their content.
 *
 * Each value can be:
 * - a list of values separated by commas: `checkout.yaml,login.yaml`;
 * - a file, whatever its extension: `checkout.yaml`;
 * - a directory, of which all the files with the extension `yaml`, `yml` or `json` are read, at any depth and sorted
 *   by path: `scenarios/`;
 * - a glob pattern, which has to match at least one file or directory: `*.yaml`, `scenarios/check*`,
 *   `**` matching any number of directories;
 * - `-` to read a single file from the standard input.
 *
 * The relative paths are resolved from [workingDirectory]. A file designated several times, even with different
 * paths, is only read once.
 *
 * @property stdin reads the standard input, called once at most
 */
internal class DescriptorPaths(
    private val workingDirectory: Path = Paths.get("").toAbsolutePath(),
    private val stdin: () -> String = { String(System.`in`.readBytes(), Charsets.UTF_8) }
) {

    /**
     * Returns the content of all the files designated by [values], in the order of the values.
     *
     * @throws IllegalArgumentException when a path does not exist or a glob pattern matches nothing
     */
    fun resolve(values: Collection<String>): List<DescriptorFile> {
        // The files by their real path, to read each one once.
        val files = linkedMapOf<String, DescriptorFile>()
        values.asSequence()
            .flatMap { it.split(SEPARATOR) }
            .map(String::trim)
            .filter(String::isNotEmpty)
            .forEach { value ->
                when {
                    value == STDIN -> files.getOrPut(STDIN) { DescriptorFile(STDIN_NAME, stdin(), Instant.now()) }
                    isGlob(value) -> glob(value).forEach { files.putAll(read(it)) }
                    else -> files.putAll(read(existing(value)))
                }
            }
        return files.values.toList()
    }

    /**
     * Resolves a path written without any pattern. A missing file is an error, while a pattern can match nothing.
     */
    private fun existing(value: String): Path = workingDirectory.resolve(value).also {
        require(Files.exists(it)) { "The scenario file or directory '$value' does not exist" }
    }

    /**
     * Returns the files and directories matching the pattern, sorted by path.
     *
     * The pattern is split in two: the directory without any special character, from which the search starts,
     * and the pattern of the paths relative to it. For `scenarios/v?/checkout.yaml`, the paths under `scenarios`
     * are matched with `v?/checkout.yaml`.
     */
    private fun glob(value: String): List<Path> {
        val segments = value.split('/', '\\')
        val fixedSegments = segments.takeWhile { !isGlob(it) }
        val root = workingDirectory.resolve(fixedSegments.joinToString("/").ifEmpty { "." }).normalize()
        val matcher = FileSystems.getDefault().getPathMatcher("glob:" + segments.drop(fixedSegments.size).joinToString("/"))
        val matches = if (Files.isDirectory(root)) {
            Files.walk(root).use { paths ->
                paths.filter { it != root && matcher.matches(root.relativize(it)) }.sorted().toList()
            }
        } else {
            emptyList()
        }
        require(matches.isNotEmpty()) { "The pattern '$value' does not match any scenario file or directory" }
        return matches
    }

    /**
     * Reads the file, or the scenario files of the directory, by their real path.
     */
    private fun read(path: Path): Map<String, DescriptorFile> {
        val files = if (Files.isDirectory(path)) {
            Files.walk(path).use { paths -> paths.filter { Files.isRegularFile(it) && DescriptorFile.isDescriptor(it) }.sorted().toList() }
        } else {
            listOf(path)
        }
        return files.associate { file ->
            val real = file.toRealPath()
            real.toString() to DescriptorFile.read(real, displayName(real))
        }
    }

    /**
     * Name of the file in the error messages: relative to the working directory when it is inside, else absolute.
     */
    private fun displayName(real: Path): String {
        val root = workingDirectory.toRealPath()
        return if (real.startsWith(root)) root.relativize(real).toString() else real.toString()
    }

    /**
     * Tells whether the value contains a special character of the patterns of paths.
     */
    private fun isGlob(value: String) = value.any { it in GLOB_CHARACTERS }

    private companion object {

        const val SEPARATOR = ','

        const val STDIN = "-"

        const val STDIN_NAME = "<stdin>"

        val GLOB_CHARACTERS = setOf('*', '?', '[', '{')
    }
}
