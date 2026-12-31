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

package io.qalipsis.core.head.jdbc

import assertk.all
import assertk.assertThat
import assertk.assertions.isDataClassEqualTo
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.prop
import io.qalipsis.core.head.jdbc.entity.ZoneEntity
import io.qalipsis.core.head.jdbc.repository.ZoneRepository
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Instant

internal class MicrosecondsTimestampsIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    private lateinit var zoneRepository: ZoneRepository

    @AfterEach
    fun clear() = testDispatcherProvider.run {
        zoneRepository.deleteAll()
    }

    @Test
    fun `given an entity with nanoseconds when saving and updating it then the saved entities equal the stored ones`() =
        testDispatcherProvider.run {
            // given
            val zone = ZoneEntity(creation = Instant.parse(NANOSECONDS_INSTANT), key = "EU", title = "Europe", description = null, imagePath = null)

            // when
            val saved = zoneRepository.save(zone)

            // then
            assertThat(saved).all {
                prop(ZoneEntity::creation).isEqualTo(Instant.parse(MICROSECONDS_INSTANT))
                prop(ZoneEntity::version).transform { it.nano % NANOS_PER_MICRO }.isEqualTo(0)
            }
            assertThat(zoneRepository.findById(saved.id)).isNotNull().isDataClassEqualTo(saved)

            // when
            val updated = zoneRepository.update(saved.copy(title = "Old continent", creation = Instant.parse(NANOSECONDS_INSTANT)))

            // then
            assertThat(updated.creation).isEqualTo(Instant.parse(MICROSECONDS_INSTANT))
            assertThat(zoneRepository.findById(saved.id)).isNotNull().isDataClassEqualTo(updated)
        }

    private companion object {
        const val NANOSECONDS_INSTANT = "2026-12-31T10:15:30.123456789Z"
        const val MICROSECONDS_INSTANT = "2026-12-31T10:15:30.123456Z"
        const val NANOS_PER_MICRO = 1000
    }
}
