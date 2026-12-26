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

package io.qalipsis.core.head.report

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.prop
import assertk.assertions.single
import com.qalipsis.core.head.jdbc.entity.TenantEntityForTest
import io.qalipsis.api.report.CampaignReport
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.api.report.ReportMessage
import io.qalipsis.api.report.ReportMessageSeverity
import io.qalipsis.api.report.ScenarioReport
import io.qalipsis.api.report.StepReport
import io.qalipsis.core.head.jdbc.entity.CampaignEntity
import io.qalipsis.core.head.jdbc.entity.CampaignReportEntity
import io.qalipsis.core.head.jdbc.repository.CampaignReportRepository
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioReportMessageRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioReportRepository
import io.qalipsis.core.head.jdbc.repository.StepReportRepository
import io.qalipsis.core.head.jdbc.repository.TenantRepositoryForTest
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import jakarta.inject.Inject
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Instant

internal class DatabaseCampaignReportPublisherIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    private lateinit var tenantRepository: TenantRepositoryForTest

    @Inject
    private lateinit var campaignRepository: CampaignRepository

    @Inject
    private lateinit var campaignReportRepository: CampaignReportRepository

    @Inject
    private lateinit var scenarioReportRepository: ScenarioReportRepository

    @Inject
    private lateinit var scenarioReportMessageRepository: ScenarioReportMessageRepository

    @Inject
    private lateinit var stepReportRepository: StepReportRepository

    @Inject
    private lateinit var databaseCampaignReportPublisher: DatabaseCampaignReportPublisher

    @BeforeEach
    fun setUp() = testDispatcherProvider.run {
        val tenant = tenantRepository.save(TenantEntityForTest(reference = TENANT))
        campaignRepository.save(
            CampaignEntity(
                key = CAMPAIGN_KEY,
                name = "This is a campaign",
                scheduledMinions = 100,
                start = Instant.now(),
                configurer = 1
            ).copy(tenantId = tenant.id)
        )
    }

    @AfterEach
    fun tearDown() = testDispatcherProvider.run {
        stepReportRepository.deleteAll()
        scenarioReportMessageRepository.deleteAll()
        scenarioReportRepository.deleteAll()
        campaignReportRepository.deleteAll()
        campaignRepository.deleteAll()
        tenantRepository.deleteAll()
    }

    @Test
    fun `given texts longer than 255 characters when publishing then all the messages and steps are saved`() =
        testDispatcherProvider.run {
            // given
            val longStepName = "step-".padEnd(LONG_TEXT_LENGTH, 'a')
            val longDagName = "dag-".padEnd(LONG_TEXT_LENGTH, 'b')
            val messages = listOf(
                ReportMessage("short-step", "short-id", ReportMessageSeverity.INFO, "A short message"),
                ReportMessage("", "", ReportMessageSeverity.ERROR, "A message of the campaign"),
                ReportMessage(
                    longStepName,
                    "id-".padEnd(LONG_TEXT_LENGTH, 'c'),
                    ReportMessageSeverity.ERROR,
                    "message-".padEnd(LONG_TEXT_LENGTH, 'd')
                )
            )
            val steps = listOf(step("short-step", "short-dag"), step(longStepName, longDagName))

            // when
            databaseCampaignReportPublisher.publish(TENANT, CAMPAIGN_KEY, report(messages, steps))

            // then
            val savedMessages = scenarioReportMessageRepository.findAll()
                .map { ReportMessage(it.stepName, it.messageId, it.severity, it.message) }.toList()
            assertThat(savedMessages).containsExactlyInAnyOrder(*messages.toTypedArray())
            val savedSteps = stepReportRepository.findAll().map { it.name to it.dagId }.toList()
            assertThat(savedSteps).containsExactlyInAnyOrder("short-step" to "short-dag", longStepName to longDagName)
        }

    @Test
    fun `given a running campaign when publishing then the campaign is ended with the status of the report`() =
        testDispatcherProvider.run {
            // when
            databaseCampaignReportPublisher.publish(TENANT, CAMPAIGN_KEY, report())

            // then
            assertThat(campaignRepository.findByKey(CAMPAIGN_KEY)).all {
                prop(CampaignEntity::end).isNotNull()
                prop(CampaignEntity::result).isEqualTo(ExecutionStatus.FAILED)
            }
            assertThat(campaignReportRepository.findAll().toList()).single()
                .prop(CampaignReportEntity::status).isEqualTo(ExecutionStatus.FAILED)
        }

    @Test
    fun `given a campaign aborted softly when publishing then the campaign is ended with the status of the report`() =
        testDispatcherProvider.run {
            // given
            updateCampaign { it.copy(result = ExecutionStatus.ABORTED) }

            // when
            databaseCampaignReportPublisher.publish(TENANT, CAMPAIGN_KEY, report(status = ExecutionStatus.SUCCESSFUL))

            // then
            assertThat(campaignRepository.findByKey(CAMPAIGN_KEY)).all {
                prop(CampaignEntity::end).isNotNull()
                prop(CampaignEntity::result).isEqualTo(ExecutionStatus.SUCCESSFUL)
            }
        }

    @Test
    fun `given a campaign already ended as aborted when publishing then its end and status are kept`() =
        testDispatcherProvider.run {
            // given
            val end = Instant.parse("2026-12-13T10:15:30Z")
            updateCampaign { it.copy(result = ExecutionStatus.ABORTED, end = end) }

            // when
            databaseCampaignReportPublisher.publish(TENANT, CAMPAIGN_KEY, report())

            // then
            assertThat(campaignRepository.findByKey(CAMPAIGN_KEY)).all {
                prop(CampaignEntity::end).isEqualTo(end)
                prop(CampaignEntity::result).isEqualTo(ExecutionStatus.ABORTED)
            }
            assertThat(campaignReportRepository.findAll().toList()).single()
                .prop(CampaignReportEntity::status).isEqualTo(ExecutionStatus.ABORTED)
        }

    private suspend fun updateCampaign(change: (CampaignEntity) -> CampaignEntity) {
        campaignRepository.update(change(campaignRepository.findByKey(CAMPAIGN_KEY)))
    }

    private fun step(name: String, dagId: String) = StepReport(
        name = name,
        dagId = dagId,
        isUnderLoad = true,
        initialized = true,
        successfulExecutions = 90,
        failedExecutions = 10
    )

    private fun report(
        messages: List<ReportMessage> = emptyList(),
        steps: List<StepReport> = emptyList(),
        status: ExecutionStatus = ExecutionStatus.FAILED
    ): CampaignReport {
        val start = Instant.now().minusSeconds(60)
        val end = Instant.now()
        return CampaignReport(
            campaignKey = CAMPAIGN_KEY,
            start = start,
            end = end,
            scheduledMinions = 100,
            startedMinions = 100,
            completedMinions = 100,
            successfulExecutions = 90,
            failedExecutions = 10,
            status = status,
            scenariosReports = listOf(
                ScenarioReport(
                    campaignKey = CAMPAIGN_KEY,
                    scenarioName = "my-scenario",
                    start = start,
                    end = end,
                    startedMinions = 100,
                    completedMinions = 100,
                    successfulExecutions = 90,
                    failedExecutions = 10,
                    status = status,
                    messages = messages,
                    steps = steps
                )
            )
        )
    }

    private companion object {

        const val TENANT = "my-tenant"

        const val CAMPAIGN_KEY = "my-campaign"

        const val LONG_TEXT_LENGTH = 1000
    }
}
