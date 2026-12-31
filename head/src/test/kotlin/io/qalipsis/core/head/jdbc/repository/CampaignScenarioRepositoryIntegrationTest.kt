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
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.containsOnly
import assertk.assertions.isDataClassEqualTo
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.prop
import com.qalipsis.core.head.jdbc.entity.TenantEntityForTest
import io.qalipsis.api.report.ExecutionStatus
import io.qalipsis.core.head.jdbc.entity.CampaignEntity
import io.qalipsis.core.head.jdbc.entity.CampaignScenarioEntity
import io.qalipsis.core.head.jdbc.entity.Defaults
import io.qalipsis.core.postgres.AbstractPostgreSQLTest
import io.qalipsis.test.coroutines.TestDispatcherProvider
import jakarta.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.toList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * @author Joël Valère
 */
internal class CampaignScenarioRepositoryIntegrationTest : AbstractPostgreSQLTest() {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    @Inject
    private lateinit var tenantRepository: TenantRepositoryForTest

    @Inject
    private lateinit var userRepository: UserRepositoryForTest

    @Inject
    private lateinit var campaignRepository: CampaignRepository

    @Inject
    private lateinit var campaignScenarioRepository: CampaignScenarioRepository

    private val campaignPrototype =
        CampaignEntity(
            key = "the-campaign-id",
            name = "This is my new campaign",
            speedFactor = 123.0,
            start = Instant.now().truncatedTo(ChronoUnit.MICROS) - Duration.ofSeconds(173),
            scheduledMinions = 12,
            end = Instant.now().truncatedTo(ChronoUnit.MICROS),
            result = ExecutionStatus.SUCCESSFUL,
            configurer = 1L // Default user.
        )

    @AfterEach
    fun tearDown() = testDispatcherProvider.run {
        campaignRepository.deleteAll()
        tenantRepository.deleteAll()
        kotlin.runCatching {
            val allButDefaultUsers = userRepository.findAll().filterNot { it.username == Defaults.USERNAME }.toList()
            if (allButDefaultUsers.isNotEmpty()) {
                userRepository.deleteAll(allButDefaultUsers)
            }
        }
    }

