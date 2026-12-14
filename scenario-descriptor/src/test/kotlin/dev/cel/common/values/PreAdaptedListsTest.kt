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

package dev.cel.common.values

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isZero
import io.qalipsis.core.scenario.descriptor.expression.ReadCountingList
import org.junit.jupiter.api.Test

/**
 * Contract expected from the class `CelPreAdaptedList`, which is internal to CEL and may change in any version.
 * When a test fails after an upgrade of CEL, look for another way to avoid the conversion of the entire lists.
 */
internal class PreAdaptedListsTest {

    @Test
    internal fun `should not read the items when marking a list`() {
        val source = ReadCountingList(100)

        val list = preAdapted(source)

        assertThat(list.size).isEqualTo(100)
        assertThat(source.reads).isZero()
    }

    @Test
    internal fun `should read only the requested item of the source`() {
        val source = ReadCountingList(100)

        assertThat(preAdapted(source)[42]).isEqualTo(42L)
        assertThat(source.reads).isEqualTo(1)
    }

    @Test
    internal fun `should be left as is by the default converter of CEL`() {
        val source = ReadCountingList(100)
        val list = preAdapted(source)

        assertThat(CelValueConverter.getDefaultInstance().toRuntimeValue(list)).isSameInstanceAs(list)
        assertThat(source.reads).isZero()
    }

    @Test
    internal fun `should use a single type for all the marked lists`() {
        // The type is used to recognize the lists that are already marked.
        assertThat(preAdapted(ReadCountingList(100))::class).isEqualTo(preAdapted(emptyList())::class)
    }
}
