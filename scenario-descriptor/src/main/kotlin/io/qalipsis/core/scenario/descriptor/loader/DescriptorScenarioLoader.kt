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

import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.ScenarioLoader
import io.qalipsis.core.scenario.descriptor.binding.ScenarioAssembler
import java.security.MessageDigest
import java.time.Instant

/**
 * Loader of a single declarative scenario.
 *
 * @param overrides values of configuration properties of a single campaign
 */
internal class DescriptorScenarioLoader(
    private val document: ScenarioDocument,
    private val contentHash: String,
    override val builtAt: Instant,
    private val overrides: Map<String, String> = emptyMap()
) : ScenarioLoader {

    override val name: ScenarioName = document.name

    override val description: String? = document.description

    override val version: String = document.version ?: contentHash

    override fun load(injector: Injector) {
        val specification = injector.getBean(ScenarioAssembler::class.java).assemble(document, overrides)
        injector.getBean(DescriptorSpecificationBuilder::class.java).register(specification, this)
    }

    /**
     * Creates a loader of the same scenario, with the configuration of a campaign.
     */
    fun withOverrides(overrides: Map<String, String>) = DescriptorScenarioLoader(document, contentHash, builtAt, overrides)

    // Origin of the scenario, when its name is used several times.
    override fun toString() = document.location.toString()

    companion object {

        private const val HASH_LENGTH = 12

        /**
         * Creates the loaders of all the scenarios of the file.
         */
        fun createAll(file: DescriptorFile): List<DescriptorScenarioLoader> {
            val hash = MessageDigest.getInstance("SHA-256").digest(file.content.toByteArray())
                .joinToString("") { "%02x".format(it) }
                .take(HASH_LENGTH)
            return DescriptorParser.parse(file.name, file.content)
                .map { DescriptorScenarioLoader(ScenarioDocument(it.asObject()), hash, file.lastModified) }
        }
    }
}
