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

import java.util.UUID
import java.util.concurrent.ThreadLocalRandom

/**
 * Functions returning a different value at each call, which are only accepted where the expressions are evaluated at runtime.
 *
 * | Function                                             | Example                  | Result                                     |
 * |------------------------------------------------------|--------------------------|--------------------------------------------|
 * | `uuid()`                                             | `uuid()`                 | a random UUID as a text                    |
 * | `random(min, max)`                                   | `random(1, 6)`           | an integer, `min` and `max` being included |
 * | `randomDouble()`                                     | `randomDouble() < 0.1`   | a number from 0 included to 1 excluded     |
 * | `randomString(length)`, `randomString(length, chars)`| `randomString(8, "abc")` | a text, made of letters and digits         |
 * | `pick(list)`                                         | `pick(["a", "b"])`       | an item, or null when the list is empty    |
 */
internal val randomFunctions: List<LibraryFunction> = listOf(
    LibraryFunction("uuid", 0..0, volatile = true) { UUID.randomUUID().toString() },
    LibraryFunction("random", 2..2, volatile = true) { arguments ->
        val (min, max) = arguments.long(0) to arguments.long(1)
        require(min <= max) { "The minimum $min is greater than the maximum $max" }
        ThreadLocalRandom.current().nextLong(min, Math.addExact(max, 1L))
    },
    LibraryFunction("randomDouble", 0..0, volatile = true) { ThreadLocalRandom.current().nextDouble() },
    LibraryFunction("randomString", 1..2, volatile = true) { arguments ->
        verifySize(arguments.long(0))
        val characters = arguments[1]?.let(::text) ?: ALPHANUMERIC
        val random = ThreadLocalRandom.current()
        String(CharArray(arguments.int(0)) { characters[random.nextInt(characters.length)] })
    },
    LibraryFunction("pick", 1..1, volatile = true) { arguments ->
        (arguments[0] as? List<*> ?: throw IllegalArgumentException("A list is expected, but was ${typeOf(arguments[0])}"))
            .let { if (it.isEmpty()) null else it[ThreadLocalRandom.current().nextInt(it.size)] }
    }
)

private val ALPHANUMERIC = (('a'..'z') + ('A'..'Z') + ('0'..'9')).joinToString("")
