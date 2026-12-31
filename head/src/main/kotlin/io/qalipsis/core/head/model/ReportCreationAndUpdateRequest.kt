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

package io.qalipsis.core.head.model

import io.micronaut.core.annotation.Introspected
import io.qalipsis.core.head.report.SharingMode
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/**
 * The optional properties are nullable because the JSON deserialization relies on the bean introspection, which
 * ignores the Kotlin default values and refuses missing non-nullable properties. A missing collection is empty.
 *
 * @author Joël Valère
 */
@Introspected
@Schema(
    name = "Request to create or update a report",
    title = "Details for the creation or the update of a new report into QALIPSIS"
)
data class ReportCreationAndUpdateRequest(

    @field:Schema(description = "Display name of the report, should be unique into a tenant", required = true)
    @field:NotBlank
    @field:Size(min = 1, max = 200)
    val displayName: String,

    @field:Schema(description = "Description of the report, e.g. to explain its purpose", required = false)
    val description: String? = null,

    /**
     * A missing value means [SharingMode.READONLY] for a creation and keeps the current sharing mode for an update.
     */
    @field:Schema(
        description = "Sharing mode with the other members of the tenant, READONLY by default for a new report, unchanged when missing in an update",
        required = false,
        defaultValue = "READONLY"
    )
    val sharingMode: SharingMode? = null,

    @field:Schema(
        description = "List of keys that represent campaigns to include in the report",
        required = false
    )
    val campaignKeys: Collection<String>? = null,

    @field:Schema(
        description = "List of keys that represent campaigns to include in the report",
        required = false
    )
    val campaignNamesPatterns: Collection<String>? = null,

    @field:Schema(
        description = "List of scenarios to include in the report",
        required = false
    )
    val scenarioNamesPatterns: Collection<String>? = null,

    @field:Schema(
        description = "List of data component to include in the report",
        required = false
    )
    val dataComponents: List<@Valid DataComponentCreationAndUpdateRequest>? = null,
)

