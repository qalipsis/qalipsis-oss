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
import jakarta.inject.Singleton

/**
 * Verifies the declarative scenarios of a document without registering them, for example before they are distributed
 * to the factories.
 */
@Singleton
class DescriptorDryRun(private val injector: Injector) {

    /**
     * Creates the specifications of the scenarios declared in [document].
     *
     * @param configuration values of the configuration of a campaign, by scenario: when set, only its scenarios are
     * created, with their values
     * @throws io.qalipsis.api.scenario.descriptor.DescriptorException when the document is not valid, the exception
     * gives the location of the error
     * @throws IllegalArgumentException when a scenario is declared several times in the document
     */
    fun verify(
        document: DescriptorContent,
        configuration: Map<ScenarioName, Map<String, String>>? = null
    ): Map<ScenarioName, ConfiguredScenarioSpecification> {
        val loaders = DescriptorScenarioLoader.createUnique(DescriptorFile(document.name, document.content, document.lastModified))
        val selectedLoaders = configuration?.let { values ->
            loaders.filter { it.name in values }.map { it.withOverrides(values.getValue(it.name)) }
        } ?: loaders
        return ClasspathScenarioInitializer.load(injector, selectedLoaders)
    }
}