    @Test
    internal fun `should start the created scenario`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "my-tenant"))
        val campaign1 = campaignRepository.save(campaignPrototype.copy(key = "1", tenantId = tenant.id))
        val campaign2 = campaignRepository.save(campaignPrototype.copy(key = "2", tenantId = tenant.id))
        val openScenarioOnCampaign1 =
            campaignScenarioRepository.save(CampaignScenarioEntity(campaign1.id, "the-scenario", minionsCount = 231))
        val otherScenarioOnCampaign1 = campaignScenarioRepository.save(
            CampaignScenarioEntity(
                campaign1.id,
                "the-other-scenario",
                minionsCount = 231,
                scenarioVersion = "1.2"
            )
        )
        val openScenarioOnCampaign2 =
            campaignScenarioRepository.save(CampaignScenarioEntity(campaign2.id, "the-scenario", minionsCount = 231))

        // when
        val beforeCall = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val start = Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(12)
        delay(50) // Adds a delay because it happens that the time in the DB container is slightly in the past.
        campaignScenarioRepository.start("my-tenant", "1", "the-scenario", start)

        // then
        assertThat(campaignScenarioRepository.findById(openScenarioOnCampaign2.id)).isNotNull()
            .isDataClassEqualTo(openScenarioOnCampaign2)
        assertThat(campaignScenarioRepository.findById(otherScenarioOnCampaign1.id)).isNotNull()
            .isDataClassEqualTo(otherScenarioOnCampaign1)
        assertThat(campaignScenarioRepository.findById(openScenarioOnCampaign1.id)).isNotNull().all {
            prop(CampaignScenarioEntity::version).isGreaterThanOrEqualTo(beforeCall)
            prop(CampaignScenarioEntity::name).isEqualTo("the-scenario")
            prop(CampaignScenarioEntity::start).isEqualTo(start)
        }
    }

    @Test
    internal fun `should not start the started scenario`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "my-tenant"))
        val campaign1 = campaignRepository.save(campaignPrototype.copy(key = "1", tenantId = tenant.id))
        val closedScenarioOnCampaign1 = campaignScenarioRepository.save(
            CampaignScenarioEntity(
                campaign1.id,
                "the-scenario",
                start = Instant.now().truncatedTo(ChronoUnit.MICROS),
                minionsCount = 231
            )
        )

        // when
        val start = Instant.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(12)
        campaignScenarioRepository.start("my-tenant", "1", "the-scenario", start)

        // then
        assertThat(campaignScenarioRepository.findById(closedScenarioOnCampaign1.id)).isNotNull().all {
            prop(CampaignScenarioEntity::version).isEqualTo(closedScenarioOnCampaign1.version)
            prop(CampaignScenarioEntity::name).isEqualTo("the-scenario")
            prop(CampaignScenarioEntity::start).isNotNull().isNotEqualTo(start)
        }
    }

    @Test
    internal fun `should complete the open scenario`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "my-tenant"))
        val campaign1 = campaignRepository.save(campaignPrototype.copy(key = "1", tenantId = tenant.id))
        val campaign2 = campaignRepository.save(campaignPrototype.copy(key = "2", tenantId = tenant.id))
        val openScenarioOnCampaign1 =
            campaignScenarioRepository.save(CampaignScenarioEntity(campaign1.id, "the-scenario", minionsCount = 231))
        val otherScenarioOnCampaign1 = campaignScenarioRepository.save(
            CampaignScenarioEntity(
                campaign1.id,
                "the-other-scenario",
                minionsCount = 231
            )
        )
        val openScenarioOnCampaign2 =
            campaignScenarioRepository.save(CampaignScenarioEntity(campaign2.id, "the-scenario", minionsCount = 231))

        // when
        val beforeCall = Instant.now().truncatedTo(ChronoUnit.MICROS)
        delay(50) // Adds a delay because it happens that the time in the DB container is slightly in the past.
        campaignScenarioRepository.complete("my-tenant", "1", "the-scenario")

        // then
        assertThat(campaignScenarioRepository.findById(openScenarioOnCampaign2.id)).isNotNull()
            .isDataClassEqualTo(openScenarioOnCampaign2)
        assertThat(campaignScenarioRepository.findById(otherScenarioOnCampaign1.id)).isNotNull()
            .isDataClassEqualTo(otherScenarioOnCampaign1)
        assertThat(campaignScenarioRepository.findById(openScenarioOnCampaign1.id)).isNotNull().all {
            prop(CampaignScenarioEntity::version).isGreaterThanOrEqualTo(beforeCall)
            prop(CampaignScenarioEntity::name).isEqualTo("the-scenario")
            prop(CampaignScenarioEntity::end).isNotNull().isGreaterThanOrEqualTo(beforeCall)
        }
    }

    @Test
    internal fun `should not complete the already closed scenario`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "my-tenant"))
        val campaign1 = campaignRepository.save(campaignPrototype.copy(key = "1", tenantId = tenant.id))
        val closedScenarioOnCampaign1 = campaignScenarioRepository.save(
            CampaignScenarioEntity(
                campaign1.id,
                "the-scenario",
                end = Instant.now().truncatedTo(ChronoUnit.MICROS),
                minionsCount = 231
            )
        )

        // when
        val beforeCall = Instant.now().truncatedTo(ChronoUnit.MICROS)
        delay(50) // Adds a delay because it happens that the time in the DB container is slightly in the past.
        campaignScenarioRepository.complete("my-tenant", "1", "the-scenario")

        // then
        assertThat(campaignScenarioRepository.findById(closedScenarioOnCampaign1.id)).isNotNull().all {
            prop(CampaignScenarioEntity::version).isEqualTo(closedScenarioOnCampaign1.version)
            prop(CampaignScenarioEntity::name).isEqualTo("the-scenario")
            prop(CampaignScenarioEntity::end).isNotNull().isLessThanOrEqualTo(beforeCall)
        }
    }

    @Test
    internal fun `should return campaign scenario name by scenario patterns names and campaign keys`() =
        testDispatcherProvider.run {
            //given
            val tenant = tenantRepository.save(TenantEntityForTest(reference = "tenant-ref"))
            val tenant2 = tenantRepository.save(TenantEntityForTest(reference = "tenant-ref2"))
            val saved = campaignRepository.save(
                campaignPrototype.copy(
                    key = "key-1",
                    name = "campaign-1",
                    end = null,
                    tenantId = tenant.id
                )
            )
            val saved2 = campaignRepository.save(
                campaignPrototype.copy(
                    key = "key-2",
                    name = "campaign-2",
                    end = null,
                    tenantId = tenant.id
                )
            )
            val saved3 = campaignRepository.save(
                campaignPrototype.copy(
                    key = "key-3",
                    name = "campaign-3",
                    end = null,
                    tenantId = tenant.id
                )
            )
            campaignRepository.save(
                campaignPrototype.copy(
                    key = "key-4",
                    name = "campaign-4",
                    end = null,
                    tenantId = tenant2.id
                )
            )
            campaignScenarioRepository.save(CampaignScenarioEntity(saved.id, "the-scenario", minionsCount = 231))
            campaignScenarioRepository.save(CampaignScenarioEntity(saved.id, "SCENARIO-2", minionsCount = 232))
            campaignScenarioRepository.save(CampaignScenarioEntity(saved2.id, "scenario-3", minionsCount = 233))
            campaignScenarioRepository.save(CampaignScenarioEntity(saved3.id, "SCenaRIo", minionsCount = 234))

            //when + then
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%sce%"),
                    listOf("key-2")
                )
            ).containsOnly("scenario-3")
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%sce%"),
                    listOf("key-3", "key-2")
                )
            ).containsOnly("scenario-3", "SCenaRIo")
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%sce%"),
                    listOf("key-3", "key-2", "key-1")
                )
            ).containsOnly("scenario-3", "SCenaRIo", "SCENARIO-2", "the-scenario")
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("sce%"),
                    listOf("key-3", "key-2", "key-1")
                )
            ).containsOnly("scenario-3", "SCenaRIo", "SCENARIO-2")
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%rio-_"),
                    listOf("key-3", "key-2", "key-1")
                )
            ).containsOnly("scenario-3", "SCENARIO-2")
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%rio-_"),
                    listOf()
                )
            ).containsOnly()
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%rio-_"),
                    listOf("key-3")
                )
            ).isEmpty()
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    tenant.id,
                    listOf("%"),
                    listOf("key-3", "key-2", "key-1")
                )
            ).isNotEmpty()
            assertThat(
                campaignScenarioRepository.findNameByNamePatternsAndCampaignKeys(
                    -1,
                    listOf("%"),
                    listOf("key-3", "key-2", "key-1")
                )
            ).isEmpty()
        }

    @Test
    internal fun `should return campaign scenario name by campaign keys`() = testDispatcherProvider.run {
        //given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "tenant-ref"))
        val tenant2 = tenantRepository.save(TenantEntityForTest(reference = "tenant-ref2"))
        val saved = campaignRepository.save(
            campaignPrototype.copy(
                key = "key-1",
                name = "campaign-1",
                end = null,
                tenantId = tenant.id
            )
        )
        val saved2 = campaignRepository.save(
            campaignPrototype.copy(
                key = "key-2",
                name = "campaign-2",
                end = null,
                tenantId = tenant.id
            )
        )
        campaignRepository.save(
            campaignPrototype.copy(
                key = "key-4",
                name = "campaign-4",
                end = null,
                tenantId = tenant2.id
            )
        )
        campaignScenarioRepository.save(CampaignScenarioEntity(saved.id, "the-scenario", minionsCount = 231))
        campaignScenarioRepository.save(CampaignScenarioEntity(saved.id, "SCENARIO-2", minionsCount = 232))
        campaignScenarioRepository.save(CampaignScenarioEntity(saved2.id, "scenario-3", minionsCount = 233))
        campaignScenarioRepository.save(CampaignScenarioEntity(saved.id, "SCenaRIo", minionsCount = 234))

        //when + then
        assertThat(
            campaignScenarioRepository.findNameByCampaignKeys(
                tenant.id,
                listOf("key-1")
            )
        ).containsOnly("SCenaRIo", "SCENARIO-2", "the-scenario")
        assertThat(campaignScenarioRepository.findNameByCampaignKeys(tenant.id, listOf("key-2", "key-1"))).containsOnly(
            "scenario-3",
            "SCenaRIo",
            "SCENARIO-2",
            "the-scenario"
        )
        assertThat(
            campaignScenarioRepository.findNameByCampaignKeys(
                tenant.id,
                listOf("key-2")
            )
        ).containsOnly("scenario-3")
        assertThat(campaignScenarioRepository.findNameByCampaignKeys(-1, listOf("key-2"))).isEmpty()
    }

    @Test
    fun `findByCampaignIdIn should return scenarios for matching campaign ids`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "tenant-bulk"))
        val campaign1 = campaignRepository.save(campaignPrototype.copy(key = "bulk-1", tenantId = tenant.id))
        val campaign2 = campaignRepository.save(campaignPrototype.copy(key = "bulk-2", tenantId = tenant.id))
        val campaign3 = campaignRepository.save(campaignPrototype.copy(key = "bulk-3", tenantId = tenant.id))
        val scenario1 = campaignScenarioRepository.save(CampaignScenarioEntity(campaign1.id, "sc-1", minionsCount = 10))
        val scenario2 = campaignScenarioRepository.save(CampaignScenarioEntity(campaign2.id, "sc-2", minionsCount = 20))
        campaignScenarioRepository.save(CampaignScenarioEntity(campaign3.id, "sc-3", minionsCount = 30))

        // when
        val result = campaignScenarioRepository.findByCampaignIdIn(listOf(campaign1.id, campaign2.id))

        // then
        assertThat(result.map { it.id }).containsExactlyInAnyOrder(scenario1.id, scenario2.id)
    }

    @Test
    fun `findByCampaignIdIn should return empty collection when no ids match`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "tenant-bulk-empty"))
        val campaign = campaignRepository.save(campaignPrototype.copy(key = "bulk-empty-1", tenantId = tenant.id))
        campaignScenarioRepository.save(CampaignScenarioEntity(campaign.id, "sc-1", minionsCount = 10))

        // when
        val result = campaignScenarioRepository.findByCampaignIdIn(listOf(-1L, -2L))

        // then
        assertThat(result).isEmpty()
    }

    @Test
    fun `findByCampaignIdIn should return empty collection for empty input`() = testDispatcherProvider.run {
        // given
        val tenant = tenantRepository.save(TenantEntityForTest(reference = "tenant-bulk-empty-input"))
        val campaign = campaignRepository.save(campaignPrototype.copy(key = "bulk-empty-2", tenantId = tenant.id))
        campaignScenarioRepository.save(CampaignScenarioEntity(campaign.id, "sc-1", minionsCount = 10))

        // when
        val result = campaignScenarioRepository.findByCampaignIdIn(emptyList())

        // then
        assertThat(result).isEmpty()
    }
}