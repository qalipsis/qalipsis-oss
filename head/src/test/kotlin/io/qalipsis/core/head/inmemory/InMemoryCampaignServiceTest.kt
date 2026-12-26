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

package io.qalipsis.core.head.inmemory

import assertk.all
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.index
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.spyk
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.head.hook.CampaignHook
import io.qalipsis.core.head.model.Campaign
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.head.model.ScenarioRequest
import io.qalipsis.core.head.model.converter.CampaignConfigurationConverter
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import io.qalipsis.core.head.web.handler.BulkIllegalArgumentException
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration

@WithMockk
internal class InMemoryCampaignServiceTest {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @RelaxedMockK
    private lateinit var campaignConfigurationConverter: CampaignConfigurationConverter

    @RelaxedMockK
    private lateinit var hook1: CampaignHook

    @RelaxedMockK
    private lateinit var hook2: CampaignHook

    @RelaxedMockK
    private lateinit var campaignReportStateKeeper: CampaignReportStateKeeper

    private lateinit var inMemoryCampaignService: InMemoryCampaignService

    @BeforeAll
    internal fun setUp() {
        inMemoryCampaignService = spyk(
            InMemoryCampaignService(
                campaignConfigurationConverter,
                hooks = listOf(hook1, hook2),
                campaignReportStateKeeper = campaignReportStateKeeper
            )
        )
    }

    @Test
    internal fun `should create a campaign`() = testDispatcherProvider.run {
        // given
        val configuration = CampaignConfiguration(
            name = "This is a campaign",
            speedFactor = 123.2,
            timeout = Duration.ofSeconds(715),
            scenarios = mapOf(
                "scenario-1" to ScenarioRequest(1, zones = mapOf("zone-1" to 10, "zone-2" to 90)),
                "scenario-2" to ScenarioRequest(3, zones = mapOf("zone-1" to 10, "zone-3" to 90))
            )
        )
        val runningCampaign = relaxedMockk<RunningCampaign> {
            every { key } returns "my-campaign"
            every { scenarios } returns mapOf(
                "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 },
                "scenario-2" to relaxedMockk { every { minionsCount } returns 12321 }
            )
        }
        coEvery {
            campaignConfigurationConverter.convertConfiguration(
                "my-tenant",
                refEq(configuration)
            )
        } returns runningCampaign

        // when
        val result = inMemoryCampaignService.create("my-tenant", "my-user", configuration)


        // then
        assertThat(result).isSameInstanceAs(runningCampaign)
        coVerifyOrder {
            campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
            hook1.preCreate(refEq(configuration), refEq(runningCampaign))
            hook2.preCreate(refEq(configuration), refEq(runningCampaign))
        }
        confirmVerified(
            campaignConfigurationConverter,
            hook1,
            hook2
        )
    }

