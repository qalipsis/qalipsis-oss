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

import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.ScenarioLoader
import io.qalipsis.api.scenario.ScenarioLoaderProvider

/**
 * Provides the declarative scenarios of the files given at start-up, outside the classpath, with the option
 * `--scenario-file` or the property [PATHS_PROPERTY].
 */
class FileDescriptorLoaderProvider : ScenarioLoaderProvider {

    override fun loaders(injector: Injector): Collection<ScenarioLoader> {
        val paths = injector.getProperty(PATHS_PROPERTY, Array<String>::class.java).orElse(emptyArray())
        return DescriptorPaths().resolve(paths.asList()).flatMap(DescriptorScenarioLoader::createAll)
    }

    companion object {

        /**
         * Paths of the scenario files, directories or glob patterns to load, see [DescriptorPaths].
         */
        const val PATHS_PROPERTY = "scenarios.descriptors.paths"
    }
}
