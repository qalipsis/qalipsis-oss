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
package io.qalipsis.core.scenario.descriptor

import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.lang.concurrentList
import io.qalipsis.api.report.CampaignReport
import io.qalipsis.api.report.CampaignReportPublisher
import jakarta.inject.Singleton

/**
 * Keeps the reports of the executed campaigns, to show why a campaign failed when a test does not expect it.
 */
@Singleton
internal class TestCampaignReportCapture : CampaignReportPublisher {

    override suspend fun publish(tenant: String, campaignKey: CampaignKey, report: CampaignReport) {
        reports += report
    }

    companion object {
        val reports = concurrentList<CampaignReport>()
    }
}
