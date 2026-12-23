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

package io.qalipsis.core.head.factory

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.qalipsis.core.head.jdbc.entity.TenantEntityForTest
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.campaigns.DirectedAcyclicGraphSummary
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.head.jdbc.entity.FactoryEntity
import io.qalipsis.core.head.jdbc.repository.DirectedAcyclicGraphRepository
import io.qalipsis.core.head.jdbc.repository.FactoryRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioRepository
import io.qalipsis.core.head.jdbc.repository.TenantRepositoryForTest
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import jakarta.inject.Inject
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Instant

internal class ScenarioDetailsUpdaterImplIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    private lateinit var scenarioDetailsUpdater: ScenarioDetailsUpdater

    @Inject
    private lateinit var scenarioRepository: ScenarioRepository

    @Inject
    private lateinit var dagRepository: DirectedAcyclicGraphRepository

    @Inject
    private lateinit var tenantRepository: TenantRepositoryForTest

    @Inject
    private lateinit var factoryRepository: FactoryRepository

    private lateinit var factory: FactoryEntity

    private val outline = ScenarioSummary(
        name = "uploaded",
        version = "hash-1",
        builtAt = Instant.now(),
        minionsCount = 1,
        directedAcyclicGraphs = emptyList(),
        source = ScenarioSource.FILE
    )

    @BeforeEach
    internal fun setup() = testDispatcherProvider.run {
        val tenant = tenantRepository.save(TenantEntityForTest("my-tenant"))
        factory = factoryRepository.save(
            FactoryEntity(
                nodeId = "_declared:my-tenant",
                registrationTimestamp = Instant.now(),
                registrationNodeId = "test",
                unicastChannel = "unicast-channel",
                tenantId = tenant.id
            )
        )
    }

    @AfterEach
    internal fun tearDown() = testDispatcherProvider.run {
        factoryRepository.deleteAll()
        tenantRepository.deleteAll()
    }

    @Test
    fun `should replace the details of a version saved again, without disabling it`() = testDispatcherProvider.run {
        // given
        val unverified = scenarioDetailsUpdater.saveNewVersion("my-tenant", outline, factory)

        // when
        val verified = scenarioDetailsUpdater.saveNewVersion(
            "my-tenant",
            outline.copy(directedAcyclicGraphs = listOf(DirectedAcyclicGraphSummary("dag", numberOfSteps = 2)), stepTypes = setOf("http")),
            factory
        )

        // then
        assertThat(verified.id).isEqualTo(unverified.id)
        val active = scenarioRepository.findActiveByName("my-tenant", listOf("uploaded"))
        assertThat(active.map { it.id }).containsExactly(unverified.id)
        assertThat(active.single().stepTypes.toList()).containsExactly("http")
        assertThat(dagRepository.findAll().toList().map { it.scenarioId to it.name }).containsExactly(unverified.id to "dag")
    }

    @Test
    fun `should enable again a former version saved again and disable the current one`() = testDispatcherProvider.run {
        // given
        val first = scenarioDetailsUpdater.saveNewVersion("my-tenant", outline, factory)
        val second = scenarioDetailsUpdater.saveNewVersion("my-tenant", outline.copy(version = "hash-2"), factory)

        // when
        val again = scenarioDetailsUpdater.saveNewVersion("my-tenant", outline, factory)

        // then
        assertThat(again.id).isEqualTo(first.id)
        assertThat(scenarioRepository.findActiveByName("my-tenant", listOf("uploaded")).map { it.id }).containsExactly(first.id)
        assertThat(scenarioRepository.findById(second.id)!!.enabled).isEqualTo(false)
    }
}
