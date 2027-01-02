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

package io.qalipsis.runtime.test

import java.io.File
import java.net.URI

/**
 * Execution of a native executable in the working directory of the test. The configuration and the scenarios of the test
 * classpath, unknown by the executable, are provided as files.
 *
 * @property executable path of the native executable
 */
internal class NativeTestProcess(private val executable: String) {

    fun execute(arguments: List<String>, environments: List<String>): Int {
        val configurationFiles = environments.flatMap { resources("application-$it.yml") }
        val configuration = if (configurationFiles.isEmpty()) emptyList()
        else listOf("-Dmicronaut.config.files=${configurationFiles.joinToString(",")}")
        val scenarioFolders = resources("scenarios").flatMap { listOf("-f", it.path) }
        val command = listOf(executable) + configuration + arguments + scenarioFolders + "--scenario-file-only"

        val logs = File.createTempFile("qalipsis-native", ".log")
        val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(logs).start()
        return try {
            // Interrupted when the timeout of the test expires.
            process.waitFor()
        } finally {
            process.destroyForcibly()
            println(logs.readText())
            logs.delete()
        }
    }

    /**
     * Files of the classpath, ignoring the ones in JARs, which are also in the executable.
     */
    private fun resources(name: String): List<File> = Thread.currentThread().contextClassLoader.getResources(name).asSequence()
        .filter { it.protocol == "file" }
        .map { File(URI(it.toString())) }
        .toList()
}
