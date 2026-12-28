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

package io.qalipsis.core.head.campaign

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isPresent
import assertk.assertions.isTrue
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.RelaxedMockK
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.directives.CompleteCampaignDirective
import io.qalipsis.core.directives.FactoryShutdownDirective
import io.qalipsis.core.handshake.HandshakeRequest
import io.qalipsis.core.head.campaign.catadioptre.campaign
import io.qalipsis.core.head.campaign.catadioptre.campaignLatch
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.core.head.factory.FactoryService
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.model.CampaignConfiguration
import io.qalipsis.core.head.model.ScenarioRequest
import io.qalipsis.core.head.orchestration.CampaignReportStateKeeper
import io.qalipsis.core.head.web.handler.BulkIllegalArgumentException
import io.qalipsis.core.heartbeat.Heartbeat
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyNever
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import io.qalipsis.test.time.coMeasureTime
import jakarta.inject.Provider
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant

/**
 * @author Eric Jessé
 */
@WithMockk
internal class CampaignAutoStarterTest {

    @RelaxedMockK
    private lateinit var campaignExecutor: CampaignExecutor

    @RelaxedMockK
    private lateinit var campaignExecutorProvider: Provider<CampaignExecutor>

    @RelaxedMockK
    private lateinit var factoryService: FactoryService

    @RelaxedMockK
    private lateinit var campaignReportStateKeeper: CampaignReportStateKeeper

    @RelaxedMockK
    private lateinit var headChannel: HeadChannel

    private val autostartConfiguration = AutostartCampaignConfiguration().apply {
        name = "my-campaign"
        requiredFactories = 1
        triggerOffset = Duration.ofMillis(456)
        minionsCountPerScenario = 0
        minionsFactor = 1.87
        speedFactor = 54.87
        startOffset = Duration.ofMillis(10)
    }

    @field:RegisterExtension
    val testCoroutineDispatcher = TestDispatcherProvider()

    @BeforeEach
    internal fun setUp() {
        every { campaignExecutorProvider.get() } returns campaignExecutor
    }

