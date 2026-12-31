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

package io.qalipsis.core.head.jdbc.entity

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.data.annotation.TypeDef
import io.micronaut.data.annotation.Version
import io.micronaut.data.model.DataType
import io.micronaut.data.model.naming.NamingStrategies
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.head.model.CampaignConfiguration
import java.time.Instant
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/**
 * Details of a campaign.
 *
 * @property id internal database ID
 * @property version version of the entity
 * @property tenantId internal database ID of the tenant owning the campaign
 * @property key unique public identifier of the campaign in the tenant, generated
 * @property name display name of the campaign
 * @property speedFactor speed factor to apply on the execution profile, each strategy will apply it differently depending on its own implementation
 * @property scheduledMinions the number of minions planned to be executed over all the scenarios of the campaign
 * @property softTimeout specifies the soft timeout value that the campaign should automatically be softly aborted (just shutdown everything)
 * @property hardTimeout specifies the hard timeout value that the campaign should automatically be hardly aborted (generating a failure).
 * @property start when the campaign was started
 * @property end when the campaign was completed, successfully or not
 * @property result overall execution status of the campaign
 * @property configurer internal database ID of the user that started the campaign
 * @property configuration the actual configuration of the campaign as original received at creation time
 * @property zones the zones of the factories where the campaign actually ran
 *
 * @author Eric Jessé
 */
@MappedEntity("campaign", namingStrategy = NamingStrategies.UnderScoreSeparatedLowerCase::class)
data class CampaignEntity(
    @field:Id
    @field:GeneratedValue(GeneratedValue.Type.SEQUENCE)
    override val id: Long,
    @field:Version
    val version: Instant,
    val tenantId: Long,
    val creation: Instant = Instant.now(),
    @field:NotBlank
    @field:Size(min = 5, max = 80)
    val key: String,
    @field:Size(max = 300)
    val name: String,
    @field:Size(max = 300)
    val speedFactor: Double,
    val scheduledMinions: Int,
    val softTimeout: Instant? = null,
    val hardTimeout: Instant? = null,
    val start: Instant?,
    val end: Instant?,
    val result: ExecutionStatus?,
    val failureReason: String? = null,
    val configurer: Long,
    val aborter: Long? = null,
    @field:TypeDef(type = DataType.JSON)
    val configuration: CampaignConfiguration? = null,
    @field:TypeDef(type = DataType.JSON)
    val zones: Set<String> = emptySet()
) : Entity {

    constructor(
        tenantId: Long = -1,
        creation: Instant = Instant.now(),
        key: String,
        name: String,
        speedFactor: Double = 1.0,
        scheduledMinions: Int,
        softTimeout: Instant? = null,
        hardTimeout: Instant? = null,
        start: Instant? = null,
        end: Instant? = null,
        result: ExecutionStatus? = null,
        failureReason: String? = null,
        configurer: Long,
        aborter: Long? = null,
        configuration: CampaignConfiguration? = null,
        zones: Set<String> = emptySet()
    ) : this(
        id = -1,
        creation = creation,
        version = Instant.EPOCH,
        tenantId = tenantId,
        key = key,
        name = name,
        speedFactor = speedFactor,
        scheduledMinions = scheduledMinions,
        softTimeout = softTimeout,
        hardTimeout = hardTimeout,
        start = start,
        end = end,
        result = result,
        failureReason = failureReason,
        configurer = configurer,
        aborter = aborter,
        configuration = configuration,
        zones = zones
    )
}