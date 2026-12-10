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

import io.qalipsis.api.report.TimeSeriesMeter

/**
 * Organizes the meters displayed in the HTML report the same way as the web application: only the latest snapshot
 * of each meter is kept, the meters are grouped by name and displayed tags, the zone excepted, and the meters of a
 * group are ordered by zone.
 *
 * The groups of a same name follow each other, in order of first appearance, and only the first one displays the
 * name.
 *
 * @author Eric Jessé
 */
object HtmlReportMeterRows {

    /**
     * Tag of the zone where a meter was recorded, absent when the campaign runs without zone.
     */
    const val ZONE_TAG_KEY = "zone"

    /**
     * Tags whose values are not displayed.
     */
    private val EXCLUDED_TAG_KEYS = setOf("scope", "step", "dag", "previous-step")

    /**
     * Converts the [meters] into the rows to display.
     */
    fun of(meters: Collection<TimeSeriesMeter>?): List<MeterRow> {
        val displayedMeters = latestSnapshots(meters.orEmpty())
        val nameOrder = displayedMeters.map { it.name }.distinct()
        val groups = displayedMeters
            .groupBy { identity(it, ignoredTagKey = ZONE_TAG_KEY) }.values
            .flatMap(::withoutSingleZoneTotal)
            .groupBy(::displayedKey).values
            .map { group -> group.sortedWith(ZONE_COMPARATOR) }
            .sortedBy { group -> nameOrder.indexOf(group.first().name) }

        return groups.flatMapIndexed { index, group ->
            val showName = index == 0 || groups[index - 1].first().name != group.first().name
            group.mapIndexed { indexInGroup, meter -> toRow(meter, showName, indexInGroup == 0) }
        }
    }

    private fun toRow(meter: TimeSeriesMeter, showName: Boolean, firstOfGroup: Boolean) = MeterRow(
        meter = meter,
        name = meter.name.takeIf { showName && firstOfGroup },
        tags = if (firstOfGroup) displayedTags(meter) else emptyList(),
        zone = zoneOf(meter),
        groupStart = when {
            !firstOfGroup -> GroupStart.NONE
            showName -> GroupStart.NAME
            else -> GroupStart.TAGS
        }
    )

    /**
     * Only the latest snapshot of each distinct meter identity, in order of first appearance: the meters are
     * returned once per factory and per publication.
     */
    private fun latestSnapshots(meters: Collection<TimeSeriesMeter>): List<TimeSeriesMeter> {
        val latestByIdentity = linkedMapOf<String, TimeSeriesMeter>()
        meters.forEach { meter ->
            val key = identity(meter)
            val alreadyKept = latestByIdentity[key]
            if (alreadyKept == null || meter.timestamp >= alreadyKept.timestamp) {
                latestByIdentity[key] = meter
            }
        }
        return latestByIdentity.values.toList()
    }

    /**
     * The meter without zone sums up the meters of all the zones: when there is only one zone, it repeats the meter
     * of that zone and is not kept.
     */
    private fun withoutSingleZoneTotal(meters: List<TimeSeriesMeter>): List<TimeSeriesMeter> =
        meters.filter { zoneOf(it) != null }.takeIf { it.size == 1 } ?: meters

    private fun identity(meter: TimeSeriesMeter, ignoredTagKey: String? = null): String =
        meter.name + "|" + meter.tags.orEmpty().filterKeys { it != ignoredTagKey }.toSortedMap().entries.joinToString(",")

    private fun displayedKey(meter: TimeSeriesMeter): String =
        meter.name + "|" + displayedTags(meter).sortedBy { it.first }.joinToString(",") { "${it.first}=${it.second}" }

    private fun displayedTags(meter: TimeSeriesMeter): List<Pair<String, String>> =
        meter.tags.orEmpty().filterKeys { it != ZONE_TAG_KEY && it !in EXCLUDED_TAG_KEYS }.toList()

    private fun zoneOf(meter: TimeSeriesMeter): String? = meter.tags?.get(ZONE_TAG_KEY)

    /**
     * Orders the meters without zone first, then by zone in alphabetical order.
     */
    private val ZONE_COMPARATOR = compareBy<TimeSeriesMeter, String?>(nullsFirst()) { zoneOf(it) }

    /**
     * Row of a meter in a table of the HTML report.
     *
     * @property name name of the meter, only set on the first row of the first group of a name
     * @property tags displayed tags, only set on the first row of a group
     * @property zone zone of the meter, if any
     * @property groupStart how the row separates from the previous group, when it starts a group
     */
    data class MeterRow(
        val meter: TimeSeriesMeter,
        val name: String?,
        val tags: List<Pair<String, String>>,
        val zone: String?,
        val groupStart: GroupStart,
    )

    enum class GroupStart {
        /** The row continues the group of the previous row. */
        NONE,

        /** The row starts the first group of a new meter name. */
        NAME,

        /** The row starts another group of the same meter name, with different tags. */
        TAGS
    }
}