    @Test
    @Timeout(30)
    internal fun `should not start a campaign with the specified name when not enough factories are registered`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                AutostartCampaignConfiguration().apply {
                    name = "my-campaign"
                    requiredFactories = 2
                    triggerOffset = Duration.ofMillis(456)
                    minionsCountPerScenario = 0
                    minionsFactor = 1.87
                    speedFactor = 54.87
                    startOffset = Duration.ofMillis(12367)
                    configuration = mapOf("scenario-3.load.url" to "http://localhost", "scenario-30.other" to "ignored")
                },
                headChannel
            )
            val scenario1 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 10
            }
            val scenario2 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-3"
                every { minionsCount } returns 100
            }
            coEvery {
                factoryService.getActiveScenarios(
                    any(),
                    setOf("scenario-1", "scenario-2", "scenario-3")
                )
            } returns
                    listOf(scenario1, scenario2)

            // when
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(relaxedMockk { every { name } returns "scenario-1" })
            })
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(
                    relaxedMockk { every { name } returns "scenario-2" },
                    relaxedMockk { every { name } returns "scenario-3" })
            })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))

            // then
            coVerifyNever { campaignExecutor.start(any(), any(), any()) }

            // when
            val elapsed = coMeasureTime {
                campaignAutoStarter.notify(Heartbeat("node-2", "my-tenant", Instant.now()))
            }

            // then
            assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofMillis(420)) // Should have waited triggerOffset.
            coVerifyOnce {
                campaignExecutor.start(
                    Defaults.TENANT,
                    Defaults.USERNAME,
                    CampaignConfiguration(
                        name = "my-campaign",
                        speedFactor = 54.87,
                        startOffsetMs = 12367,
                        scenarios = mapOf(
                            "scenario-1" to ScenarioRequest(minionsCount = 18),
                            "scenario-3" to ScenarioRequest(minionsCount = 187, configuration = mapOf("load.url" to "http://localhost")),
                        )
                    )
                )
            }
        }

    @Test
    @Timeout(10)
    internal fun `should release the starter when there is no scenario to execute`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )

            // when
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> { every { scenarios } returns emptyList() })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isFalse()

            // when
            val result = campaignAutoStarter.await()

            // then
            assertThat(result).isPresent().isEqualTo(201)
        }

    @Test
    @Timeout(10)
    internal fun `should release the starter with an error code when the campaign cannot be started`() =
        testCoroutineDispatcher.run {
            // given
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            val scenario = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 20_000
            }
            coEvery { factoryService.getActiveScenarios(any(), setOf("scenario-1")) } returns listOf(scenario)
            coEvery { campaignExecutor.start(any(), any(), any()) } throws
                    BulkIllegalArgumentException(listOf("The count of minions in the campaign should not exceed 10000"))

            // when
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(relaxedMockk { every { name } returns "scenario-1" })
            })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isFalse()
            assertThat(campaignAutoStarter.await()).isPresent()
                .isEqualTo(CampaignAutoStarter.EXIT_CODE_START_FAILURE)
            coVerifyOnce { campaignExecutor.start(Defaults.TENANT, Defaults.USERNAME, any()) }
        }

    @Test
    @Timeout(10)
    internal fun `should not start when no handshake request was notified`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )

            // when
            assertThrows<TimeoutCancellationException> {
                withTimeout(1000) {
                    campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))
                }
            }
        }

    @Test
    @Timeout(10)
    internal fun `should release the latch when the campaign is complete with success`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val runningCampaign = relaxedMockk<RunningCampaign>()
            coEvery { campaignExecutor.start(any(), any(), any()) } returns runningCampaign
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            val scenario1 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 10
            }
            val scenario2 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-2"
                every { minionsCount } returns 100
            }
            coEvery { factoryService.getActiveScenarios(any(), setOf("scenario-1", "scenario-2")) } returns listOf(
                scenario1,
                scenario2
            )
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(
                    relaxedMockk { every { name } returns "scenario-1" },
                    relaxedMockk { every { name } returns "scenario-2" }
                )
            })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))
            campaignAutoStarter.campaign(relaxedMockk {
                every { broadcastChannel } returns "the-broadcast-channel"
                every { factories } returns mutableMapOf(
                    "factory-1" to relaxedMockk { every { unicastChannel } returns "channel-factory-1" },
                    "factory-2" to relaxedMockk { every { unicastChannel } returns "channel-factory-2" }
                )
            })
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isTrue()

            // when
            campaignAutoStarter.completeCampaign(
                CompleteCampaignDirective(
                    campaignKey = "my-campaign",
                    isSuccessful = true,
                    "", "the-broadcast-channel"
                )
            )

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isFalse()
            coVerifyOnce {
                headChannel.publishDirective(FactoryShutdownDirective("channel-factory-1"))
                headChannel.publishDirective(FactoryShutdownDirective("channel-factory-2"))
            }

            assertThat(campaignAutoStarter.await()).isEmpty()
        }

    @Test
    //@Timeout(1)
    internal fun `should release the latch when the campaign is complete with failure`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val runningCampaign = relaxedMockk<RunningCampaign>()
            coEvery { campaignExecutor.start(any(), any(), any()) } returns runningCampaign
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            val scenario1 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 10
            }
            val scenario2 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-2"
                every { minionsCount } returns 100
            }
            coEvery { factoryService.getActiveScenarios(any(), setOf("scenario-1", "scenario-2")) } returns
                    listOf(scenario1, scenario2)
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(
                    relaxedMockk { every { name } returns "scenario-1" },
                    relaxedMockk { every { name } returns "scenario-2" }
                )
            })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))
            campaignAutoStarter.campaign(relaxedMockk {
                every { broadcastChannel } returns "the-broadcast-channel"
                every { factories } returns mutableMapOf(
                    "factory-1" to relaxedMockk { every { unicastChannel } returns "channel-factory-1" },
                    "factory-2" to relaxedMockk { every { unicastChannel } returns "channel-factory-2" }
                )
            })
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isTrue()

            // when
            campaignAutoStarter.completeCampaign(
                CompleteCampaignDirective(
                    campaignKey = "my-campaign",
                    isSuccessful = false,
                    "There is an error", "the-broadcast-channel"
                )
            )

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isFalse()
            assertThat(campaignAutoStarter.await()).isPresent().isEqualTo(202)
        }

    @Test
    @Timeout(30)
    internal fun `should not release the latch until the campaign is complete`() =
        testCoroutineDispatcher.run {
            // given
            every { campaignExecutorProvider.get() } returns campaignExecutor
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            val scenario1 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 10
            }
            val scenario2 = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-2"
                every { minionsCount } returns 100
            }
            coEvery { factoryService.getActiveScenarios(any(), setOf("scenario-1", "scenario-2")) } returns
                    listOf(scenario1, scenario2)

            // when
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(
                    relaxedMockk { every { name } returns "scenario-1" },
                    relaxedMockk { every { name } returns "scenario-2" }
                )
            })
            campaignAutoStarter.notify(relaxedMockk<Heartbeat> { every { nodeId } returns "node-1" })

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isTrue()
            assertThrows<TimeoutCancellationException> {
                withTimeout(100) { campaignAutoStarter.join() }
            }
            assertThrows<TimeoutCancellationException> {
                withTimeout(100) { campaignAutoStarter.await() }
            }
        }

    @Test
    @Timeout(10)
    internal fun `given a running campaign when the process is interrupted then the campaign is hard-aborted`() =
        testCoroutineDispatcher.run {
            // given
            val runningCampaign = relaxedMockk<RunningCampaign> { every { key } returns "my-campaign-key" }
            coEvery { campaignExecutor.start(any(), any(), any()) } returns runningCampaign
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            val scenario = relaxedMockk<ScenarioSummary> {
                every { name } returns "scenario-1"
                every { minionsCount } returns 10
            }
            coEvery { factoryService.getActiveScenarios(any(), setOf("scenario-1")) } returns listOf(scenario)
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(relaxedMockk { every { name } returns "scenario-1" })
            })
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))

            // when
            campaignAutoStarter.interrupt()

            // then
            coVerifyOnce {
                campaignExecutor.abort(Defaults.TENANT, Defaults.USERNAME, "my-campaign-key", true)
            }
            // The process is released only when the aborted campaign is complete.
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isTrue()
        }

    @Test
    @Timeout(10)
    internal fun `given no running campaign when the process is interrupted then the process is released and no campaign starts`() =
        testCoroutineDispatcher.run {
            // given
            val campaignAutoStarter = CampaignAutoStarter(
                factoryService,
                campaignExecutorProvider,
                campaignReportStateKeeper,
                autostartConfiguration,
                headChannel
            )
            campaignAutoStarter.notify(relaxedMockk<HandshakeRequest> {
                every { scenarios } returns listOf(relaxedMockk { every { name } returns "scenario-1" })
            })

            // when
            campaignAutoStarter.interrupt()
            campaignAutoStarter.notify(Heartbeat("node-1", "my-tenant", Instant.now()))

            // then
            assertThat(campaignAutoStarter.campaignLatch().isLocked).isFalse()
            assertThat(campaignAutoStarter.await()).isEmpty()
            coVerifyNever {
                campaignExecutor.start(any(), any(), any())
                campaignExecutor.abort(any(), any(), any(), any())
            }
        }

}
