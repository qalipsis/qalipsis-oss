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

package io.qalipsis.core.scenario.descriptor.expression.cel

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/**
 * | Function                             | Example                                          | Result                             |
 * |--------------------------------------|--------------------------------------------------|------------------------------------|
 * | `now()`, `nowMillis()`               | `nowMillis() - input.sentAt`                     | the current instant, or its epoch  |
 * | `toMillis(x)`                        | `toMillis("1.5s")`, `toMillis(now())`            | `1500`, the epoch of an instant    |
 * | `formatDate(instant, pattern, zone)` | `formatDate(now(), "yyyy-MM-dd", "Europe/Paris")`| a text, in UTC without zone        |
 * | `parseDate(text, pattern, zone)`     | `parseDate("31/12/2026", "dd/MM/yyyy")`          | an instant, in UTC without zone    |
 * | `plus(instant, duration)`            | `plus(now(), "5m")`                              | the instant in five minutes        |
 * | `minus(instant, duration)`           | `minus(input.createdAt, "1h")`                   | the instant one hour before        |
 *
 * The arguments are converted as by `toInstant` and `toDuration`, see [instant] and [duration].
 * The patterns are the ones of [DateTimeFormatter], the names of the days and months being in English.
 */
internal val timeFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("now", 0..0, volatile = true) { Instant.now() },
    LibraryFunction("nowMillis", 0..0, volatile = true) { System.currentTimeMillis() },
    LibraryFunction("toMillis", 1..1) { arguments ->
        arguments[0]!!.let { if (it is Instant) it.toEpochMilli() else duration(it).toMillis() }
    },
    LibraryFunction("formatDate", 2..3) { arguments ->
        formatters[arguments.text(1)].withZone(zone(arguments[2])).format(instant(arguments[0]!!))
    },
    LibraryFunction("parseDate", 2..3) { arguments ->
        parse(arguments.text(0), formatters[arguments.text(1)], zone(arguments[2]))
    },
    LibraryFunction("plus", 2..2) { instant(it[0]!!).plus(duration(it[1]!!)) },
    LibraryFunction("minus", 2..2) { instant(it[0]!!).minus(duration(it[1]!!)) }
)

private val formatters = BoundedCache { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

private val SIMPLE_DURATION = Regex("""(-?\d+(?:\.\d+)?)\s*(ms|s|m|h|d)""")

private val NANOS_PER_UNIT = mapOf(
    "ms" to Duration.ofMillis(1), "s" to Duration.ofSeconds(1), "m" to Duration.ofMinutes(1),
    "h" to Duration.ofHours(1), "d" to Duration.ofDays(1)
).mapValues { (_, duration) -> duration.toNanos().toBigDecimal() }

/**
 * Returns the time zone from its identifier, such as `Europe/Paris` or `+02:00`, or UTC when there is none.
 */
private fun zone(value: Any?): ZoneId = value?.let { ZoneId.of(text(it)) } ?: ZoneOffset.UTC

/**
 * Converts into a duration: a number of milliseconds, a number with a unit among `ms`, `s`, `m`, `h` and `d` such as `1.5s`,
 * or an ISO-8601 duration such as `PT1M30S`.
 */
internal fun duration(value: Any): Duration = when (value) {
    is Duration -> value
    is Number -> Duration.ofMillis(toLong(value))
    else -> text(value).trim().let { text ->
        SIMPLE_DURATION.matchEntire(text)?.destructured?.let { (amount, unit) ->
            Duration.ofNanos((amount.toBigDecimal() * NANOS_PER_UNIT.getValue(unit)).toLong())
        } ?: Duration.parse(text)
    }
}

/**
 * Converts into an instant: a number of milliseconds since the epoch, an ISO-8601 text such as `2026-01-31T10:15:30Z`,
 * `2026-01-31T10:15:30+01:00` or `2026-01-31`, or any date of Java. Without time zone, the date is in UTC.
 */
internal fun instant(value: Any): Instant = when (value) {
    is Instant -> value
    is Number -> Instant.ofEpochMilli(toLong(value))
    is Date -> Instant.ofEpochMilli(value.time)
    is OffsetDateTime -> value.toInstant()
    is ZonedDateTime -> value.toInstant()
    is LocalDateTime -> value.toInstant(ZoneOffset.UTC)
    is LocalDate -> value.atStartOfDay(ZoneOffset.UTC).toInstant()
    else -> text(value).trim().let { text ->
        parse(text, if ('T' in text) DateTimeFormatter.ISO_DATE_TIME else DateTimeFormatter.ISO_DATE, ZoneOffset.UTC)
    }
}

/**
 * Parses a date, which starts the day when it has no time and is in [zone] when it does not have its own one.
 */
private fun parse(text: String, formatter: DateTimeFormatter, zone: ZoneId): Instant = formatter.parseBest(
    text, ZonedDateTime::from, LocalDateTime::from, LocalDate::from
).let {
    when (it) {
        is ZonedDateTime -> it.toInstant()
        is LocalDateTime -> it.atZone(zone).toInstant()
        else -> (it as LocalDate).atStartOfDay(zone).toInstant()
    }
}
