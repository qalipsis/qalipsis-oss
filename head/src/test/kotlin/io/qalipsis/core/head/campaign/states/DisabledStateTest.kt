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

package io.qalipsis.core.head.campaign.states

import assertk.all
import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.hasSize
import assertk.assertions.isTrue
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.qalipsis.api.report.CampaignReport
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.directives.CompleteCampaignDirective
import io.qalipsis.test.mockk.coVerifyNever
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

internal class DisabledStateTest : AbstractStateTest() {

    @Test
    internal fun `should be a completion state`() {
        assertThat(DisabledState(campaign).isCompleted).isTrue()
    }

    @Test
    internal fun `should return CompleteCampaignDirective with success on init and publish with all publishers despite error`() =
        testDispatcherProvider.runTest {
            // when
            val report = relaxedMockk<CampaignReport> { every { status } returns ExecutionStatus.FAILED }
            coEvery { campaignReportStateKeeper.generateReport(any()) } returns report
            coEvery { reportPublisher1.publish(any(), any(), any()) } throws RuntimeException()
            every { campaign.tenant } returns "my-tenant"
            every { campaign.message } returns "this is a message"
            every { campaign.factories } returns mutableMapOf("node-1" to mockk(), "node-2" to mockk())
            val directives = DisabledState(campaign, true).run {
                inject(campaignExecutionContext)
                init()
            }

            // then
            assertThat(directives).all {
                hasSize(1)
                containsOnly(
                    CompleteCampaignDirective(
                        "my-campaign",
                        true,
                        "this is a message",
                        "my-broadcast-channel"
                    )
                )
            }
            coVerifyOrder {
                campaignService.enrich(refEq(campaign))
                factoryService.releaseFactories(refEq(campaign), setOf("node-1", "node-2"))
                headChannel.unsubscribeFeedback("my-feedback-channel")
                campaignReportStateKeeper.generateReport("my-campaign")
                reportPublisher1.publish("my-tenant", "my-campaign", refEq(report))
                reportPublisher2.publish("my-tenant", "my-campaign", refEq(report))
                campaignService.close("my-tenant", "my-campaign", ExecutionStatus.FAILED)
                campaignHook1.afterStop("my-campaign")
                campaignHook2.afterStop("my-campaign")
                campaignAutoStarter.completeCampaign(refEq(directives.first() as CompleteCampaignDirective))
            }
            confirmVerified(factoryService, campaignReportStateKeeper, campaignAutoStarter)
        }

    @Test
    internal fun `should return CompleteCampaignDirective with failure on init and publish`() =
        testDispatcherProvider.runTest {
            // when
            val report = relaxedMockk<CampaignReport>()
            coEvery { campaignReportStateKeeper.generateReport(any()) } returns report
            every { campaign.tenant } returns "my-tenant"
            every { campaign.message } returns "this is a message"
            every { campaign.factories } returns mutableMapOf("node-1" to mockk(), "node-2" to mockk())
            val directives = DisabledState(campaign, false).run {
                inject(campaignExecutionContext)
                init()
            }

            // then
            assertThat(directives).all {
                hasSize(1)
                containsOnly(
                    CompleteCampaignDirective(
                        "my-campaign",
                        false,
                        "this is a message",
                        "my-broadcast-channel"
                    )
                )
            }
            coVerifyOrder {
                campaignService.enrich(refEq(campaign))
                factoryService.releaseFactories(refEq(campaign), setOf("node-1", "node-2"))
                headChannel.unsubscribeFeedback("my-feedback-channel")
                campaignReportStateKeeper.generateReport("my-campaign")
                reportPublisher1.publish("my-tenant", "my-campaign", refEq(report))
                reportPublisher2.publish("my-tenant", "my-campaign", refEq(report))
                campaignHook1.afterStop("my-campaign")
                campaignHook2.afterStop("my-campaign")
                campaignAutoStarter.completeCampaign(refEq(directives.first() as CompleteCampaignDirective))
            }
            coVerifyNever { campaignService.close(any(), any(), any(), any()) }
            confirmVerified(factoryService, campaignReportStateKeeper, campaignAutoStarter)
        }

    @Test
    internal fun `given a successful report when init then the campaign is closed as successful`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { campaignReportStateKeeper.generateReport(any()) } returns relaxedMockk {
                every { status } returns ExecutionStatus.SUCCESSFUL
            }

            // when
            initDisabledState()

            // then
            coVerifyOnce { campaignService.close("my-tenant", "my-campaign", ExecutionStatus.SUCCESSFUL) }
        }

    @Test
    internal fun `given a report that cannot be generated when init then the campaign is closed as failed`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { campaignReportStateKeeper.generateReport(any()) } throws NoSuchElementException()
            coEvery { campaignService.retrieve("my-tenant", "my-campaign") } returns relaxedMockk {
                every { status } returns ExecutionStatus.IN_PROGRESS
            }

            // when
            initDisabledState()

            // then
            coVerifyOnce {
                campaignService.close(
                    "my-tenant",
                    "my-campaign",
                    ExecutionStatus.FAILED,
                    "The report of the campaign could not be generated"
                )
                campaignHook1.afterStop("my-campaign")
            }
            coVerifyNever { reportPublisher1.publish(any(), any(), any()) }
        }

    @Test
    internal fun `given an aborted campaign without report when init then the campaign is closed as aborted`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { campaignReportStateKeeper.generateReport(any()) } throws NoSuchElementException()
            coEvery { campaignService.retrieve("my-tenant", "my-campaign") } returns relaxedMockk {
                every { status } returns ExecutionStatus.ABORTED
            }

            // when
            initDisabledState()

            // then
            coVerifyOnce { campaignService.close("my-tenant", "my-campaign", ExecutionStatus.ABORTED) }
        }

    @Test
    internal fun `given resources that cannot be released when init then the campaign is closed`() =
        testDispatcherProvider.runTest {
            // given
            coEvery { factoryService.releaseFactories(any(), any()) } throws IllegalStateException("Not released")
            coEvery { campaignReportStateKeeper.generateReport(any()) } returns relaxedMockk {
                every { status } returns ExecutionStatus.WARNING
            }

            // when
            assertThrows<IllegalStateException> { initDisabledState() }

            // then
            coVerifyOnce { campaignService.close("my-tenant", "my-campaign", ExecutionStatus.WARNING) }
        }

    private suspend fun initDisabledState() = DisabledState(campaign, true).run {
        inject(campaignExecutionContext)
        init()
    }
}
