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

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import assertk.assertions.prop
import assertk.assertions.single
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.campaigns.ScenarioParameterSummary
import io.qalipsis.core.campaigns.ScenarioSummary
import org.junit.jupiter.api.Test

internal class DescriptorOutlinesTest {

    @Test
    internal fun `given a scenario with configuration without default when reading the document then it is described as not buildable`() {
        val outlines = DescriptorOutlines.read(
            "uploaded.yaml", """
            qalipsis: 1
            scenario:
              name: shop
              description: Orders in the shop
              version: "1.2"
              minionsCount: 12
              configuration:
                target.url: { description: Tested URL }
                probe.pause: { type: duration, default: 1s }
            load: [pipe: ]
            """.trimIndent()
        )

        assertThat(outlines).single().all {
            prop(DescriptorOutline::isBuildableWithoutCampaign).isFalse()
            prop(DescriptorOutline::summary).all {
                prop(ScenarioSummary::name).isEqualTo("shop")
                prop(ScenarioSummary::description).isEqualTo("Orders in the shop")
                prop(ScenarioSummary::version).isEqualTo("1.2")
                prop(ScenarioSummary::minionsCount).isEqualTo(12)
                prop(ScenarioSummary::source).isEqualTo(ScenarioSource.FILE)
                prop(ScenarioSummary::directedAcyclicGraphs).isEmpty()
                prop(ScenarioSummary::verified).isFalse()
                prop(ScenarioSummary::parameters).containsExactly(
                    ScenarioParameterSummary("target.url", "string", required = true, description = "Tested URL"),
                    ScenarioParameterSummary("probe.pause", "duration", required = false, defaultValue = "1s")
                )
            }
        }
    }

    @Test
    internal fun `given a scenario with all its configuration having a default when reading the document then it is buildable`() {
        val outlines = DescriptorOutlines.read(
            "uploaded.yaml", "qalipsis: 1\nscenario: { name: shop, configuration: { target.url: https://qalipsis.io } }\nload: [pipe: ]\n"
        )

        assertThat(outlines).single().all {
            prop(DescriptorOutline::isBuildableWithoutCampaign).isTrue()
            prop(DescriptorOutline::summary).prop(ScenarioSummary::minionsCount).isEqualTo(1)
        }
    }
}
