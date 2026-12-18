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

package io.qalipsis.core.head.jdbc.repository

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.hasSize
import assertk.assertions.index
import assertk.assertions.isDataClassEqualTo
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.prop
import com.qalipsis.core.head.jdbc.entity.TenantEntityForTest
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.head.jdbc.entity.DirectedAcyclicGraphEntity
import io.qalipsis.core.head.jdbc.entity.FactoryEntity
import io.qalipsis.core.head.jdbc.entity.FactoryStateEntity
import io.qalipsis.core.head.jdbc.entity.FactoryStateValue
import io.qalipsis.core.head.jdbc.entity.ScenarioEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioParameterEntity
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.r2dbc.spi.R2dbcDataIntegrityViolationException
import jakarta.inject.Inject
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant

/**
 * @author rklymenko
 */
internal class ScenarioRepositoryIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    private lateinit var scenario: ScenarioEntity

    @Inject
    private lateinit var repository: ScenarioRepository

    @Inject
    private lateinit var dagRepository: DirectedAcyclicGraphRepository

    @Inject
    private lateinit var tenantRepository: TenantRepositoryForTest

    private val tenantPrototype = TenantEntityForTest("my-tenant")

    @BeforeEach
    internal fun setup(factoryRepository: FactoryRepository) = testDispatcherProvider.run {
        val savedTenant = tenantRepository.save(tenantPrototype.copy(reference = "hello"))
        val factory = factoryRepository.save(
            FactoryEntity(
                nodeId = "the-node",
                registrationTimestamp = Instant.now(),
                registrationNodeId = "test",
                unicastChannel = "unicast-channel",
                tenantId = savedTenant.id
            )
        )
        scenario = ScenarioEntity(
            factoryId = factory.id,
            scenarioName = "test",
            scenarioDescription = "my scenario",
            scenarioVersion = "0.1",
            builtAt = Instant.now(),
            defaultMinionsCount = 1
        )
    }

    @AfterEach
    internal fun tearDown(factoryRepository: FactoryRepository) = testDispatcherProvider.run {
        factoryRepository.deleteAll()
        tenantRepository.deleteAll()
    }

    @Test
    fun `should save a single scenario`() = testDispatcherProvider.run {
        // when
        val saved = repository.save(scenario.copy())

        // then
        assertThat(repository.findAll().toList()).hasSize(1)
        assertThat(repository.findById(saved.id)).isNotNull().isDataClassEqualTo(saved)
    }

    @Test
    fun `should delete only the disabled versions`() = testDispatcherProvider.run {
        // given
        val enabled = repository.save(scenario.copy(scenarioVersion = "2"))
        val disabled = repository.save(scenario.copy(scenarioVersion = "1", enabled = false))

        // when
        val deleted = repository.deleteDisabledByIdIn(listOf(enabled.id, disabled.id))

        // then
        assertThat(deleted).isEqualTo(1)
        assertThat(repository.findById(enabled.id)).isNotNull()
        assertThat(repository.findById(disabled.id)).isNull()
    }

    @Test
    fun `should save a scenario declared in a file with its parameters`() = testDispatcherProvider.run {
        // given
        val parameters = listOf(
            ScenarioParameterEntity("target.url", "string", required = false, defaultValue = "http://localhost"),
            ScenarioParameterEntity("api.token", "string", required = true, description = "Token", secret = true)
        )

        // when
        val saved = repository.save(
            scenario.copy(source = ScenarioSource.FILE, parameters = parameters, stepTypes = listOf("http", "log"))
        )

        // then
        assertThat(repository.findById(saved.id)).isNotNull().all {
            prop(ScenarioEntity::source).isEqualTo(ScenarioSource.FILE)
            prop(ScenarioEntity::parameters).isEqualTo(parameters)
            prop(ScenarioEntity::stepTypes).isEqualTo(listOf("http", "log"))
        }
    }

    @Test
    internal fun `should not save scenario on not-existing factory`() = testDispatcherProvider.run {
        assertThrows<R2dbcDataIntegrityViolationException> {
            repository.save(scenario.copy(factoryId = -1))
        }
    }

    @Test
    fun `should update the scenario`() = testDispatcherProvider.run {
        // given
        val saved = repository.save(scenario.copy())

        // when
        repository.update(saved.copy(defaultMinionsCount = 6254128))

        // then
        assertThat(repository.findById(saved.id)).isNotNull().all {
            prop(ScenarioEntity::defaultMinionsCount).isEqualTo(6254128)
            prop(ScenarioEntity::version).isNotNull().isGreaterThan(saved.version)
        }
    }

    @Test
    fun `should disable the scenario by ID`() = testDispatcherProvider.run {
        // given
        val saved = repository.save(scenario.copy())

        // when
        repository.deleteById(saved.id)

        // then
        assertThat(repository.findById(saved.id)!!.enabled).isFalse()
    }

    @Test
    fun `should disable the scenario by entity`() = testDispatcherProvider.run {
        // given
        val saved = repository.save(scenario.copy())

        // when
        repository.delete(saved)

        // then
        assertThat(repository.findById(saved.id)!!.enabled).isFalse()
    }


    @Test
    fun `should disable the scenario by entities`() = testDispatcherProvider.run {
        // given
        val saved = repository.save(scenario.copy())

        // when
        repository.deleteAll(listOf(saved))

        // then
        assertThat(repository.findById(saved.id)!!.enabled).isFalse()
    }

    @Test
    internal fun `should not save two scenarios with the same name and version on the same factory`() = testDispatcherProvider.run {
        repository.save(scenario.copy())
        assertThrows<R2dbcDataIntegrityViolationException> {
            repository.save(scenario.copy())
        }
    }

    @Test
    fun `should keep several versions of a scenario with the same name on the same factory`() = testDispatcherProvider.run {
        // given
        repository.save(scenario.copy(scenarioVersion = "1", enabled = false))

        // when
        repository.save(scenario.copy(scenarioVersion = "2"))

        // then
        assertThat(repository.findAll().toList().map { it.scenarioVersion to it.enabled }).containsOnly("1" to false, "2" to true)
        assertThrows<R2dbcDataIntegrityViolationException> {
            repository.save(scenario.copy(scenarioVersion = "2"))
        }
    }

    @Test
    internal fun `should save two scenarios with the same name on different factories`(factoryRepository: FactoryRepository) =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val factory = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = tenant.id
                )
            )

            // when
            repository.save(scenario.copy())
            repository.save(scenario.copy(factoryId = factory.id))

            // then
            assertThat(repository.findAll().toList()).hasSize(2)
        }

    @Test
    internal fun `should list the enabled scenarios for the provided names`(factoryRepository: FactoryRepository) =
        testDispatcherProvider.run {
            // given
            val tenant1 = tenantRepository.save(tenantPrototype.copy())
            val tenant2 = tenantRepository.save(tenantPrototype.copy(reference = "my-other-tenant"))
            val factory1 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = tenant1.id
                )
            )
            val factory2 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "any",
                    unicastChannel = "unicast-channel",
                    tenantId = tenant2.id
                )
            )
            repository.save(scenario.copy())
            val scenario2 = repository.save(scenario.copy(name = "another-name", factoryId = factory2.id))
            dagRepository.saveAll(
                listOf(
                    DirectedAcyclicGraphEntity(
                        scenarioId = scenario2.id,
                        name = "dag-A",
                        root = true,
                        singleton = false,
                        underLoad = true,
                        numberOfSteps = 13
                    )
                )
            ).toList()
            val scenario3 = repository.save(scenario.copy(factoryId = factory1.id))
            dagRepository.saveAll(
                listOf(
                    DirectedAcyclicGraphEntity(
                        scenarioId = scenario3.id,
                        name = "dag-1",
                        root = true,
                        singleton = false,
                        underLoad = true,
                        numberOfSteps = 13
                    ),
                    DirectedAcyclicGraphEntity(
                        scenarioId = scenario3.id,
                        name = "dag-2",
                        root = true,
                        singleton = false,
                        underLoad = true,
                        numberOfSteps = 13
                    )
                )
            ).toList()
            repository.save(scenario.copy(factoryId = factory2.id, enabled = false))

            // when + then
            assertThat(
                repository.findActiveByName("my-tenant", listOf("test", "another-name"))
            ).all {
                hasSize(1)
                index(0).all {
                    prop(ScenarioEntity::id).isEqualTo(scenario3.id)
                    prop(ScenarioEntity::dags).hasSize(2)
                }
            }
            assertThat(
                repository.findActiveByName("my-other-tenant", listOf("test", "another-name"))
            ).all {
                hasSize(1)
                index(0).all {
                    prop(ScenarioEntity::id).isEqualTo(scenario2.id)
                    prop(ScenarioEntity::dags).hasSize(1)
                }
            }
        }

    @Test
    internal fun `should list the enabled scenarios for the provided names with tenant reference`(factoryRepository: FactoryRepository) =
        testDispatcherProvider.run {
            // given
            val savedTenant1 = tenantRepository.save(tenantPrototype.copy())
            val savedTenant2 = tenantRepository.save(tenantPrototype.copy(reference = "new-qalipsis"))
            val factory1 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant1.id
                )
            )
            val factory2 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "any",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant2.id
                )
            )
            repository.save(scenario.copy())
            val scenario2 = repository.save(scenario.copy(factoryId = factory2.id, name = "another-name"))
            val scenario3 = repository.save(scenario.copy(factoryId = factory1.id))
            repository.save(scenario.copy(factoryId = factory2.id, enabled = false))

            // when + then
            assertThat(repository.findActiveByName("my-tenant", listOf("test")).map { it.id }).containsOnly(
                scenario3.id
            )
            assertThat(repository.findActiveByName("new-qalipsis", listOf("another-name")).map { it.id }).containsOnly(
                scenario2.id
            )
        }

    @Test
    internal fun `should list the scenarios of the provided factory with tenant reference`(factoryRepository: FactoryRepository) =
        testDispatcherProvider.run {
            // given
            val savedTenant = tenantRepository.save(tenantPrototype.copy())
            val factory = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant.id
                )
            )
            val scenario1 = repository.save(scenario.copy())
            repository.save(scenario.copy(name = "another-name"))
            val scenario3 = repository.save(scenario.copy(factoryId = factory.id))

            // when + then
            assertThat(repository.findByFactoryId("my-tenant", scenario1.factoryId)).isEmpty()
            assertThat(
                repository.findByFactoryId("my-tenant", factory.id).map { it.id }).containsOnly(scenario3.id)
        }

    @Test
    fun `should list the scenarios of the provided factory with tenant reference and different tenants aren't mixed up`(
        factoryRepository: FactoryRepository
    ) =
        testDispatcherProvider.run {
            // given
            val savedTenant = tenantRepository.save(tenantPrototype.copy())
            val savedTenant2 = tenantRepository.save(tenantPrototype.copy(reference = "qalipsis-2"))
            val factory = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant.id
                )
            )
            val factory2 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant2.id
                )
            )

            val scenario1 = repository.save(scenario.copy(factoryId = factory.id))
            val scenario2 = repository.save(scenario.copy(factoryId = factory2.id))

            // when + then
            assertThat(repository.findByFactoryId("my-tenant", scenario2.factoryId)).isEmpty()
            assertThat(repository.findByFactoryId("qalipsis-2", scenario1.factoryId)).isEmpty()
            assertThat(
                repository.findByFactoryId("my-tenant", factory.id).map { it.id }).containsOnly(scenario1.id)
            assertThat(
                repository.findByFactoryId("qalipsis-2", factory2.id).map { it.id }).containsOnly(scenario2.id)
        }


    @Test
    internal fun `should delete the scenarios attached to a deleted factory`(factoryRepository: FactoryRepository) =
        testDispatcherProvider.run {
            // given
            val tenant = tenantRepository.save(tenantPrototype.copy())
            val factory = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = tenant.id
                )
            )
            repository.save(scenario.copy(factoryId = factory.id))
            val scenario = repository.save(scenario.copy(name = "another-name"))
            repository.save(scenario.copy(factoryId = factory.id))

            // when
            factoryRepository.deleteById(factory.id)

            // then
            assertThat(repository.findAll().map { it.id }.toList()).containsOnly(scenario.id)
        }

    @Test
    internal fun `should list the enabled scenarios on active factories with tenant reference`(
        factoryRepository: FactoryRepository,
        factoryStateRepository: FactoryStateRepository
    ) =
        testDispatcherProvider.run {
            // given
            val savedTenant1 = tenantRepository.save(tenantPrototype.copy(reference = "new"))
            val savedTenant2 = tenantRepository.save(tenantPrototype.copy(reference = "new-qalipsis"))
            val factory1 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant1.id
                )
            )
            val factory2 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "any",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant2.id
                )
            )
            factoryStateRepository.saveAll(
                listOf(
                    FactoryStateEntity(
                        factoryId = factory1.id,
                        healthTimestamp = Instant.now() - Duration.ofSeconds(110),
                        latency = 654,
                        state = FactoryStateValue.IDLE
                    ),
                    FactoryStateEntity(
                        factoryId = factory2.id,
                        healthTimestamp = Instant.now(),
                        latency = 123,
                        state = FactoryStateValue.IDLE
                    )
                )
            ).count()

            repository.save(scenario.copy(factoryId = factory1.id, defaultMinionsCount = 3, name = "one"))
            val scenario2 = repository.save(scenario.copy(factoryId = factory2.id, name = "four"))
            repository.save(scenario.copy(factoryId = factory1.id, name = "three"))
            repository.save(scenario.copy(factoryId = factory1.id, defaultMinionsCount = 5, name = "two"))
            val scenario5 = repository.save(scenario.copy(factoryId = factory2.id, name = "another-name"))

            // when + then
            val result2 = repository.findAllActiveByTenantWithSorting("new-qalipsis", "name").map { it.id }
            assertThat(result2).containsOnly(scenario2.id, scenario5.id)
            assertThat(result2.get(0)).isEqualTo(scenario5.id)
            assertThat(result2.get(1)).isEqualTo(scenario2.id)
        }


    @Test
    internal fun `should list the enabled scenarios on factories with tenant reference`(
        factoryRepository: FactoryRepository,
        factoryStateRepository: FactoryStateRepository
    ) =
        testDispatcherProvider.run {
            // given
            val savedTenant1 = tenantRepository.save(tenantPrototype.copy(reference = "new"))
            val savedTenant2 = tenantRepository.save(tenantPrototype.copy(reference = "new-qalipsis"))
            val factory1 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "test",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant1.id
                )
            )
            val factory2 = factoryRepository.save(
                FactoryEntity(
                    nodeId = "the-other-node" + Math.random(),
                    registrationTimestamp = Instant.now(),
                    registrationNodeId = "any",
                    unicastChannel = "unicast-channel",
                    tenantId = savedTenant2.id
                )
            )

            repository.save(scenario.copy(factoryId = factory2.id, name = "four"))
            val scenario4 =
                repository.save(scenario.copy(factoryId = factory1.id, defaultMinionsCount = 5, name = "two"))
            repository.save(scenario.copy(factoryId = factory2.id, name = "another-name"))
            val scenario3 = repository.save(scenario.copy(factoryId = factory1.id, name = "three"))
            val scenario1 =
                repository.save(scenario.copy(factoryId = factory1.id, defaultMinionsCount = 3, name = "one"))

            // when + then
            assertThat(repository.findByTenantWithSorting("new", "name")).all {
                hasSize(3)
                containsExactly(scenario1, scenario3, scenario4)
            }
        }
}