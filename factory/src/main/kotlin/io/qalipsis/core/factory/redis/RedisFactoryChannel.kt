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

package io.qalipsis.core.factory.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.pubsub.api.reactive.RedisPubSubReactiveCommands
import io.micronaut.context.BeanProvider
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.sync.asSuspended
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.configuration.ExecutionConfiguration
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.configuration.RedisPubSubConfiguration
import io.qalipsis.core.directives.Directive
import io.qalipsis.core.directives.DispatcherChannel
import io.qalipsis.core.factory.campaign.Campaign
import io.qalipsis.core.factory.campaign.CampaignLifeCycleAware
import io.qalipsis.core.factory.communication.AbstractFactoryChannel
import io.qalipsis.core.factory.communication.SubscriberChannelRegistry
import io.qalipsis.core.feedbacks.CampaignManagementFeedback
import io.qalipsis.core.feedbacks.CampaignMetersFeedback
import io.qalipsis.core.feedbacks.Feedback
import io.qalipsis.core.handshake.HandshakeRequest
import io.qalipsis.core.heartbeat.Heartbeat
import jakarta.inject.Named
import jakarta.inject.Singleton
import org.slf4j.event.Level

@Singleton
@Requirements(
    Requires(env = [ExecutionEnvironments.FACTORY]),
    Requires(
        property = ExecutionConfiguration.DISTRIBUTED_STREAMING_PLATFORM_PROPERTY,
        value = "redis"
    )
)
@ExperimentalLettuceCoroutinesApi
class RedisFactoryChannel(
    @Named(RedisPubSubConfiguration.PUBLISHER_BEAN_NAME) private val publisherCommands: RedisPubSubReactiveCommands<String, ByteArray>,
    private val subscriber: BeanProvider<RedisSubscriber>,
    private val subscriberRegistry: SubscriberChannelRegistry,
    @Named(RedisPubSubConfiguration.SUBSCRIBER_BEAN_NAME) val subscriberCommands: RedisPubSubReactiveCommands<String, ByteArray>
) : AbstractFactoryChannel(subscriberRegistry.directiveRegistry), CampaignLifeCycleAware {

    override suspend fun init(campaign: Campaign) {
        currentDirectiveBroadcastChannel = campaign.broadcastChannel
        currentFeedbackChannel = campaign.feedbackChannel
        subscribeDirective(campaign.broadcastChannel)
    }

    override suspend fun close(campaign: Campaign) {
        unsubscribeDirective(campaign.broadcastChannel)
    }

    @LogInput(Level.DEBUG)
    override fun subscribeHandshakeResponse(vararg channelNames: DispatcherChannel) {
        val sub = subscriber.get()
        val relevantChannels = channelNames.toSet() - sub.subscribedHandshakeResponseChannels
        if (relevantChannels.isNotEmpty()) {
            sub.subscribedHandshakeResponseChannels += relevantChannels
            subscriberCommands.subscribe(*relevantChannels.toTypedArray()).toFuture().get()
        }
    }

    @LogInput(Level.DEBUG)
    override fun unsubscribeHandshakeResponse(vararg channelNames: DispatcherChannel) {
        val sub = subscriber.get()
        val relevantChannels = channelNames.toSet().intersect(sub.subscribedHandshakeResponseChannels)
        if (relevantChannels.isNotEmpty()) {
            sub.subscribedHandshakeResponseChannels -= relevantChannels
            subscriberCommands.unsubscribe(*relevantChannels.toTypedArray()).toFuture().get()
        }
    }

    @LogInput(Level.DEBUG)
    override fun subscribeDirective(vararg channelNames: DispatcherChannel) {
        val sub = subscriber.get()
        val relevantChannels = channelNames.toSet() - sub.subscribedDirectiveChannels
        if (relevantChannels.isNotEmpty()) {
            sub.subscribedDirectiveChannels += relevantChannels
            subscriberCommands.subscribe(*relevantChannels.toTypedArray()).toFuture().get()
        }
    }

    @LogInput(Level.DEBUG)
    override fun unsubscribeDirective(vararg channelNames: DispatcherChannel) {
        val sub = subscriber.get()
        val relevantChannels = channelNames.toSet().intersect(sub.subscribedDirectiveChannels)
        if (relevantChannels.isNotEmpty()) {
            sub.subscribedDirectiveChannels -= relevantChannels
            subscriberCommands.unsubscribe(*relevantChannels.toTypedArray()).toFuture().get()
        }
    }

    @LogInput(Level.DEBUG)
    override suspend fun publishDirective(channel: DispatcherChannel, directive: Directive) {
        log.debug { "Sending a directive to the channel $channel" }
        publisherCommands.publish(channel, subscriberRegistry.serializer.serialize(directive)).toFuture().asSuspended()
            .get()
    }

    @LogInput(Level.DEBUG)
    override suspend fun publishFeedback(feedback: Feedback) = publishFeedback(currentFeedbackChannel, feedback)

    @LogInput(Level.DEBUG)
    override suspend fun publishFeedback(channel: DispatcherChannel, feedback: Feedback) {
        if (feedback is CampaignManagementFeedback) {
            feedback.nodeId = subscriberRegistry.factoryConfiguration.nodeId
            feedback.tenant = subscriberRegistry.factoryConfiguration.tenant
        }
        publisherCommands.publish(channel, subscriberRegistry.serializer.serialize(feedback)).toFuture()
            .asSuspended().get()
    }

    @LogInput(Level.DEBUG)
    override suspend fun publishMeterFeedback(feedback: CampaignMetersFeedback) {
        publisherCommands.publish(METERS_CHANNEL, subscriberRegistry.serializer.serialize(feedback)).toFuture()
            .asSuspended().get()
    }

    @LogInput(Level.DEBUG)
    override suspend fun publishHandshakeRequest(handshakeRequest: HandshakeRequest) {
        publisherCommands.publish(
            subscriberRegistry.factoryConfiguration.handshake.requestChannel,
            subscriberRegistry.serializer.serialize(handshakeRequest)
        ).toFuture().asSuspended().get()
    }

    @LogInput(Level.DEBUG)
    override suspend fun publishHeartbeat(channel: DispatcherChannel, heartbeat: Heartbeat) {
        publisherCommands.publish(channel, subscriberRegistry.serializer.serialize(heartbeat)).toFuture().asSuspended()
            .get()
    }

    private companion object {

        val log = logger()
        const val METERS_CHANNEL = "meters"

    }
}