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


package io.qalipsis.core.factory.meters.inmemory.valued

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.mockk.impl.annotations.RelaxedMockK
import io.qalipsis.api.meters.Meter
import io.qalipsis.api.meters.MeterSnapshot
import io.qalipsis.api.meters.MeterType
import io.qalipsis.core.reporter.MeterReporter
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Instant

@WithMockk
internal class InMemoryCumulativeRateTest {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @RelaxedMockK
    private lateinit var meterReporter: MeterReporter

    private lateinit var rate: InMemoryCumulativeRate

    @BeforeEach
    internal fun setUp() {
        rate = InMemoryCumulativeRate(Meter.Id("my-rate", MeterType.RATE, mapOf("foo" to "bar")), meterReporter)
    }

    @Test
    internal fun `given no update when reading the current value then it is zero`() {
        assertThat(rate.current()).isEqualTo(0.0)
    }

    @Test
    internal fun `given increments and decrements when reading the current value then it is the ratio`() {
        // when
        rate.incrementTotal(12.0)
        rate.decrementTotal(2.0)
        rate.incrementBenchmark(7.0)
        rate.decrementBenchmark(3.0)

        // then
        assertThat(rate.current()).isEqualTo(0.4)
    }

    @Test
    internal fun `given updates in several periods when reading the current value then it is the ratio over the campaign`() =
        testDispatcherProvider.runTest {
            // when
            // There are more periods than buckets, to verify that the values are kept once the buckets are reused.
            repeat(5) {
                rate.incrementTotal(10.0)
                rate.incrementBenchmark(2.0)
                rate.snapshot(Instant.EPOCH)
            }
            rate.incrementTotal(50.0)
            rate.incrementBenchmark(40.0)

            // then
            assertThat(rate.current()).isEqualTo(0.5)
        }

    @Test
    internal fun `given a benchmark and its total in different periods when reading the current value then both are counted once`() =
        testDispatcherProvider.runTest {
            // when
            rate.incrementBenchmark(1.0)
            rate.snapshot(Instant.EPOCH)
            rate.incrementTotal(2.0)
            repeat(4) { rate.snapshot(Instant.EPOCH) }

            // then
            assertThat(rate.current()).isEqualTo(0.5)
        }

    @Test
    internal fun `given several periods when generating the snapshots then they contain the ratio of the period only`() =
        testDispatcherProvider.runTest {
            // given
            rate.incrementTotal(10.0)
            rate.incrementBenchmark(9.0)
            rate.snapshot(Instant.EPOCH)
            rate.incrementTotal(10.0)
            rate.incrementBenchmark(1.0)

            // when
            val snapshots = rate.snapshot(Instant.EPOCH)

            // then
            assertThat(snapshots.valuesByScope()).isEqualTo(mapOf("period" to listOf(0.1)))
        }

    @Test
    internal fun `given several periods when summarizing then the value is the ratio over the campaign`() =
        testDispatcherProvider.runTest {
            // given
            rate.incrementTotal(10.0)
            rate.incrementBenchmark(10.0)
            rate.snapshot(Instant.EPOCH)
            rate.incrementTotal(10.0)
            rate.incrementBenchmark(5.0)

            // when
            val summary = rate.summarize(Instant.EPOCH)

            // then
            assertThat(summary.valuesByScope()).isEqualTo(mapOf("campaign" to listOf(0.75)))
        }

    /**
     * Keeps only what differs between the snapshots: their scope and their values.
     */
    private fun Collection<MeterSnapshot>.valuesByScope(): Map<String?, List<Double>> =
        associate { snapshot -> snapshot.meterId.tags["scope"] to snapshot.measurements.map { it.value } }
}
