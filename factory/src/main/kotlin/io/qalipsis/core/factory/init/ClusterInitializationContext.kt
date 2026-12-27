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

package io.qalipsis.core.factory.init

import io.micronaut.context.annotation.Requires
import io.micronaut.core.annotation.Nullable
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.factory.configuration.CommunicationChannelConfiguration
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.handshake.HandshakeResponse
import jakarta.inject.Singleton


@Singleton
@Requires(env = [ExecutionEnvironments.FACTORY])
class ClusterInitializationContext(
    factoryConfiguration: FactoryConfiguration,
    communicationChannelConfiguration: CommunicationChannelConfiguration,
    factoryChannel: FactoryChannel,
    private val handshakeBlocker: HandshakeBlocker,
    @Nullable publicKeyProvider: FactoryPublicKeyProvider?,
) : InitializationContext(
    factoryConfiguration,
    communicationChannelConfiguration,
    factoryChannel,
    publicKeyProvider
) {

    @LogInput
    override suspend fun notify(response: HandshakeResponse) {
        log.debug { "A response was received" }
        super.notify(response)
        log.debug { "Releasing the handshake blocker" }
        handshakeBlocker.notifySuccessfulRegistration()
    }

    private companion object {
        val log = logger()
    }
}