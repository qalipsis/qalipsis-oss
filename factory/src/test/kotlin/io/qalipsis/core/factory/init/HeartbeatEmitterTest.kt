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

import io.mockk.coVerify
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.orchestration.FactoryCampaignManager
import io.qalipsis.core.handshake.HandshakeResponse
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.relaxedMockk
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Duration

@WithMockk
internal class HeartbeatEmitterTest {

    @RelaxedMockK
    private lateinit var factoryChannel: FactoryChannel

    @MockK
    private lateinit var campaignManager: FactoryCampaignManager

    @RelaxedMockK
    private lateinit var factoryConfiguration: FactoryConfiguration

    @Test
    fun `given a running routine when the handshake is repeated then a single routine sends the heartbeats`() = runTest {
        // given
        every { campaignManager.runningCampaign } returns relaxedMockk { every { campaignKey } returns "" }
        val emitter = HeartbeatEmitter(factoryChannel, campaignManager, factoryConfiguration, backgroundScope)
        val response = HandshakeResponse("_handshake", "node-1", "unicast", "heartbeat", Duration.ofSeconds(10))

        // when
        emitter.notify(response)
        emitter.notify(response)
        advanceTimeBy(15_000)
        runCurrent()

        // then
        coVerify(exactly = 2) { factoryChannel.publishHeartbeat("heartbeat", any()) }
    }
}
