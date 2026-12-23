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

package io.qalipsis.core.head.jdbc.entity

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import io.mockk.mockk
import io.qalipsis.api.scenario.ScenarioSource
import org.junit.jupiter.api.Test
import java.time.Instant

internal class ScenarioEntityTest {

    @Test
    internal fun `given a scenario declared in a file without workflow when converting it then it is not verified`() {
        assertThat(scenario(ScenarioSource.FILE, dags = emptyList()).toModel().verified).isFalse()
    }

    @Test
    internal fun `given a scenario declared in a file with its workflow when converting it then it is verified`() {
        assertThat(scenario(ScenarioSource.FILE, dags = listOf(mockk(relaxed = true))).toModel().verified).isTrue()
    }

    @Test
    internal fun `given a scenario written as code when converting it then it is verified`() {
        assertThat(scenario(ScenarioSource.CODE, dags = emptyList()).toModel().verified).isTrue()
    }

    private fun scenario(source: ScenarioSource, dags: List<DirectedAcyclicGraphEntity>) = ScenarioEntity(
        factoryId = 1,
        scenarioName = "my-scenario",
        scenarioVersion = "1",
        builtAt = Instant.EPOCH,
        defaultMinionsCount = 1,
        dags = dags,
        source = source
    )
}
