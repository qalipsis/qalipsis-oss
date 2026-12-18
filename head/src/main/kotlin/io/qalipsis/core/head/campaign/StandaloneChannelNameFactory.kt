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

import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Secondary
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.configuration.ExecutionEnvironments
import jakarta.inject.Singleton

/**
 * Standalone implementation of [ChannelNameFactory].
 * @see [ExecutionEnvironments.STANDALONE]
 */
@Singleton
@Requires(env = [ExecutionEnvironments.STANDALONE])
@Secondary
class StandaloneChannelNameFactory : ChannelNameFactory {

    override suspend fun getBroadcastChannelName(campaign: RunningCampaign): String {
        return BROADCAST_CONTEXTS_CHANNEL
    }

    override suspend fun getFeedbackChannelName(campaign: RunningCampaign): String {
        return FEEDBACK_CONTEXTS_CHANNEL
    }

    override suspend fun getUnicastChannelName(tenant: String, nodeId: String): String {
        return STANDALONE_FACTORY_NAME
    }

    override suspend fun getReplyChannelName(tenant: String) = FEEDBACK_CONTEXTS_CHANNEL

    companion object {

        const val BROADCAST_CONTEXTS_CHANNEL = "directives-broadcast"

        const val FEEDBACK_CONTEXTS_CHANNEL = "feedbacks"

        const val STANDALONE_FACTORY_NAME = "_embedded_"
    }
}