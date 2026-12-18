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

package io.qalipsis.core.factory.orchestration

import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import io.mockk.every
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.runtime.Scenario
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.Test

internal class ScenarioRegistryImplTest {

    private val registry = ScenarioRegistryImpl(false)

    @Test
    fun `given a registered scenario when adding a new version then it replaces the scenario and all its DAGs`() {
        // given
        registry.add(scenario("my-scenario", "dag-1", "dag-2"))
        val newVersion = scenario("my-scenario", "dag-1", "dag-3")

        // when
        registry.add(newVersion)

        // then
        assertThat(registry["my-scenario"]).isSameInstanceAs(newVersion)
        assertThat(registry["my-scenario", "dag-1"]).isSameInstanceAs(newVersion.dags.first())
        assertThat(registry["my-scenario", "dag-2"]).isNull()
        assertThat(registry["my-scenario", "dag-3"]).isSameInstanceAs(newVersion.dags.last())
    }

    @Test
    fun `given registered scenarios when removing one then it and its DAGs are no longer available`() {
        // given
        val removed = scenario("removed", "dag-1")
        val kept = scenario("kept", "dag-1")
        registry.add(removed)
        registry.add(kept)

        // when
        val result = registry.remove("removed")

        // then
        assertThat(result).isSameInstanceAs(removed)
        assertThat("removed" in registry).isFalse()
        assertThat(registry["removed", "dag-1"]).isNull()
        assertThat(registry.all()).containsOnly(kept)
        assertThat(registry.remove("removed")).isNull()
    }

    private fun scenario(name: String, vararg dagNames: String): Scenario {
        val dags = dagNames.map { dagName -> relaxedMockk<DirectedAcyclicGraph> { every { this@relaxedMockk.name } returns dagName } }
        return relaxedMockk {
            every { this@relaxedMockk.name } returns name
            every { this@relaxedMockk.dags } returns dags
        }
    }
}
