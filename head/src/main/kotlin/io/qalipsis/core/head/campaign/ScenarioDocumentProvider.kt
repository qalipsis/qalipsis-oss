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

package io.qalipsis.core.head.campaign

import io.micronaut.context.annotation.Secondary
import io.qalipsis.api.context.ScenarioName
import jakarta.inject.Singleton

/**
 * Provides the YAML or JSON documents of the scenarios declared on the head, which the factories build for the
 * campaign only.
 */
interface ScenarioDocumentProvider {

    /**
     * Returns the documents of the scenarios among [scenarios] that are declared on the head, by scenario name.
     */
    suspend fun documents(tenant: String, scenarios: Collection<ScenarioName>): Map<ScenarioName, String>
}

/**
 * Default implementation, when no scenario can be declared on the head.
 */
@Singleton
@Secondary
internal class NoScenarioDocumentProvider : ScenarioDocumentProvider {

    override suspend fun documents(tenant: String, scenarios: Collection<ScenarioName>) = emptyMap<ScenarioName, String>()
}
