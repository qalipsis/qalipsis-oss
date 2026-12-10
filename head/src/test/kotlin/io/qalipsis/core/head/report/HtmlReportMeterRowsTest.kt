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

package io.qalipsis.core.head.report

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import io.qalipsis.api.report.TimeSeriesMeter
import io.qalipsis.core.head.report.HtmlReportMeterRows.GroupStart
import org.junit.jupiter.api.Test
import java.time.Instant

internal class HtmlReportMeterRowsTest {

    private val now = Instant.parse("2026-12-10T10:00:00Z")

    @Test
    internal fun `given no meter when converting then there is no row`() {
        assertThat(HtmlReportMeterRows.of(null)).isEmpty()
    }

    @Test
    internal fun `given several snapshots of a meter when converting then only the latest one is displayed`() {
        // given
        val oldest = meter("step-execution", 10, now)
        val latest = meter("step-execution", 30, now.plusSeconds(5))

        // when
        val rows = HtmlReportMeterRows.of(listOf(latest, oldest))

        // then
        assertThat(rows.map { it.meter }).containsExactly(latest)
    }

    @Test
    internal fun `given meters of a same name with different tags when converting then the name is only displayed on the first group`() {
        // given
        val completed = meter("step-execution", 3000, tags = mapOf("status" to "completed", "step" to "a"))
        val other = meter("other", 1)
        val failed = meter("step-execution", 0, tags = mapOf("status" to "failed", "step" to "a"))

        // when
        val rows = HtmlReportMeterRows.of(listOf(completed, other, failed))

        // then the groups of the same name follow each other in order of first appearance, the excluded tags hidden.
        assertThat(rows.map { Triple(it.name, it.tags, it.groupStart) }).containsExactly(
            Triple("step-execution", listOf("status" to "completed"), GroupStart.NAME),
            Triple(null, listOf("status" to "failed"), GroupStart.TAGS),
            Triple("other", emptyList<Pair<String, String>>(), GroupStart.NAME),
        )
    }

    @Test
    internal fun `given a meter in several zones when converting then the total comes first and the zones follow in order`() {
        // given
        val inUs = meter("requests", 2, tags = mapOf("zone" to "us"))
        val total = meter("requests", 5)
        val inEu = meter("requests", 3, tags = mapOf("zone" to "eu"))

        // when
        val rows = HtmlReportMeterRows.of(listOf(inUs, total, inEu))

        // then
        assertThat(rows.map { Triple(it.meter, it.zone, it.groupStart) }).containsExactly(
            Triple(total, null, GroupStart.NAME),
            Triple(inEu, "eu", GroupStart.NONE),
            Triple(inUs, "us", GroupStart.NONE),
        )
        assertThat(rows.map { it.name }).containsExactly("requests", null, null)
    }

    @Test
    internal fun `given a meter in a single zone when converting then the total repeating it is not displayed`() {
        // given
        val total = meter("requests", 5)
        val inEu = meter("requests", 5, tags = mapOf("zone" to "eu"))

        // when
        val rows = HtmlReportMeterRows.of(listOf(total, inEu))

        // then
        assertThat(rows.map { Triple(it.meter, it.name, it.zone) }).containsExactly(Triple(inEu, "requests", "eu"))
    }

    private fun meter(name: String, count: Long, timestamp: Instant = now, tags: Map<String, String> = emptyMap()) =
        TimeSeriesMeter(name = name, timestamp = timestamp, type = "timer", tags = tags, count = count)
}
