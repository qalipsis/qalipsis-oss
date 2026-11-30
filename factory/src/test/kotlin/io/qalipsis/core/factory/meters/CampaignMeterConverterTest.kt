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

package io.qalipsis.core.factory.meters

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.fasterxml.jackson.databind.ObjectMapper
import io.qalipsis.api.meters.DistributionMeasurementMetric
import io.qalipsis.api.meters.Measurement
import io.qalipsis.api.meters.Meter
import io.qalipsis.api.meters.MeterSnapshot
import io.qalipsis.api.meters.MeterType
import io.qalipsis.api.meters.MeasurementMetric
import io.qalipsis.api.meters.Statistic
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

internal class CampaignMeterConverterTest {

    private val objectMapper = ObjectMapper()

    @ParameterizedTest
    @EnumSource(value = MeterType::class, names = ["TIMER", "DISTRIBUTION_SUMMARY", "THROUGHPUT"])
    internal fun `given percentiles without value when converting then only the finite values are kept`(type: MeterType) {
        // given
        val snapshot = snapshot(
            type,
            MeasurementMetric(2.0, Statistic.MEAN),
            MeasurementMetric(Double.NaN, Statistic.MAX),
            DistributionMeasurementMetric(12.5, Statistic.PERCENTILE, 50.0),
            DistributionMeasurementMetric(Double.NaN, Statistic.PERCENTILE, 99.0),
            DistributionMeasurementMetric(Double.POSITIVE_INFINITY, Statistic.PERCENTILE, 99.9),
        )

        // when
        val converted = CampaignMeterConverter.convert(snapshot, objectMapper)

        // then
        assertThat(converted.mean).isEqualTo(2.0)
        assertThat(converted.max).isEqualTo(0.0)
        assertThat(converted.other).isEqualTo("""{"percentile_50.0":"12.5"}""")
    }

    private fun snapshot(type: MeterType, vararg values: Measurement) = mockk<MeterSnapshot> {
        every { meterId } returns Meter.Id("my-meter", type, mapOf("campaign" to "my-campaign"))
        every { timestamp } returns Instant.EPOCH
        every { measurements } returns values.toList()
    }
}
