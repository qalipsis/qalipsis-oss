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

package io.qalipsis.core.factory.communication

import io.qalipsis.core.directives.Directive
import io.qalipsis.core.directives.DispatcherChannel
import io.qalipsis.core.feedbacks.CampaignMetersFeedback
import io.qalipsis.core.feedbacks.Feedback
import io.qalipsis.core.handshake.HandshakeRequest
import io.qalipsis.core.heartbeat.Heartbeat
import io.qalipsis.core.lifetime.FactoryStartupComponent

/**
 * Communication component in charge of consuming incoming messages to the factory and dispatching outgoing ones.
 *
 * @author Eric Jessé
 */
interface FactoryChannel : FactoryStartupComponent {

    /**
     * Subscribes to the channels [channelNames] to consume the [io.qalipsis.core.handshake.HandshakeResponse]s.
     */
    fun subscribeHandshakeResponse(vararg channelNames: DispatcherChannel)

    /**
     * Closes the subscription to the channels [channelNames] for the [io.qalipsis.core.handshake.HandshakeResponse]s.
     */
    fun unsubscribeHandshakeResponse(vararg channelNames: DispatcherChannel)

    /**
     * Subscribes to the channels [channelNames] to consume the [Directive]s.
     */
    fun subscribeDirective(vararg channelNames: DispatcherChannel)

    /**
     * Closes the subscription to the channels [channelNames] for the [Directive]s.
     */
    fun unsubscribeDirective(vararg channelNames: DispatcherChannel)

    /**
     * Sends a [Directive] to the channel specified in [directive] or broadcast it when the channel is blank.
     */
    suspend fun publishDirective(directive: Directive)

    /**
     * Sends a [Directive] to the channel [channel].
     */
    suspend fun publishDirective(channel: DispatcherChannel, directive: Directive)

    /**
     * Sends a [Feedback] to the heads, on the feedback channel of the current campaign.
     */
    suspend fun publishFeedback(feedback: Feedback)

    /**
     * Sends a [Feedback] to the heads on [channel], such as a reply channel given by a directive out of a campaign.
     */
    suspend fun publishFeedback(channel: DispatcherChannel, feedback: Feedback)

    /**
     * Sends a [CampaignMetersFeedback] to the heads via the dedicated meters channel.
     */
    suspend fun publishMeterFeedback(feedback: CampaignMetersFeedback)

    /**
     * Sends a [HandshakeRequest] to the heads.
     */
    suspend fun publishHandshakeRequest(handshakeRequest: HandshakeRequest)

    /**
     * Sends a [Heartbeat] to the heads.
     */
    suspend fun publishHeartbeat(channel: DispatcherChannel, heartbeat: Heartbeat)

}