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

/**
 * Path to a value in a tree of objects, maps and lists, of which any part may be missing.
 *
 * Syntax, with an optional `$` at the start:
 * - `order.id` or `order['id']`: field of an object or key of a map, the quotes allowing any character in the name;
 * - `items[0]`: item of a list, `items[-1]` being the last one;
 * - `items[*].id`: the identifiers of all the items, as a list; `*` also applies to the values of a map.
 *
 * This is the part of JSONPath which addresses values. The filters and the search at any depth (`..`) are not supported:
 * use the functions `filter` and `map` of the expressions.
 */
internal class ValuePath private constructor(private val segments: List<Segment>) {

    /**
     * Returns the value, or `null` when a part of the path is missing.
     *
     * Each segment is applied to all the values found by the previous one: there is at most one value until a `*` is met,
     * from which the result is a list, even when it contains a single value or none.
     */
    fun read(root: Any?): Any? {
        var values = listOf(root)
        var isMultiple = false
        for (segment in segments) {
            isMultiple = isMultiple || segment is Segment.All
            values = values.flatMap { if (it == null) emptyList() else segment.read(it) }
        }
        return if (isMultiple) values else values.firstOrNull()
    }

    private sealed class Segment {

        /**
         * Returns the matching values: none when the segment is missing in [value].
         */
        abstract fun read(value: Any): List<Any?>

        class Field(private val name: String) : Segment() {
            override fun read(value: Any): List<Any?> = when (value) {
                is ObjectValue -> value.find(name).map { listOf(it) }.orElse(emptyList())
                is Map<*, *> -> listOfNotNull(value[name])
                else -> emptyList()
            }.map(::adapted)
        }

        class Index(private val index: Int) : Segment() {
            override fun read(value: Any): List<Any?> = (value as? List<*>)?.let { list ->
                val position = if (index < 0) list.size + index else index
                if (position in list.indices) listOf(adapted(list[position])) else emptyList()
            }.orEmpty()
        }

        object All : Segment() {
            override fun read(value: Any): List<Any?> = when (value) {
                is List<*> -> value.map(::adapted)
                is Map<*, *> -> value.values.map(::adapted)
                is ObjectValue -> value.names.map { name -> adapted(value.find(name).orElse(null)) }
                else -> emptyList()
            }
        }
    }

    companion object {

        // One alternative by kind of segment: .name, .*, [0], [*], ['name'] and ["name"].
        private val SEGMENT = Regex("""\.?([^.\[\]'"*\s][^.\[\]]*)|\.?(\*)|\[(-?\d+)]|\[(\*)]|\['([^']*)']|\["([^"]*)"]""")

        private val paths = BoundedCache(supplier = ::parse)

        fun of(path: String): ValuePath = paths[path]

        /**
         * Cuts the path into its segments, each one having to start exactly where the previous one ends: any character
         * not recognized is an error with its position, instead of being skipped.
         */
        private fun parse(path: String): ValuePath {
            val segments = mutableListOf<Segment>()
            var position = if (path.startsWith("$")) 1 else 0
            while (position < path.length) {
                val match = SEGMENT.find(path, position)?.takeIf { it.range.first == position }
                    ?: throw IllegalArgumentException("The path '$path' is not valid at the character ${position + 1}")
                segments += match.groups.let { groups ->
                    when {
                        groups[3] != null -> Segment.Index(groups[3]!!.value.toInt())
                        groups[2] != null || groups[4] != null -> Segment.All
                        else -> Segment.Field((groups[1] ?: groups[5] ?: groups[6])!!.value)
                    }
                }
                position = match.range.last + 1
            }
            return ValuePath(segments)
        }
    }
}
