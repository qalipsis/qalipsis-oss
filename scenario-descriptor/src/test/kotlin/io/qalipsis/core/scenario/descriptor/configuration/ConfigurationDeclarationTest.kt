/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.core.scenario.descriptor.configuration

import assertk.assertThat
import assertk.assertions.containsExactly
import io.qalipsis.api.scenario.ScenarioParameter
import io.qalipsis.core.scenario.descriptor.loader.DescriptorParser
import org.junit.jupiter.api.Test

internal class ConfigurationDeclarationTest {

    @Test
    internal fun `should describe the declarations as parameters of the scenario`() {
        val declarations = DescriptorParser.parse(
            "test.yaml", """
            target.url: http://default
            load.minions: { type: Integer, default: 0100, description: Count of minions }
            debug: { type: boolean }
            api.token: { secret: true, description: Token of the API }
            """.trimIndent()
        ).single().asObject()

        val parameters = ConfigurationDeclaration.parse(declarations).values.map(ConfigurationDeclaration::toParameter)

        assertThat(parameters).containsExactly(
            ScenarioParameter("target.url", "string", required = false, defaultValue = "http://default"),
            ScenarioParameter("load.minions", "integer", required = false, defaultValue = "0100", description = "Count of minions"),
            ScenarioParameter("debug", "boolean", required = true),
            ScenarioParameter("api.token", "string", required = true, description = "Token of the API", secret = true)
        )
    }
}
