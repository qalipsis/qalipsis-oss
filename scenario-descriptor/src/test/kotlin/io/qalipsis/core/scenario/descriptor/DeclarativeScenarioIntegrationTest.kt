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

package io.qalipsis.core.scenario.descriptor

import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.isEqualTo
import io.qalipsis.runtime.test.QalipsisTestRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * Executes the scenarios of the folder `src/test/resources/scenarios`.
 */
internal class DeclarativeScenarioIntegrationTest {

    @BeforeEach
    internal fun setUp() {
        TestCaptureBinder.captured.clear()
    }

    @Test
    @Timeout(60)
    internal fun `should execute a scenario in YAML`() {
        val exitCode = QalipsisTestRunner.withScenarios("declarative-yaml").execute()

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured.groupingBy { it }.eachCount().toList())
            .containsOnly("split:A" to 4, "stage:A" to 8, "end:A" to 8)
    }

    @Test
    @Timeout(60)
    internal fun `should execute a scenario in JSON`() {
        val exitCode = QalipsisTestRunner.withScenarios("declarative-json").execute()

        assertThat(exitCode).isEqualTo(0)
        assertThat(TestCaptureBinder.captured).containsOnly("json:B")
    }

    @Test
    @Timeout(60)
    internal fun `should fail when the scenario is not valid`() {
        assertThat(QalipsisTestRunner.withScenarios("declarative-invalid").execute()).isEqualTo(103)
    }
}
