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

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.micronaut.context.ApplicationContext
import io.qalipsis.core.configuration.ExecutionEnvironments
import org.junit.jupiter.api.Test

internal class AutostartCampaignConfigurationTest {

    @Test
    internal fun `should bind the values of the configuration of the scenarios with their raw keys`() {
        ApplicationContext.builder(ExecutionEnvironments.AUTOSTART)
            .properties(
                mapOf(
                    "campaign.name" to "my-campaign",
                    "campaign.configuration.my-scenario.http.targetUrl" to "http://localhost",
                    "campaign.configuration.my-scenario.minions" to "12",
                    "campaign.configuration.other-scenario.minions" to "13",
                )
            )
            .start().use { context ->
                val configuration = context.getBean(AutostartCampaignConfiguration::class.java)

                assertThat(configuration.configurationOf("my-scenario"))
                    .isEqualTo(mapOf("http.targetUrl" to "http://localhost", "minions" to "12"))
                assertThat(configuration.configurationOf("other-scenario")).isEqualTo(mapOf("minions" to "13"))
                assertThat(configuration.configurationOf("unknown-scenario")).isEqualTo(emptyMap())
            }
    }
}
