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

package io.qalipsis.core.head.factory

import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.micronaut.data.repository.kotlin.CoroutineCrudRepository
import io.qalipsis.api.context.NodeId
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.campaigns.RunningCampaign
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.handshake.HandshakeRequest
import io.qalipsis.core.handshake.HandshakeResponse
import io.qalipsis.core.head.jdbc.SelectorEntity
import io.qalipsis.core.head.jdbc.entity.CampaignFactoryEntity
import io.qalipsis.core.head.jdbc.entity.FactoryEntity
import io.qalipsis.core.head.jdbc.entity.FactoryStateEntity
import io.qalipsis.core.head.jdbc.entity.FactoryStateValue
import io.qalipsis.core.head.jdbc.entity.FactoryTagEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioEntity
import io.qalipsis.core.head.jdbc.repository.CampaignFactoryRepository
import io.qalipsis.core.head.jdbc.repository.CampaignRepository
import io.qalipsis.core.head.jdbc.repository.FactoryRepository
import io.qalipsis.core.head.jdbc.repository.FactoryStateRepository
import io.qalipsis.core.head.jdbc.repository.FactoryTagRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioRepository
import io.qalipsis.core.head.model.Factory
import io.qalipsis.core.head.security.TenantProvider
import io.qalipsis.core.heartbeat.Heartbeat
import jakarta.inject.Singleton
import java.time.Instant
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.count

/**
 * FactoryService implementation for persistence implementation of factory-specific data
 * FactoryRepository, FactoryTagRepository, FactoryStateRepository, ScenarioRepository, DirectedAcyclicGraphRepository, DirectedAcyclicGraphSelectorRepository
 * beans should be injected
 *
 * @author rklymenko
 */
