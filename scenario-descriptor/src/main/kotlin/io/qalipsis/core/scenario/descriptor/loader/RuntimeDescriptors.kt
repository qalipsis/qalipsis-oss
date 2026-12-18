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

import jakarta.inject.Singleton
import java.time.Instant

/**
 * Declarative scenarios received while the factory runs, for example from the head, in addition to the files.
 *
 * Replacing them has no effect until the scenarios of the factory are refreshed.
 */
@Singleton
class RuntimeDescriptors {

    @Volatile
    private var current: Collection<DescriptorContent> = emptyList()

    val documents: Collection<DescriptorContent>
        get() = current

    /**
     * Replaces all the documents previously received.
     */
    fun replaceAll(documents: Collection<DescriptorContent>) {
        current = documents.toList()
    }
}

/**
 * Content of a YAML or JSON document declaring one or more scenarios.
 *
 * @property name name of the document in the error messages, such as the name of a file
 * @property content YAML or JSON content
 * @property lastModified instant when the content was last changed, used as build instant of its scenarios
 */
data class DescriptorContent(val name: String, val content: String, val lastModified: Instant)
