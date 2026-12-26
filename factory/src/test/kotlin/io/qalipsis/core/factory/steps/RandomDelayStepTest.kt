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

package io.qalipsis.core.factory.steps

import assertk.assertThat
import assertk.assertions.isBetween
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import io.qalipsis.test.steps.StepTestHelper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
internal class RandomDelayStepTest {

    @Test
    fun `given bounds when executing then the input is forwarded after a delay between the bounds`() = runTest {
        val step = RandomDelayStep<Int>("", Duration.ofMillis(10), Duration.ofMillis(20))
        val observedDelays = mutableSetOf<Long>()

        repeat(ITERATIONS) {
            val ctx = StepTestHelper.createStepContext<Int, Int>(it)
            val start = currentTime

            step.execute(ctx)

            val elapsed = currentTime - start
            assertThat(elapsed).isBetween(10, 20)
            observedDelays += elapsed
            assertThat(ctx.consumeOutputValue()).isEqualTo(it)
            assertThat((ctx.output as Channel).isClosedForReceive).isFalse()
        }
        // Both bounds are inclusive.
        assertThat(observedDelays).isEqualTo((10L..20L).toSet())
    }

    @Test
    fun `given equal bounds when executing then the delay is exactly the bound`() = runTest {
        val step = RandomDelayStep<Int>("", Duration.ofMillis(15), Duration.ofMillis(15))
        val ctx = StepTestHelper.createStepContext<Int, Int>(123)

        step.execute(ctx)

        assertThat(currentTime).isEqualTo(15)
        assertThat(ctx.consumeOutputValue()).isEqualTo(123)
    }

    private companion object {
        const val ITERATIONS = 1000
    }
}
