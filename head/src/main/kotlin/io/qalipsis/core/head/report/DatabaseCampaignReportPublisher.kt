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

import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.micronaut.core.order.Ordered
import io.micronaut.core.util.StringUtils
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.report.CampaignReport
import io.qalipsis.api.report.CampaignReportPublisher
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.api.report.ReportMessage
import io.qalipsis.api.report.ScenarioReport
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.head.campaign.CampaignService
import io.qalipsis.core.head.jdbc.entity.CampaignReportEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioReportEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioReportMessageEntity
import io.qalipsis.core.head.jdbc.entity.StepReportEntity
import io.qalipsis.core.head.jdbc.repository.CampaignReportRepository
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioReportMessageRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioReportRepository
import io.qalipsis.core.head.jdbc.repository.StepReportRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.toList
import org.slf4j.event.Level

/**
 * Service in charge of persisting a report of a campaign into the database.
 */
@Singleton
@Requirements(
    Requires(notEnv = [ExecutionEnvironments.TRANSIENT]),
    Requires(
        property = "report.export.database.enabled",
        notEquals = StringUtils.FALSE,
        defaultValue = StringUtils.TRUE
    )
)
class DatabaseCampaignReportPublisher(
    private val campaignRepository: CampaignRepository,
    private val campaignReportRepository: CampaignReportRepository,
    private val scenarioReportRepository: ScenarioReportRepository,
    private val scenarioReportMessageRepository: ScenarioReportMessageRepository,
    private val stepReportRepository: StepReportRepository
) : CampaignReportPublisher {

    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    @LogInput(Level.DEBUG)
    override suspend fun publish(tenant: String, campaignKey: CampaignKey, report: CampaignReport) {
        val campaignEntity = campaignRepository.findByKey(campaignKey)
        // A campaign is only ended before its report is saved when it failed or was aborted, what prevails on the report.
        val finalStatus = campaignEntity.result?.takeIf { campaignEntity.end != null && it in CampaignService.FORCED_STATUSES }
            ?: report.status
        val campaignReportEntity = saveCampaignReport(campaignEntity.id, report, finalStatus)
        val scenarioReportEntitiesToSave = report.scenariosReports.map {
            mapToScenarioReportEntity(it, campaignReportEntity.id)
        }.toList()
        val scenarioReportEntitiesSaved = scenarioReportRepository.saveAll(scenarioReportEntitiesToSave).toList()
        val scenariosIdsByName = scenarioReportEntitiesSaved.associate { it.name to it.id }
        val scenarioReportMessageEntitiesToSave = mutableListOf<ScenarioReportMessageEntity>()
        report.scenariosReports.forEach { scenarioReport ->
            scenarioReportMessageEntitiesToSave.addAll(
                mapMessagesToScenarioReportMessageEntities(
                    scenarioReport.messages,
                    scenariosIdsByName[scenarioReport.scenarioName]!!
                )
            )
        }
        if (scenarioReportMessageEntitiesToSave.isNotEmpty()) {
            scenarioReportMessageRepository.saveAll(scenarioReportMessageEntitiesToSave).toList()
        }
        val stepReportEntitiesToSave = mutableListOf<StepReportEntity>()
        report.scenariosReports.forEach { scenarioReport ->
            val scenarioReportId = scenariosIdsByName[scenarioReport.scenarioName]!!
            scenarioReport.steps.forEach { stepReport ->
                stepReportEntitiesToSave.add(
                    StepReportEntity(
                        scenarioReportId = scenarioReportId,
                        name = stepReport.name,
                        dagId = stepReport.dagId,
                        isUnderLoad = stepReport.isUnderLoad,
                        initialized = stepReport.initialized,
                        initializationError = stepReport.initializationError,
                        successfulExecutions = stepReport.successfulExecutions,
                        failedExecutions = stepReport.failedExecutions
                    )
                )
            }
        }
        if (stepReportEntitiesToSave.isNotEmpty()) {
            stepReportRepository.saveAll(stepReportEntitiesToSave).toList()
        }
        // The campaign is ended last, so that its end is never visible without its final status and its whole report.
        campaignRepository.complete(tenant, campaignKey, finalStatus, null)
    }

    private suspend fun saveCampaignReport(
        campaignId: Long,
        campaignReport: CampaignReport,
        status: ExecutionStatus
    ): CampaignReportEntity {
        return campaignReportRepository.save(
            CampaignReportEntity(
                campaignId = campaignId,
                startedMinions = campaignReport.startedMinions!!,
                completedMinions = campaignReport.completedMinions!!,
                successfulExecutions = campaignReport.successfulExecutions!!,
                failedExecutions = campaignReport.failedExecutions!!,
                status = status
            )
        )
    }

    private fun mapToScenarioReportEntity(
        scenarioReport: ScenarioReport,
        campaignReportEntityId: Long
    ): ScenarioReportEntity {
        return ScenarioReportEntity(
            scenarioReport.scenarioName,
            campaignReportEntityId,
            scenarioReport.start!!,
            scenarioReport.end!!,
            scenarioReport.startedMinions!!,
            scenarioReport.completedMinions!!,
            scenarioReport.successfulExecutions!!,
            scenarioReport.failedExecutions!!,
            scenarioReport.status
        )
    }

    private fun mapMessagesToScenarioReportMessageEntities(
        reportMessages: List<ReportMessage>,
        scenarioReportEntityId: Long
    ): List<ScenarioReportMessageEntity> {
        return reportMessages.map {
            ScenarioReportMessageEntity(
                scenarioReportEntityId,
                it.stepName,
                it.messageId,
                it.severity,
                it.message
            )
        }
    }
}
