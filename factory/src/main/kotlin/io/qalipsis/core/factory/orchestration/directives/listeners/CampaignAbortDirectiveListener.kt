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

package io.qalipsis.core.factory.orchestration.directives.listeners

import io.micronaut.context.annotation.Requires
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.directives.CampaignAbortDirective
import io.qalipsis.core.directives.Directive
import io.qalipsis.core.factory.communication.DirectiveListener
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.factory.orchestration.FactoryCampaignManager
import io.qalipsis.core.factory.orchestration.MinionsKeeper
import io.qalipsis.core.factory.orchestration.Runner
import io.qalipsis.core.feedbacks.CampaignAbortFeedback
import io.qalipsis.core.feedbacks.FeedbackStatus
import io.qalipsis.core.redaction.SecretRedactor
import jakarta.inject.Singleton
import org.slf4j.event.Level

/**
 * Consumes the [CampaignAbortDirective] to shutdown all the components related to the campaign.
 *
 * @author Svetlana Paliashchuk
 */
@Singleton
@Requires(env = [ExecutionEnvironments.FACTORY, ExecutionEnvironments.STANDALONE])
class CampaignAbortDirectiveListener(
    private val factoryCampaignManager: FactoryCampaignManager,
    private val factoryChannel: FactoryChannel,
    private val minionsKeeper: MinionsKeeper,
    private val runner: Runner
) : DirectiveListener<CampaignAbortDirective> {

    @LogInputAndOutput(level = Level.DEBUG)
    override fun accept(directive: Directive): Boolean {
        return directive is CampaignAbortDirective
                && factoryCampaignManager.isLocallyExecuted(directive.campaignKey)
    }

    @LogInput(level = Level.DEBUG)
    override suspend fun notify(directive: CampaignAbortDirective) {
        val feedback = CampaignAbortFeedback(
            campaignKey = directive.campaignKey,
            status = FeedbackStatus.IN_PROGRESS,
            scenarioNames = directive.scenarioNames
        )
        factoryChannel.publishFeedback(feedback)

        try {
            if (directive.abortRunningCampaign.hard) {
                // The records the minions cannot process any longer are failures of the campaign.
                runner.failRecordsOfInterruptedMinions()
                minionsKeeper.shutdownAll()
            }
            directive.scenarioNames.forEach {
                factoryCampaignManager.shutdownScenario(directive.campaignKey, it)
            }
            factoryChannel.publishFeedback(feedback.copy(status = FeedbackStatus.COMPLETED))
        } catch (e: Exception) {
            log.error(e) { e.message }
            factoryChannel.publishFeedback(
                feedback.copy(
                    status = FeedbackStatus.FAILED,
                    errorMessage = SecretRedactor.redact(e.message.orEmpty())
                )
            )
        }
    }

    companion object {
        private val log = logger()
    }

}
