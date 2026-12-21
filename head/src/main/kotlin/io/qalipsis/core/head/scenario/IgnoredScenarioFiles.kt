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

package io.qalipsis.core.head.scenario

import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.lifetime.HeadStartupComponent
import jakarta.inject.Singleton

/**
 * Warns that the scenario files given to a head at start-up are ignored: only the head of the commercial edition
 * uploads them, replacing this component.
 */
@Singleton
@Requirements(
    Requires(env = [ExecutionEnvironments.HEAD]),
    Requires(property = IgnoredScenarioFiles.SCENARIO_FILES_PROPERTY)
)
class IgnoredScenarioFiles(
    @Property(name = SCENARIO_FILES_PROPERTY) private val paths: List<String>
) : HeadStartupComponent {

    override fun init() {
        log.warn { "The scenario files ${paths.joinToString()} are ignored, only the commercial edition uploads them to the head" }
    }

    companion object {

        /**
         * Paths of the scenario files given at start-up with the option `--scenario-file`.
         */
        const val SCENARIO_FILES_PROPERTY = "scenarios.descriptors.paths"

        private val log = logger()
    }
}