    @Test
    internal fun `should correctly handle the first hook exceptions when scheduling a campaign`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                scenarios = mapOf(
                    "scenario-1" to ScenarioRequest(1),
                    "scenario-2" to ScenarioRequest(3)
                )
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 },
                    "scenario-2" to relaxedMockk { every { minionsCount } returns 12321 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration(
                    "my-tenant",
                    refEq(configuration)
                )
            } returns runningCampaign
            coEvery {
                hook1.preCreate(refEq(configuration), refEq(runningCampaign))
            } throws BulkIllegalArgumentException(listOf("Constraints errors one", "Constraints errors two"))

            // when
            val exception = assertThrows<BulkIllegalArgumentException> {
                inMemoryCampaignService.create(
                    "my-tenant",
                    "my-user",
                    configuration,
                )
            }

            // then
            assertThat(exception.messages.toList()).all {
                hasSize(2)
                index(0).isEqualTo("Constraints errors one")
                index(1).isEqualTo("Constraints errors two")
            }
            coVerifyOrder {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
                hook1.preCreate(refEq(configuration), refEq(runningCampaign))
            }

            confirmVerified(
                campaignConfigurationConverter,
                hook1,
                hook2
            )
        }

    @Test
    internal fun `should stop immediately if the first hook raises exceptions when scheduling a campaign`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                scenarios = mapOf(
                    "scenario-1" to ScenarioRequest(1),
                    "scenario-2" to ScenarioRequest(3)
                )
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 },
                    "scenario-2" to relaxedMockk { every { minionsCount } returns 12321 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration(
                    "my-tenant",
                    refEq(configuration)
                )
            } returns runningCampaign
            coEvery {
                hook1.preCreate(refEq(configuration), refEq(runningCampaign))
            } throws BulkIllegalArgumentException(listOf("Constraints errors one", "Constraints errors two"))
            coEvery {
                hook2.preCreate(refEq(configuration), refEq(runningCampaign))
            } throws BulkIllegalArgumentException(listOf("Constraints errors three", "Constraints errors four"))

            // when
            val exception = assertThrows<BulkIllegalArgumentException> {
                inMemoryCampaignService.create(
                    "my-tenant",
                    "my-user",
                    configuration,
                )
            }

            // then
            assertThat(exception.messages.toList()).all {
                hasSize(2)
                index(0).isEqualTo("Constraints errors one")
                index(1).isEqualTo("Constraints errors two")
            }
            coVerifyOrder {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
                hook1.preCreate(refEq(configuration), refEq(runningCampaign))
            }

            confirmVerified(
                campaignConfigurationConverter,
                hook1,
                hook2
            )
        }

    @Test
    internal fun `should correctly handle any hook exception in provided order when scheduling a campaign`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                scenarios = mapOf(
                    "scenario-1" to ScenarioRequest(1),
                    "scenario-2" to ScenarioRequest(3)
                )
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 },
                    "scenario-2" to relaxedMockk { every { minionsCount } returns 12321 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration(
                    "my-tenant",
                    refEq(configuration)
                )
            } returns runningCampaign
            coEvery {
                hook2.preCreate(refEq(configuration), refEq(runningCampaign))
            } throws BulkIllegalArgumentException(listOf("Constraints errors three", "Constraints errors four"))

            // when
            val exception = assertThrows<BulkIllegalArgumentException> {
                inMemoryCampaignService.create(
                    "my-tenant",
                    "my-user",
                    configuration
                )
            }

            // then
            assertThat(exception.messages.toList()).all {
                hasSize(2)
                index(0).isEqualTo("Constraints errors three")
                index(1).isEqualTo("Constraints errors four")
            }
            coVerifyOrder {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
                hook1.preCreate(refEq(configuration), refEq(runningCampaign))
                hook2.preCreate(refEq(configuration), refEq(runningCampaign))
            }

            confirmVerified(
                campaignConfigurationConverter,
                hook1,
                hook2
            )
        }

    @Test
    internal fun `should not set end on abort`() = testDispatcherProvider.run {
        // given
        val configuration = CampaignConfiguration(
            name = "This is a campaign",
            speedFactor = 123.2,
            timeout = Duration.ofSeconds(715),
            scenarios = mapOf("scenario-1" to ScenarioRequest(1))
        )
        val runningCampaign = relaxedMockk<RunningCampaign> {
            every { key } returns "my-campaign"
            every { scenarios } returns mapOf(
                "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
            )
        }
        coEvery {
            campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
        } returns runningCampaign
        inMemoryCampaignService.create("my-tenant", "my-user", configuration)

        // when
        inMemoryCampaignService.abort("my-tenant", "my-user", "my-campaign")

        // then
        val campaign = inMemoryCampaignService.retrieve("my-tenant", "my-campaign")
        assertThat(campaign).all {
            prop(Campaign::status).isEqualTo(ExecutionStatus.ABORTED)
            prop(Campaign::end).isNull()
        }
    }

    @Test
    internal fun `should not overwrite campaign on second close`() = testDispatcherProvider.run {
        // given
        val configuration = CampaignConfiguration(
            name = "This is a campaign",
            speedFactor = 123.2,
            timeout = Duration.ofSeconds(715),
            scenarios = mapOf("scenario-1" to ScenarioRequest(1))
        )
        val runningCampaign = relaxedMockk<RunningCampaign> {
            every { key } returns "my-campaign"
            every { scenarios } returns mapOf(
                "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
            )
        }
        coEvery {
            campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
        } returns runningCampaign
        inMemoryCampaignService.create("my-tenant", "my-user", configuration)

        // when - first close sets ABORTED
        inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.ABORTED, null)
        // second close attempts FAILED but should be a no-op
        inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.FAILED, "Some failure")

        // then
        val campaign = inMemoryCampaignService.retrieve("my-tenant", "my-campaign")
        assertThat(campaign).all {
            prop(Campaign::status).isEqualTo(ExecutionStatus.ABORTED)
            prop(Campaign::end).isNotNull()
        }
    }

    @Test
    internal fun `should allow close after abort since abort does not set end`() = testDispatcherProvider.run {
        // given
        val configuration = CampaignConfiguration(
            name = "This is a campaign",
            speedFactor = 123.2,
            timeout = Duration.ofSeconds(715),
            scenarios = mapOf("scenario-1" to ScenarioRequest(1))
        )
        val runningCampaign = relaxedMockk<RunningCampaign> {
            every { key } returns "my-campaign"
            every { scenarios } returns mapOf(
                "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
            )
        }
        coEvery {
            campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
        } returns runningCampaign
        inMemoryCampaignService.create("my-tenant", "my-user", configuration)

        // when - soft abort marks ABORTED but doesn't set end
        inMemoryCampaignService.abort("my-tenant", "my-user", "my-campaign")
        // close with SUCCESSFUL should work since end is still null
        inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.SUCCESSFUL, null)

        // then
        val campaign = inMemoryCampaignService.retrieve("my-tenant", "my-campaign")
        assertThat(campaign).all {
            prop(Campaign::status).isEqualTo(ExecutionStatus.SUCCESSFUL)
            prop(Campaign::end).isNotNull()
        }
    }

    @Test
    internal fun `given a hard-aborted campaign when it is closed again as failed then the report keeps the aborted status`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                timeout = Duration.ofSeconds(715),
                scenarios = mapOf("scenario-1" to ScenarioRequest(1))
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
            } returns runningCampaign
            inMemoryCampaignService.create("my-tenant", "my-user", configuration)
            inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.ABORTED, "The campaign was aborted")
            clearMocks(campaignReportStateKeeper, answers = false)

            // when
            val campaign =
                inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.FAILED, "Some failure")

            // then
            assertThat(campaign.status).isEqualTo(ExecutionStatus.ABORTED)
            coVerifyOnce {
                campaignReportStateKeeper.complete("my-campaign", ExecutionStatus.ABORTED, "The campaign was aborted")
            }
            confirmVerified(campaignReportStateKeeper)
        }

    @Test
    internal fun `given a running campaign when it is closed as failed then the report is completed as failed`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                timeout = Duration.ofSeconds(715),
                scenarios = mapOf("scenario-1" to ScenarioRequest(1))
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
            } returns runningCampaign
            inMemoryCampaignService.create("my-tenant", "my-user", configuration)
            clearMocks(campaignReportStateKeeper, answers = false)

            // when
            val campaign =
                inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.FAILED, "Some failure")

            // then
            assertThat(campaign.status).isEqualTo(ExecutionStatus.FAILED)
            coVerifyOnce {
                campaignReportStateKeeper.complete("my-campaign", ExecutionStatus.FAILED, "Some failure")
            }
            confirmVerified(campaignReportStateKeeper)
        }

    @Test
    internal fun `given a softly aborted campaign when it is closed as successful then no failure is reported`() =
        testDispatcherProvider.run {
            // given
            val configuration = CampaignConfiguration(
                name = "This is a campaign",
                speedFactor = 123.2,
                timeout = Duration.ofSeconds(715),
                scenarios = mapOf("scenario-1" to ScenarioRequest(1))
            )
            val runningCampaign = relaxedMockk<RunningCampaign> {
                every { key } returns "my-campaign"
                every { message } returns "Aborting campaign"
                every { scenarios } returns mapOf(
                    "scenario-1" to relaxedMockk { every { minionsCount } returns 6272 }
                )
            }
            coEvery {
                campaignConfigurationConverter.convertConfiguration("my-tenant", refEq(configuration))
            } returns runningCampaign
            inMemoryCampaignService.create("my-tenant", "my-user", configuration)
            inMemoryCampaignService.abort("my-tenant", "my-user", "my-campaign")
            inMemoryCampaignService.enrich(runningCampaign)
            clearMocks(campaignReportStateKeeper, answers = false)

            // when
            val campaign = inMemoryCampaignService.close("my-tenant", "my-campaign", ExecutionStatus.SUCCESSFUL)

            // then
            assertThat(campaign.status).isEqualTo(ExecutionStatus.SUCCESSFUL)
            coVerifyOnce {
                campaignReportStateKeeper.complete("my-campaign", ExecutionStatus.SUCCESSFUL, null)
            }
            confirmVerified(campaignReportStateKeeper)
        }
}
