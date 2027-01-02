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

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.micronaut.http.HttpRequest
import io.micronaut.http.client.HttpClient
import io.micronaut.http.client.annotation.Client
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.micronaut.test.support.TestPropertyProvider
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.jdbc.entity.CampaignEntity
import io.qalipsis.core.head.jdbc.entity.CampaignReportEntity
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.head.jdbc.entity.ReportTaskEntity
import io.qalipsis.core.head.jdbc.repository.CampaignReportRepository
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.ReportTaskRepository
import io.qalipsis.core.head.model.DiagramCreationAndUpdateRequest
import io.qalipsis.core.head.model.Report
import io.qalipsis.core.head.model.ReportCreationAndUpdateRequest
import io.qalipsis.core.head.model.ReportTask
import io.qalipsis.core.head.model.ReportTaskStatus
import io.qalipsis.core.head.security.TenantProvider
import io.qalipsis.core.postgres.PostgresRuntimeConfiguration
import io.qalipsis.core.postgres.PostgresRuntimeConfiguration.testProperties
import io.qalipsis.test.coroutines.TestDispatcherProvider
import jakarta.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant

/**
 * Verifies the rendering of a report from the REST API to the PDF file, on a database that only contains what
 * the changelogs create.
 */
@Testcontainers
@MicronautTest(
    environments = [ExecutionEnvironments.HEAD, ExecutionEnvironments.SINGLE_HEAD, ExecutionEnvironments.POSTGRESQL],
    transactional = false
)
internal class ReportRenderingIntegrationTest : TestPropertyProvider {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    @field:Client("/reports")
    private lateinit var httpClient: HttpClient

    @Inject
    private lateinit var tenantProvider: TenantProvider

    @Inject
    private lateinit var campaignRepository: CampaignRepository

    @Inject
    private lateinit var campaignReportRepository: CampaignReportRepository

    @Inject
    private lateinit var reportTaskRepository: ReportTaskRepository

    override fun getProperties() = pgsqlContainer.testProperties()

    @Test
    internal fun `given a fresh database when rendering a report then the PDF file is generated`() = testDispatcherProvider.run {
        // given
        saveCompletedCampaign()
        val report = httpClient.toBlocking().retrieve(
            HttpRequest.POST(
                "/",
                ReportCreationAndUpdateRequest(
                    displayName = "My report",
                    campaignKeys = listOf(CAMPAIGN_KEY),
                    dataComponents = listOf(DiagramCreationAndUpdateRequest())
                )
            ),
            Report::class.java
        )

        // when
        val reportTask =
            httpClient.toBlocking().retrieve(HttpRequest.POST("/${report.reference}/render", ""), ReportTask::class.java)

        // then
        val completedTask = awaitCompletion(reportTask.reference)
        assertThat(completedTask.status, completedTask.failureReason).isEqualTo(ReportTaskStatus.COMPLETED)
        val file = httpClient.toBlocking().retrieve(HttpRequest.GET<Any>("/file/${reportTask.reference}"), ByteArray::class.java)
        assertThat(file.decodeToString(endIndex = PDF_HEADER.length)).isEqualTo(PDF_HEADER)
    }

    private suspend fun saveCompletedCampaign() {
        val campaign = campaignRepository.save(
            CampaignEntity(
                key = CAMPAIGN_KEY,
                name = "My campaign",
                scheduledMinions = 100,
                start = Instant.now().minusSeconds(60),
                configurer = 1
            ).copy(
                tenantId = tenantProvider.findIdByReference(Defaults.TENANT),
                end = Instant.now(),
                result = ExecutionStatus.SUCCESSFUL
            )
        )
        campaignReportRepository.save(CampaignReportEntity(campaignId = campaign.id, status = ExecutionStatus.SUCCESSFUL))
    }

    private suspend fun awaitCompletion(taskReference: String): ReportTaskEntity = withTimeout(RENDERING_TIMEOUT_MS) {
        var task = findTask(taskReference)
        while (task.status != ReportTaskStatus.COMPLETED && task.status != ReportTaskStatus.FAILED) {
            delay(POLL_PERIOD_MS)
            task = findTask(taskReference)
        }
        task
    }

    private suspend fun findTask(taskReference: String) =
        requireNotNull(reportTaskRepository.findByTenantReferenceAndReference(Defaults.TENANT, taskReference))

    private companion object {

        const val CAMPAIGN_KEY = "my-campaign"

        const val PDF_HEADER = "%PDF"

        const val RENDERING_TIMEOUT_MS = 30_000L

        const val POLL_PERIOD_MS = 100L

        @Container
        @JvmStatic
        val pgsqlContainer: PostgreSQLContainer<*> = PostgresRuntimeConfiguration.createContainer()
    }
}