@Singleton
@Requirements(
    Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE]),
    Requires(notEnv = [ExecutionEnvironments.TRANSIENT])
)
class ClusterFactoryService(
    private val factoryRepository: FactoryRepository,
    private val factoryTagRepository: FactoryTagRepository,
    private val factoryStateRepository: FactoryStateRepository,
    private val scenarioRepository: ScenarioRepository,
    private val campaignRepository: CampaignRepository,
    private val campaignFactoryRepository: CampaignFactoryRepository,
    private val tenantProvider: TenantProvider,
    private val scenarioDetailsUpdater: ScenarioDetailsUpdater,
) : FactoryService {

    /**
     * Creates and updates factory-specific information using handshakeRequest.
     */
    @LogInput
    override suspend fun register(
        actualNodeId: String,
        handshakeRequest: HandshakeRequest,
        handshakeResponse: HandshakeResponse
    ) {
        val tenantId = tenantProvider.findIdByReference(handshakeRequest.tenant)
        val existingFactory = saveFactory(tenantId, actualNodeId, handshakeRequest, handshakeResponse)
        scenarioDetailsUpdater.saveOrUpdateScenarios(
            handshakeRequest.tenant,
            handshakeRequest.scenarios,
            existingFactory
        )
    }

    override suspend fun getFactoryTenant(nodeId: NodeId): String {
        return factoryRepository.findTenantByNodeId(nodeId)!!
    }

    override suspend fun isNodeIdOwnedByAnotherTenant(tenant: String, nodeId: NodeId): Boolean =
        factoryRepository.findTenantByNodeId(nodeId)?.let { it != tenant } ?: false

    /**
     * Updates or saves factory and factory_selector entities using handshakeRequest
     */
    private suspend fun saveFactory(
        tenantId: Long,
        actualNodeId: String,
        handshakeRequest: HandshakeRequest,
        handshakeResponse: HandshakeResponse
    ) =
        (updateFactory(actualNodeId, handshakeRequest, handshakeResponse)
            ?: saveNewFactory(tenantId, actualNodeId, handshakeRequest, handshakeResponse))
            .also { factoryEntity ->
                // The state of the factory is changed to REGISTERED.
                val now = Instant.now()
                factoryStateRepository.save(
                    FactoryStateEntity(
                        factoryId = factoryEntity.id,
                        healthTimestamp = now,
                        latency = 0,
                        state = FactoryStateValue.REGISTERED
                    )
                )
            }

    /**
     * Updates existing factory using factory_selector entities from handshakeRequest
     */
    private suspend fun updateFactory(
        actualNodeId: String,
        handshakeRequest: HandshakeRequest,
        handshakeResponse: HandshakeResponse
    ) = factoryRepository.findByNodeIdIn(handshakeRequest.tenant, listOf(actualNodeId))
        .firstOrNull()?.also { entity ->
            // When the entity already exists, its tags are updated.
            mergeTags(factoryTagRepository, handshakeRequest.tags, entity.tags, entity.id)

            val updated = entity.copy(
                unicastChannel = handshakeResponse.unicastChannel,
                zone = handshakeRequest.zone?.takeUnless(String::isEmpty) ?: entity.zone,
                stepTypes = handshakeRequest.stepTypes.sorted(),
                // A restarted factory has a new key pair: the previous key no longer applies.
                publicKey = handshakeRequest.publicKey.takeUnless(String::isEmpty)
            )
            if (updated != entity) {
                factoryRepository.save(updated)
            }
        }

    /**
     * Methods merging tags of any kind.
     */
    private suspend fun <T : SelectorEntity<*>> mergeTags(
        repository: CoroutineCrudRepository<T, Long>,
        newTags: Map<String, String>,
        existingTags: Collection<T> = emptyList(),
        entityId: Long
    ) {
        val mutableNewTags = newTags.toMutableMap()
        val (remaining, toDelete) = existingTags.partition { it.key in newTags.keys }
        if (toDelete.isNotEmpty()) {
            repository.deleteAll(toDelete)
        }
        val toUpdate = remaining.filter { it.value != newTags[it.key] }
            .map { it.withValue(mutableNewTags.remove(it.key)!!) }
        if (toUpdate.isNotEmpty()) {
            repository.updateAll(toUpdate as List<T>).collect()
        }
        val toSave =
            mutableNewTags.filter { newSelector -> remaining.none { it.key == newSelector.key } }
                .map { (key, value) -> FactoryTagEntity(entityId, key, value) }
        if (toSave.isNotEmpty()) {
            repository.saveAll(toSave as Iterable<T>).collect()
        }
    }

    /**
     * Persists new factory and factory_selector entities
     */
    private suspend fun saveNewFactory(
        tenantId: Long,
        actualNodeId: String,
        handshakeRequest: HandshakeRequest,
        handshakeResponse: HandshakeResponse
    ): FactoryEntity {
        val factoryEntity = factoryRepository.save(
            FactoryEntity(
                nodeId = actualNodeId,
                registrationTimestamp = Instant.now(),
                registrationNodeId = handshakeRequest.nodeId,
                unicastChannel = handshakeResponse.unicastChannel,
                tenantId = tenantId,
                zone = handshakeRequest.zone,
                stepTypes = handshakeRequest.stepTypes.sorted(),
                publicKey = handshakeRequest.publicKey.takeUnless(String::isEmpty)
            )
        )
        if (handshakeRequest.tags.isNotEmpty()) {
            factoryTagRepository.saveAll(handshakeRequest.tags.map { (key, value) ->
                FactoryTagEntity(factoryEntity.id, key, value)
            }).count()
        }
        return factoryEntity
    }

    @LogInput
    override suspend fun notify(heartbeat: Heartbeat) {
        val factoryId = factoryRepository.findIdByNodeIdIn(heartbeat.tenant, listOf(heartbeat.nodeId)).firstOrNull()
        if (factoryId == null) {
            log.warn { "Ignoring the heartbeat of ${heartbeat.nodeId}, unknown as factory in the tenant ${heartbeat.tenant}" }
        } else {
            val latency = Instant.now().toEpochMilli() - heartbeat.timestamp.toEpochMilli()
            factoryStateRepository.save(
                FactoryStateEntity(
                    Instant.now(),
                    factoryId,
                    heartbeat.timestamp,
                    latency,
                    FactoryStateValue.valueOf(heartbeat.state.name)
                )
            )
        }
    }

    @LogInputAndOutput
    override suspend fun getAvailableFactoriesForScenarios(
        tenant: String,
        scenarioNames: Collection<String>
    ): Collection<Factory> {
        val scenarios = scenarioRepository.findActiveByName(tenant, scenarioNames)
        val scenarioNamesByFactories = scenarios.groupBy({ it.factoryId }, { it.name })
        val entities = factoryRepository.getAvailableFactoriesForScenarios(tenant, scenarioNames)
        val factories = entities.map { entity -> entity.toModel(scenarioNamesByFactories[entity.id]!!) }
        val supportedScenarios = entities.flatMapTo(mutableSetOf()) { scenarioNamesByFactories[it.id]!! }
        // The scenarios declared in a document that no available factory has can be built by the factories able to
        // build all their steps, the document being sent with the campaign.
        val declaredScenarios = scenarios.filter {
            it.name !in supportedScenarios && it.source == ScenarioSource.FILE && it.stepTypes.isNotEmpty()
        }
        if (declaredScenarios.isEmpty()) {
            return factories
        }
        val requiredStepTypes = declaredScenarios.flatMapTo(mutableSetOf()) { it.stepTypes }
        val declaredScenarioNames = declaredScenarios.map { it.name }.distinct()
        val factoryIds = entities.mapTo(mutableSetOf()) { it.id }
        val builders = factoryRepository.getAvailableFactories(tenant)
            .filter { it.id !in factoryIds && it.stepTypes.containsAll(requiredStepTypes) }
            .map { it.toModel(declaredScenarioNames) }
        return factories + builders
    }

    @LogInput
    override suspend fun lockFactories(runningCampaign: RunningCampaign, factories: Collection<NodeId>) {
        if (factories.isNotEmpty()) {
            val factoryIds = factoryRepository.findIdByNodeIdIn(factories)
            if (factoryIds.isNotEmpty()) {
                campaignRepository.findIdByTenantAndKeyAndEndIsNull(runningCampaign.tenant, runningCampaign.key)
                    ?.let { campaignId ->
                        campaignFactoryRepository.saveAll(factoryIds.map { CampaignFactoryEntity(campaignId, it) })
                            .count()
                    }
            }
        }
    }

    @LogInput
    override suspend fun releaseFactories(runningCampaign: RunningCampaign, factories: Collection<NodeId>) {
        if (factories.isNotEmpty()) {
            val factoryIds = factoryRepository.findIdByNodeIdIn(factories)
            if (factoryIds.isNotEmpty()) {
                campaignRepository.findIdByTenantAndKey(runningCampaign.tenant, runningCampaign.key)
                    ?.let { campaignId ->
                        campaignFactoryRepository.discard(campaignId, factoryIds)
                    }
            }
        }
    }

    /**
     * getAllScenarios method finds all active scenarios by given ids
     */
    override suspend fun getActiveScenarios(tenant: String, ids: Collection<String>) =
        scenarioRepository.findActiveByName(tenant, ids).map(ScenarioEntity::toModel)

    override suspend fun getAllActiveScenarios(tenant: String, sort: String?): Collection<ScenarioSummary> {
        return sort?.let {
            val sortProperty = sort.trim().split(":").first()
            val sortOrder = sort.trim().split(":").last()
            if ("desc" == sortOrder) {
                scenarioRepository.findAllActiveByTenantWithSorting(tenant, sortProperty).map(ScenarioEntity::toModel)
                    .reversed()
            } else {
                scenarioRepository.findAllActiveByTenantWithSorting(tenant, sortProperty).map(ScenarioEntity::toModel)
            }
        } ?: scenarioRepository.findAllActiveByTenantWithSorting(tenant, ScenarioEntity::name.name)
            .map(ScenarioEntity::toModel)
    }

    @LogInputAndOutput
    override suspend fun getFactoriesHealth(
        tenant: String,
        factories: Collection<NodeId>
    ): Collection<FactoryHealth> {
        return factoryRepository.getFactoriesHealth(tenant, factories)
    }

    private companion object {

        val log = logger()
    }
}
