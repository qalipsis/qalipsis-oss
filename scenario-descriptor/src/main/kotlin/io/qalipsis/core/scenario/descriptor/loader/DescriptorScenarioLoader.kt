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
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.campaigns.ScenarioParameterSummary
import io.qalipsis.core.campaigns.ScenarioSummary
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
     * Describes the scenario as far as possible without building it: its workflow and the types of its steps are only
     * known once it is built.
     */
    fun outline() = ScenarioSummary(
        name = name,
        description = description,
        version = version,
        builtAt = builtAt,
        minionsCount = (document.scenario[MINIONS_COUNT]?.asScalar()?.value as? Number)?.toInt() ?: DEFAULT_MINIONS_COUNT,
        directedAcyclicGraphs = emptyList(),
        source = ScenarioSource.FILE,
        parameters = document.configuration.values.map { it.toParameter() }.map {
            ScenarioParameterSummary(
                key = it.key,
                type = it.type,
                required = it.required,
                defaultValue = it.defaultValue.orEmpty(),
                description = it.description.orEmpty(),
                secret = it.secret
            )
        },
        verified = false
    )

    /**
     * Whether all the configuration of the scenario has a value without the one of a campaign: a property without
     * default or a secret has none, so that the scenario cannot be built.
     */
    val isBuildableWithoutCampaign: Boolean
        get() = document.configuration.values.none { it.isSecret || it.default == null }

    /**
     * Creates a loader of the same scenario, with the configuration of a campaign.
     */
    fun withOverrides(overrides: Map<String, String>) = DescriptorScenarioLoader(document, contentHash, builtAt, overrides)

    // Origin of the scenario, when its name is used several times.
    override fun toString() = document.location.toString()

    companion object {

        private const val HASH_LENGTH = 12

        private const val MINIONS_COUNT = "minionsCount"

        private const val DEFAULT_MINIONS_COUNT = 1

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

        /**
         * Creates the loaders of all the scenarios of the file, failing when a scenario is declared several times.
         *
         * @throws IllegalArgumentException when a scenario is declared several times in the file
         */
        fun createUnique(file: DescriptorFile): List<DescriptorScenarioLoader> = createAll(file).also { loaders ->
            val duplicates = loaders.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
            require(duplicates.isEmpty()) {
                "The scenarios ${duplicates.joinToString()} are declared several times in ${file.name}"
            }
        }
    }
}
