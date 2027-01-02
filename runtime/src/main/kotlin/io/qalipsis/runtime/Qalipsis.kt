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

package io.qalipsis.runtime

import io.qalipsis.runtime.bootstrap.QalipsisBootstrap
import kotlin.system.exitProcess

/**
 * Starter object to launch the application QALIPSIS as a JVM process.
 *
 * @author Eric Jessé
 */
object Qalipsis {

    private lateinit var qalipsisBootstrap: QalipsisBootstrap

    @JvmStatic
    fun main(args: Array<String>) {
        if (System.getProperty(JAVA_HOME) == null) {
            // A native executable has no Java home, but the JDK requires one to look for the fonts of the PDF reports.
            System.setProperty(JAVA_HOME, System.getProperty("user.dir"))
        }
        qalipsisBootstrap = QalipsisBootstrap()
        exitProcess(qalipsisBootstrap.start(args))
    }

    private const val JAVA_HOME = "java.home"
}
