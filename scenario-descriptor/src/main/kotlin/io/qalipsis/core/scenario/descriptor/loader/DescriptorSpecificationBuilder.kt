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
import io.qalipsis.api.scenario.ClasspathScenarioInitializer
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.core.scenario.CampaignSpecificationBuilder
import jakarta.inject.Singleton
import java.time.Instant
import java.util.Collections
import java.util.WeakHashMap

/**
 * Builds the declarative scenarios of a campaign, from the documents of the factory or the ones of the campaign.
 *
 * The loaders are kept by the specifications they created, as long as the specifications are in use.
 */
@Singleton
internal class DescriptorSpecificationBuilder(
    private val injector: Injector,
    private val dryRun: DescriptorDryRun,
    stepBinders: Collection<StepBinder>
) : CampaignSpecificationBuilder {

    override val stepTypes = stepBinders.mapTo(sortedSetOf()) { it.type }

    private val loaders = Collections.synchronizedMap(WeakHashMap<ConfiguredScenarioSpecification, DescriptorScenarioLoader>())

    /**
     * Keeps [loader] to build [specification] again later.
     */
    fun register(specification: ConfiguredScenarioSpecification, loader: DescriptorScenarioLoader) {
        loaders[specification] = loader
    }

    override fun build(
        specification: ConfiguredScenarioSpecification,
        configuration: Map<String, String>
    ): ConfiguredScenarioSpecification? = loaders[specification]?.let { load(it, configuration) }

    override fun build(
        scenarioName: ScenarioName,
        descriptor: String,
        configuration: Map<String, String>
    ): ConfiguredScenarioSpecification {
        val loader = DescriptorScenarioLoader.createAll(DescriptorFile(CAMPAIGN_DOCUMENT, descriptor, Instant.now()))
            .singleOrNull { it.name == scenarioName }
        requireNotNull(loader) { "The scenario $scenarioName is not declared once in the document of the campaign" }
        return load(loader, configuration)
    }

    override fun buildAll(descriptor: String, configuration: Map<ScenarioName, Map<String, String>>?) =
        dryRun.verify(DescriptorContent(UPLOADED_DOCUMENT, descriptor, Instant.now()), configuration)

    private fun load(loader: DescriptorScenarioLoader, configuration: Map<String, String>) =
        ClasspathScenarioInitializer.load(injector, listOf(loader.withOverrides(configuration))).getValue(loader.name)

    private companion object {

        // Names of the documents in the error messages.
        const val CAMPAIGN_DOCUMENT = "campaign"

        const val UPLOADED_DOCUMENT = "document"
    }
}
