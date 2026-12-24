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

package io.qalipsis.core.head.report

import io.qalipsis.api.query.QueryDescription
import io.qalipsis.api.report.DataField
import io.qalipsis.api.report.EventMetadataProvider
import io.qalipsis.api.report.MeterMetadataProvider
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import jakarta.annotation.Nullable
import jakarta.inject.Singleton
import java.time.Duration
import java.time.Instant

/**
 * Default implementation of [DataProvider].
 *
 * @author Eric Jessé
 */
@Singleton
class DefaultDataProvider(
    @Nullable private val eventProvider: EventMetadataProvider?,
    @Nullable private val meterProvider: MeterMetadataProvider?,
    @Nullable private val campaignRepository: CampaignRepository?
) : DataProvider {

    override suspend fun searchNames(
        tenant: String,
        dataType: DataType,
        campaignKey: String?,
        filters: Collection<String>,
        size: Int
    ): Collection<String> {
        val campaign = campaignKey?.let { campaignRepository?.findByTenantAndKey(tenant, it) }
        return if (campaign != null) {
            // The search is restricted to the period of the campaign, so that the data of the other ones is not scanned.
            val start = campaign.creation - DATA_TIME_MARGIN
            val end = (campaign.end ?: Instant.now()) + DATA_TIME_MARGIN
            when (dataType) {
                DataType.EVENTS -> eventProvider?.searchNames(tenant, campaign.key, start, end, filters, size)
                DataType.METERS -> meterProvider?.searchNames(tenant, campaign.key, start, end, filters, size)
            }
        } else {
            when (dataType) {
                DataType.EVENTS -> eventProvider?.searchNames(tenant, campaignKey, filters, size)
                DataType.METERS -> meterProvider?.searchNames(tenant, campaignKey, filters, size)
            }
        }.orEmpty()
    }

    override suspend fun listFields(tenant: String, dataType: DataType, name: String?): Collection<DataField> {
        return when (dataType) {
            DataType.EVENTS -> eventProvider?.listFields(tenant, eventName = name)
            DataType.METERS -> meterProvider?.listFields(tenant, meterName = name)
        }.orEmpty()
    }

    override suspend fun searchTagsAndValues(
        tenant: String,
        dataType: DataType,
        name: String?,
        filters: Collection<String>,
        size: Int
    ): Map<String, Collection<String>> {
        return when (dataType) {
            DataType.EVENTS -> eventProvider?.searchTagsAndValues(tenant, name, filters, size)
            DataType.METERS -> meterProvider?.searchTagsAndValues(tenant, name, filters, size)
        }.orEmpty()
    }

    override suspend fun createQuery(tenant: String, dataType: DataType, query: QueryDescription): String {
        return when (dataType) {
            DataType.EVENTS -> eventProvider?.createQuery(tenant.takeUnless { it == Defaults.TENANT }, query)
            DataType.METERS -> meterProvider?.createQuery(tenant.takeUnless { it == Defaults.TENANT }, query)
        }.orEmpty()
    }

    private companion object {

        /**
         * Margin around the period of a campaign, for the data recorded with clocks slightly out of sync.
         */
        val DATA_TIME_MARGIN: Duration = Duration.ofMinutes(1)
    }
}
