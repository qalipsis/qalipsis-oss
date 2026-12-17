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

import java.net.URI
import java.nio.file.FileSystem
import java.nio.file.FileSystemNotFoundException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Instant
import kotlin.streams.toList

/**
 * Content of a file containing declarative scenarios, as read from the classpath, before parsing.
 *
 * A file holds one or several scenarios: a YAML file can contain several documents separated by `---`,
 * each one being a scenario; a JSON file contains a single one. Each scenario of the file gets its own
 * [DescriptorScenarioLoader], see [DescriptorScenarioLoader.createAll].
 *
 * @property name identifier of the file, used as source in the locations of the error messages, for example
 * `/app/build/resources/main/scenarios/orders.yaml:12:5`. It is the path of the file when it is in a directory,
 * else its URI: `jar:file:/app/lib/scenarios.jar!/scenarios/orders.yaml` in a jar, or
 * `resource:/scenarios/orders.yaml` in a native image.
 * @property content text of the file, decoded as UTF-8. Its hash is the version of the scenarios that do not set any.
 * @property lastModified date of the last change of the file, given as the build date ([io.qalipsis.api.scenario.ScenarioLoader.builtAt])
 * of its scenarios.
 */
internal class DescriptorFile(val name: String, val content: String, val lastModified: Instant) {

    companion object {

        private val EXTENSIONS = setOf("yaml", "yml", "json")

        /**
         * Returns `true` when the extension of the file is one of the declarative scenarios.
         */
        fun isDescriptor(path: Path): Boolean = path.toString().substringAfterLast('.').lowercase() in EXTENSIONS

        /**
         * Reads the file, decoded as UTF-8.
         */
        fun read(path: Path, name: String): DescriptorFile =
            DescriptorFile(name, String(Files.readAllBytes(path), Charsets.UTF_8), Files.getLastModifiedTime(path).toInstant())
    }
}

/**
 * Searches the scenarios packaged in the folder `scenarios` of the classpath: directories, jars and native images.
 */
internal class ClasspathDescriptorFiles(
    private val classLoader: ClassLoader = ClasspathDescriptorFiles::class.java.classLoader
) {

    /**
     * Returns the files with the extension `yaml`, `yml` or `json` under the folders `scenarios` of the classpath,
     * at any depth, sorted by path in each folder.
     */
    fun findAll(): List<DescriptorFile> = classLoader.getResources(ROOT_FOLDER)
        .asSequence()
        .map { it.toURI() }
        .distinct()
        .flatMap(::findIn)
        .toList()

    /**
     * Reads the files of a root folder of the classpath, which is either a directory or a folder in a JAR file.
     */
    private fun findIn(root: URI): List<DescriptorFile> = if (root.scheme == "file") {
        read(Paths.get(root))
    } else {
        // Only a file system that was opened here has to be closed.
        val opened: FileSystem? = try {
            FileSystems.getFileSystem(root)
            null
        } catch (e: FileSystemNotFoundException) {
            FileSystems.newFileSystem(root, emptyMap<String, Any>())
        }
        opened.use { read(Paths.get(root)) }
    }

    /**
     * Reads all the scenario files under the folder, sorted by path to always load them in the same order.
     */
    private fun read(root: Path): List<DescriptorFile> = Files.walk(root).use { paths ->
        paths.filter { path -> Files.isRegularFile(path) && DescriptorFile.isDescriptor(path) }
            .sorted()
            .toList()
    }.map { path ->
        DescriptorFile.read(path, if (path.fileSystem == FileSystems.getDefault()) path.toString() else path.toUri().toString())
    }

    private companion object {

        const val ROOT_FOLDER = "scenarios"
    }
}
