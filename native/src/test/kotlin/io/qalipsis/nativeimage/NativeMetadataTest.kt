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

package io.qalipsis.nativeimage

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isNotEmpty
import io.qalipsis.runtime.nativeimage.NativeMetadata
import org.junit.jupiter.api.Test

/**
 * Verifies that the classes read or written as JSON, or displayed by the templates of the reports, are registered for
 * the reflection in the native executables: a missing one only fails when it is used.
 */
internal class NativeMetadataTest {

    @Test
    internal fun `given the serialized models when reading the native metadata then they are all registered`() {
        // given
        val models = NativeMetadata.introspectedTypes(*SERIALIZED_PACKAGES)

        // when
        val registeredTypes = NativeMetadata.registeredTypes(*MODULES)

        // then
        assertThat(models).isNotEmpty()
        assertThat(models.filterNot { it in registeredTypes }).isEmpty()
    }

    private companion object {

        val MODULES = arrayOf(
            "io.qalipsis/qalipsis-head",
            "io.qalipsis/qalipsis-shared",
            "io.qalipsis/qalipsis-cluster",
            "io.qalipsis/qalipsis-api-common"
        )

        val SERIALIZED_PACKAGES = arrayOf(
            "io.qalipsis.core.head.model",
            "io.qalipsis.core.head.campaign.scheduler",
            "io.qalipsis.core.head.report",
            "io.qalipsis.core.campaigns",
            "io.qalipsis.core.executionprofile",
            "io.qalipsis.cluster",
            "io.qalipsis.api.query",
            "io.qalipsis.api.report"
        )
    }
}
