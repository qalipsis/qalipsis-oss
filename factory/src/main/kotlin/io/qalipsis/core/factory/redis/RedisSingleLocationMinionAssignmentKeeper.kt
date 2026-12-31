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

import com.google.common.collect.HashBasedTable
import com.google.common.collect.Table
import io.aerisconsulting.catadioptre.KTestable
import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.KeyScanCursor
import io.lettuce.core.MapScanCursor
import io.lettuce.core.ScanArgs
import io.lettuce.core.ValueScanCursor
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.coroutines.RedisHashCoroutinesCommands
import io.lettuce.core.api.coroutines.RedisKeyCoroutinesCommands
import io.lettuce.core.api.coroutines.RedisScriptingCoroutinesCommands
import io.lettuce.core.api.coroutines.RedisSetCoroutinesCommands
import io.micronaut.context.annotation.Requirements
import io.micronaut.context.annotation.Requires
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.DirectedAcyclicGraphName
import io.qalipsis.api.context.MinionId
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.executionprofile.MinionsStartingLine
import io.qalipsis.api.logging.LoggerHelper.logger
import io.qalipsis.core.annotations.LogInput
import io.qalipsis.core.annotations.LogInputAndOutput
import io.qalipsis.core.campaigns.FactoryScenarioAssignment
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.factory.campaign.Campaign
import io.qalipsis.core.factory.campaign.CampaignLifeCycleAware
import io.qalipsis.core.factory.configuration.CommunicationChannelConfiguration
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.orchestration.CampaignCompletionState
import io.qalipsis.core.factory.orchestration.LocalAssignmentStore
import io.qalipsis.core.factory.orchestration.MinionAssignmentKeeper
import io.qalipsis.core.factory.orchestration.ScenarioRegistry
import io.qalipsis.core.factory.orchestration.rootDagUnderLoad
import jakarta.inject.Singleton
import kotlinx.coroutines.withTimeout
import org.slf4j.event.Level
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * [MinionAssignmentKeeper] for cluster-distributed minions, where each minion completely executes in a unique
 * factory.
 *
 * @author Eric Jessé
 */
@ExperimentalLettuceCoroutinesApi
@Singleton
@Requirements(
    Requires(beans = [StatefulRedisConnection::class]),
    Requires(env = [ExecutionEnvironments.FACTORY]),
    Requires(notEnv = [ExecutionEnvironments.SINGLE_FACTORY]),
    Requires(property = "factory.assignment.strategy", value = "single-location")
)
class RedisSingleLocationMinionAssignmentKeeper(
    private val factoryConfiguration: FactoryConfiguration,
    private val scenarioRegistry: ScenarioRegistry,
    private val communicationChannelConfiguration: CommunicationChannelConfiguration,
    redisScriptingCommands: RedisScriptingCoroutinesCommands<String, String>,
    private val redisSetCommands: RedisSetCoroutinesCommands<String, String>,
    private val redisHashCommands: RedisHashCoroutinesCommands<String, String>,
    private val redisKeyCommands: RedisKeyCoroutinesCommands<String, String>,
    private val localAssignmentStore: LocalAssignmentStore
) : MinionAssignmentKeeper, CampaignLifeCycleAware {

    /**
     * Script to register the minions.
     */
    private val minionRegistrationScript = RedisScript(redisScriptingCommands, "/redis/register-minions.lua")

    /**
     * Script to assign the minions.
     */
    private val minionAssignmentScript = RedisScript(redisScriptingCommands, "/redis/minion-assignment-for-single-location-minion.lua")

    /**
     * Script to schedule the minions of a scenario.
     */
    private val minionSchedulingScript = RedisScript(redisScriptingCommands, "/redis/schedule-minion.lua")

    /**
     * Script to process the completion of a minions on DAGs.
     */
    private val minionCompletionScript = RedisScript(redisScriptingCommands, "/redis/minion-dag-completion.lua")

    /**
     * Script to process the definitive completion of a minion.
     */
    private val minionFinalCompletionScript = RedisScript(redisScriptingCommands, "/redis/minion-final-completion.lua")

    /**
     * Maximal counts of minions that can be assigned to each scenario.
     */
    @KTestable
    protected val maxMinionsCountsByScenario = ConcurrentHashMap<ScenarioName, Int>()

    /**
     * Cache of the scenario schedules in the current company.
     */
    private val scenarioSchedules = ConcurrentHashMap<ScenarioName, Map<Long, Collection<MinionId>>>()

    /**
     * Count of minions under load effectively assigned to this factory, for each scenario.
     */
    protected val assignedMinionsUnderLoadCounts = ConcurrentHashMap<ScenarioName, Int>()

    /**
     * Counts of DAGs assigned to this factory for each of its minions. Since a minion is entirely executed by a
     * unique factory, its completion is verified locally, without any call to the shared registry.
     */
    private val scheduledDagsCountsByMinion = ConcurrentHashMap<MinionId, Int>()

    /**
     * Counts of DAGs remaining to execute for each minion assigned to this factory.
     */
    private val remainingDagsCountsByMinion = ConcurrentHashMap<MinionId, AtomicInteger>()

    /**
     * Minions assigned to this factory that are not under load, hence that do not count in the completion of
     * their scenario.
     */
    private val singletonMinions = ConcurrentHashMap.newKeySet<MinionId>()

    init {
        log.debug { "Using the RedisSingleLocationMinionAssignmentKeeper to assign the minions" }
    }

    override suspend fun close(campaign: Campaign) {
        maxMinionsCountsByScenario.clear()
        scenarioSchedules.clear()
        assignedMinionsUnderLoadCounts.clear()
        clearLocalCompletionStates()
        localAssignmentStore.reset()
    }

    @LogInput(Level.DEBUG)
    override suspend fun assignFactoryDags(
        campaignKey: CampaignKey,
        assignments: Collection<FactoryScenarioAssignment>
    ) = assignFactoryDags(campaignKey, assignments, factoryConfiguration.nodeId)

    /**
     * Factory-configurable version of [assignFactoryDags] for testing purpose.
     */
    protected suspend fun assignFactoryDags(
        campaignKey: CampaignKey,
        assignments: Collection<FactoryScenarioAssignment>,
        factoryNodeId: String
    ) {
        localAssignmentStore.reset()
        assignments.forEach { (scenarioName, dagIds, maxMinionsCount) ->
            maxMinionsCountsByScenario[scenarioName] = maxMinionsCount
            val keyForFactoryAssignment = buildRedisKeyPrefix(campaignKey, scenarioName) + factoryNodeId
            redisSetCommands.sadd(keyForFactoryAssignment, *dagIds.toTypedArray())
        }
    }

    /**
     * Creates the common prefix of all the keys used in the assignment process.
     */
    protected fun buildRedisKeyPrefix(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName
    ) = buildRedisKeyPrefix(campaignKey) + "$scenarioName:"

    /**
     * Creates the common prefix of all the keys used in the assignment process.
     *
     * A Hash tag is used in the key prefix to locate all the values related to the same campaign.
     */
    protected fun buildRedisKeyPrefix(
        campaignKey: CampaignKey
    ) = "{$campaignKey}-assignment:"

    @LogInputAndOutput
    override suspend fun registerMinionsToAssign(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        dagIds: Collection<DirectedAcyclicGraphName>,
        minionIds: Collection<MinionId>,
        underLoad: Boolean
    ) {
        val campaignRelatedKeyPrefix = buildRedisKeyPrefix(campaignKey)
        val scenarioRelatedKeyPrefix = buildRedisKeyPrefix(campaignKey, scenarioName)

        // Create the set with the minions to register.
        val minionsToRegisterSet = scenarioRelatedKeyPrefix + Math.random()
        redisSetCommands.sadd(minionsToRegisterSet, *minionIds.toTypedArray())

        val unassignedMinionsSetKey = scenarioRelatedKeyPrefix + UNASSIGNED_MINIONS
        val underLoadMinionsSetKey = scenarioRelatedKeyPrefix + UNDERLOAD_MINIONS
        val keyPrefixForUnassignedDags = scenarioRelatedKeyPrefix + MINION_UNASSIGNED_DAGS_PREFIX
        val countersHashKey = campaignRelatedKeyPrefix + CAMPAIGN_COUNTERS
        val singletonsHashKey = campaignRelatedKeyPrefix + SINGLETON_REGISTRY
        val singletonMinionsHash = scenarioRelatedKeyPrefix + SINGLETON_MINIONS
        try {
            minionRegistrationScript.execute(
                listOf(
                    minionsToRegisterSet,
                    unassignedMinionsSetKey,
                    underLoadMinionsSetKey,
                    keyPrefixForUnassignedDags,
                    countersHashKey,
                    singletonsHashKey,
                    singletonMinionsHash
                ),
                scenarioName, dagIds.joinToString(separator = ","), "$underLoad"
            )
        } finally {
            redisKeyCommands.unlink(minionsToRegisterSet)
        }
    }

    @LogInput(Level.DEBUG)
    override suspend fun getIdsOfMinionsUnderLoad(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName
    ): Collection<MinionId> {
        val minionsUnderloadKey = buildRedisKeyPrefix(campaignKey, scenarioName) + UNDERLOAD_MINIONS
        val minionsIds = mutableListOf<MinionId>()
        var scanResult: ValueScanCursor<String>? = null
        do {
            scanResult = scanResult?.let { redisSetCommands.sscan(minionsUnderloadKey, it) }
                ?: redisSetCommands.sscan(minionsUnderloadKey)

            scanResult?.let { minionsIds += it.values }
        } while (scanResult?.isFinished != true)
        return minionsIds
    }

    @LogInputAndOutput(Level.DEBUG)
    override suspend fun countMinionsUnderLoad(campaignKey: CampaignKey, scenarioName: ScenarioName): Int {
        val minionsUnderloadKey = buildRedisKeyPrefix(campaignKey, scenarioName) + UNDERLOAD_MINIONS
        return redisSetCommands.scard(minionsUnderloadKey)?.toInt() ?: 0
    }

    @LogInput(Level.DEBUG)
    override suspend fun completeUnassignedMinionsRegistration(campaignKey: CampaignKey, scenarioName: ScenarioName) {
        // Updates the number active scenarios in the campaign.
        val countersHashKey = buildRedisKeyPrefix(campaignKey) + CAMPAIGN_COUNTERS
        redisHashCommands.hincrby(countersHashKey, SCENARIOS_COUNT_FIELD, 1)
    }

    @LogInputAndOutput
    override suspend fun assign(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName
    ) = assign(
        campaignKey,
        scenarioName,
        factoryConfiguration.nodeId,
        communicationChannelConfiguration.unicastChannel,
        maxMinionsCountsByScenario[scenarioName]!!
    )

    /**
     * Factory-configurable version of [assign] for testing purpose.
     */
    @Suppress("UNCHECKED_CAST")
    protected suspend fun assign(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        factoryNodeId: String,
        factoryChannelName: String,
        maximalMinionsCount: Int
    ): Map<MinionId, Collection<DirectedAcyclicGraphName>> {
        val allKeysPrefix = buildRedisKeyPrefix(campaignKey, scenarioName)
        val rootDag = scenarioRegistry[scenarioName]!!.rootDagUnderLoad
        val keyPrefixForUnassignedDags = allKeysPrefix + MINION_UNASSIGNED_DAGS_PREFIX
        val keyPrefixForUnassignedMinions = allKeysPrefix + UNASSIGNED_MINIONS
        val keyPrefixForAssignedDags = allKeysPrefix + MINION_ASSIGNED_DAGS_PREFIX
        val keyForRootFactoryOwnersHash = allKeysPrefix + MINION_ROOT_FACTORY_CHANNEL_NAME

        val assignments = mutableMapOf<String, List<String>>()
        var evaluatedMinionsCount: Long
        val minionsUnderLoad = getIdsOfMinionsUnderLoad(campaignKey, scenarioName).toSet()
        log.trace { "Minions under load for campaign $campaignKey and scenario $scenarioName: $minionsUnderLoad" }
        var assignedUnderLoad = 0
        withTimeout(factoryConfiguration.assignment.timeout.toMillis()) {
            val assignedSingletonMinions = assignSingletonMinions(allKeysPrefix + SINGLETON_MINIONS)
            val evaluationBatchSize = "${factoryConfiguration.assignment.evaluationBatchSize}"
            do {
                val assignedMinions = minionAssignmentScript.execute(
                    listOf(keyPrefixForUnassignedMinions, keyForRootFactoryOwnersHash),
                    factoryChannelName,
                    rootDag,
                    evaluationBatchSize,
                    keyPrefixForUnassignedDags,
                    keyPrefixForAssignedDags,
                    "${maximalMinionsCount - assignedUnderLoad}"
                )
                // Number of minions that were evaluated for assignment. When it is 0, it means that all the minions
                // were assigned.
                evaluatedMinionsCount = assignedMinions[1] as Long

                // Actual assignments to add to the local factory, identifier by a succession of minion IDs / list of DAGs.
                val newlyAssignedMinions = (assignedMinions[3] as List<*>).windowed(2, 2).associate {
                    val minionId = it[0] as String
                    val dags = it[1] as List<String>
                    minionId to dags
                }
                log.trace { "Newly assigned minions: $newlyAssignedMinions" }

                // Counts the assigned under load to respect the limit, the singletons being ignored here.
                assignedUnderLoad += newlyAssignedMinions.keys.intersect(minionsUnderLoad).size

                assignments += newlyAssignedMinions
            } while (evaluatedMinionsCount > 0 && assignedUnderLoad < maximalMinionsCount)

            assignments += assignedSingletonMinions
        }

        assignedMinionsUnderLoadCounts[scenarioName] = assignedUnderLoad
        assignments.forEach { (minionId, dags) ->
            scheduledDagsCountsByMinion[minionId] = dags.size
            remainingDagsCountsByMinion[minionId] = AtomicInteger(dags.size)
            if (minionId !in minionsUnderLoad) {
                singletonMinions += minionId
            }
        }
        if (log.isTraceEnabled) {
            log.trace { "Assignment of factory $factoryNodeId for campaign $campaignKey and scenario $scenarioName ($assignedUnderLoad minions under load of ${assignments.size} minions assigned): $assignments" }
        } else if (log.isDebugEnabled) {
            log.debug { "${assignments.size} minions assigned to factory $factoryNodeId for campaign $campaignKey and scenario $scenarioName, among which $assignedUnderLoad are under load" }
        }

        localAssignmentStore.save(scenarioName, assignments)
        return assignments
    }

    @LogInputAndOutput
    override suspend fun countAssignedMinionsUnderLoad(campaignKey: CampaignKey, scenarioName: ScenarioName) =
        assignedMinionsUnderLoadCounts[scenarioName] ?: 0

    /**
     * Assigns all the minions to the current factory.
     */
    @Suppress("UNCHECKED_CAST")
    private suspend fun assignSingletonMinions(
        singletonMinionsHash: String
    ): Map<String, List<String>> {
        val result = mutableMapOf<String, List<String>>()
        redisHashCommands.hgetall(singletonMinionsHash).collect {
            result[it.key] = it.value.split(',')
        }
        return result
    }

    @LogInput
    override suspend fun schedule(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        startingLines: Collection<MinionsStartingLine>
    ) {
        val keysForStartingLinesHash = buildRedisKeyPrefix(campaignKey, scenarioName) + "minion:starting-lines"

        // Group all the starting lines by offsets to ensure their uniqueness.
        val collapsedStartingLines = startingLines.groupBy { "${it.offsetMs}" }
            .mapValues { "${it.value.sumOf { it.count }}" }.toList()

        // Saves all the starting lines into a Redis hash.
        collapsedStartingLines.windowed(400, 400, true).forEach { sl ->
            redisHashCommands.hmset(keysForStartingLinesHash, sl.toMap())
        }

        val schedulingResult = minionSchedulingScript.execute(listOf(buildRedisKeyPrefix(campaignKey, scenarioName)))
        log.debug { "Result of the scheduling: $schedulingResult" }
        val unscheduledMinionsCount = schedulingResult[3] as Long
        if (unscheduledMinionsCount > 0) {
            log.error { "$unscheduledMinionsCount minions of the scenario $scenarioName could not be scheduled for the campaign $campaignKey and will not be executed" }
        }
    }

    @LogInput
    override suspend fun readSchedulePlan(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName
    ): Map<Long, Collection<MinionId>> {
        return scenarioSchedules[scenarioName] ?: kotlin.run {
            val schedulePlan =
                readSchedulePlan(campaignKey, scenarioName, communicationChannelConfiguration.unicastChannel)
            scenarioSchedules[scenarioName] = schedulePlan
            schedulePlan
        }
    }

    @LogInput
    suspend fun readSchedulePlan(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        factoryChannel: String
    ): Map<Long, Collection<MinionId>> {
        val scheduleMinionsHashKey = buildRedisKeyPrefix(
            campaignKey,
            scenarioName
        ) + "minion:scheduled-by-factory:" + factoryChannel
        val scanArgs = ScanArgs().limit(500)
        var scanResult: MapScanCursor<String, String>? = null

        val scheduledMinions = mutableMapOf<Long, MutableSet<MinionId>>()
        do {
            scanResult = scanResult?.let { redisHashCommands.hscan(scheduleMinionsHashKey, it, scanArgs) }
                ?: redisHashCommands.hscan(scheduleMinionsHashKey, scanArgs)

            scanResult?.map?.mapValues { it.value.toLong() }?.forEach { (minionId, offsetMs) ->
                scheduledMinions.computeIfAbsent(offsetMs) { mutableSetOf() } += minionId
            }
        } while (scanResult?.isFinished != true)
        redisKeyCommands.unlink(scheduleMinionsHashKey)

        return scheduledMinions
    }

    /**
     * Verifies the completion of the minion locally, since all its DAGs are executed by this factory. The shared
     * registry is only contacted when the minion is definitely complete, hence never while it is replayed: this
     * keeps the latency between the factory and the registry out of the execution loop of the minions.
     */
    @LogInputAndOutput
    override suspend fun executionComplete(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        minionId: MinionId,
        dagIds: Collection<DirectedAcyclicGraphName>,
        mightRestart: Boolean
    ): CampaignCompletionState {
        val remainingDagsCount = remainingDagsCountsByMinion[minionId]
        // When the minion is not locally known, the shared registry remains the only source of truth.
        if (remainingDagsCount == null) {
            return executionCompleteRemotely(campaignKey, scenarioName, minionId, dagIds, mightRestart)
        }

        val state = CampaignCompletionState()
        if (minionId in singletonMinions) {
            // A singleton minion is complete once all its DAGs are complete, it does not affect the completion of
            // the scenario. It is only reported complete once, when its last DAG completes.
            val remainingDags = remainingDagsCount.addAndGet(-dagIds.size)
            state.minionComplete = remainingDags <= 0 && remainingDags + dagIds.size > 0
        } else if (remainingDagsCount.addAndGet(-dagIds.size) <= 0) {
            state.minionComplete = true
            if (mightRestart) {
                // The remaining DAGs are reset to the originally scheduled ones.
                remainingDagsCount.set(scheduledDagsCountsByMinion[minionId] ?: dagIds.size)
            } else {
                val completionsFlags = minionFinalCompletionScript.execute(
                    listOf(
                        buildRedisKeyPrefix(campaignKey) + CAMPAIGN_COUNTERS,
                        buildRedisKeyPrefix(campaignKey, scenarioName) + MINION_ASSIGNED_DAGS_PREFIX + minionId,
                        buildRedisKeyPrefix(campaignKey) + SINGLETON_REGISTRY
                    ),
                    scenarioName
                )
                state.scenarioComplete = (completionsFlags[1] as Number).toInt() > 0
                state.campaignComplete = (completionsFlags[3] as Number).toInt() > 0
                scheduledDagsCountsByMinion -= minionId
                remainingDagsCountsByMinion -= minionId
                if (state.campaignComplete) {
                    clearLocalCompletionStates()
                    localAssignmentStore.reset()
                    cleanCampaignKeys(campaignKey)
                }
            }
        }
        log.trace { "$state" }
        return state
    }

    /**
     * Verifies the completion of the minion, its scenario and the campaign in the shared registry, which is
     * required when the DAGs of the minion are distributed over several factories.
     */
    protected suspend fun executionCompleteRemotely(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        minionId: MinionId,
        dagIds: Collection<DirectedAcyclicGraphName>,
        mightRestart: Boolean
    ): CampaignCompletionState {
        val singletonsHashKey = buildRedisKeyPrefix(campaignKey) + SINGLETON_REGISTRY
        val countersHashKey = buildRedisKeyPrefix(campaignKey) + CAMPAIGN_COUNTERS
        val keyForAssignedDags =
            buildRedisKeyPrefix(campaignKey, scenarioName) + MINION_ASSIGNED_DAGS_PREFIX + minionId
        val completionsFlags = minionCompletionScript.execute(
            listOf(singletonsHashKey, countersHashKey, keyForAssignedDags),
            scenarioName, minionId, "${dagIds.size}", "$mightRestart"
        )
        val state = CampaignCompletionState()
        state.minionComplete = (completionsFlags[1] as Number).toInt() > 0
        state.scenarioComplete = (completionsFlags[3] as Number).toInt() > 0
        state.campaignComplete = (completionsFlags[5] as Number).toInt() > 0
        if (state.campaignComplete) {
            localAssignmentStore.reset()
            cleanCampaignKeys(campaignKey)
        }
        log.trace { "$state" }
        return state
    }

    private fun clearLocalCompletionStates() {
        scheduledDagsCountsByMinion.clear()
        remainingDagsCountsByMinion.clear()
        singletonMinions.clear()
    }

    @LogInputAndOutput
    override suspend fun getFactoriesChannels(
        campaignKey: CampaignKey,
        scenarioName: ScenarioName,
        minionIds: Collection<MinionId>,
        dagsIds: Collection<DirectedAcyclicGraphName>
    ): Table<MinionId, DirectedAcyclicGraphName, String> {
        val result = HashBasedTable.create<MinionId, DirectedAcyclicGraphName, String>(minionIds.size, dagsIds.size)
        minionIds.forEach { minionId ->
            dagsIds.forEach { dag ->
                result.put(minionId, dag, communicationChannelConfiguration.unicastChannel)
            }
        }
        return result
    }

    /**
     * Deletes all the remaining keys created for a campaign.
     */
    private suspend fun cleanCampaignKeys(campaignKey: CampaignKey) {
        val campaignKeysPattern = buildRedisKeyPrefix(campaignKey) + "*"
        val scanArgs = ScanArgs().match(campaignKeysPattern)
        var scanResult: KeyScanCursor<String>? = null
        do {
            scanResult = scanResult?.let { redisKeyCommands.scan(it, scanArgs) }
                ?: redisKeyCommands.scan(scanArgs)

            scanResult?.keys?.takeIf(List<String>::isNotEmpty)
                ?.let {
                    log.trace { "Deleting the campaign keys $it" }
                    redisKeyCommands.unlink(*it.toTypedArray())
                }
        } while (scanResult?.isFinished != true)
    }

    companion object {

        @JvmStatic
        private val log = logger()

        /**
         * Postfix of the Redis Set key containing all the minions IDs not yet fully assigned for a scenario.
         */
        const val UNASSIGNED_MINIONS = "minion:all-unassigned"

        /**
         * Postfix of the Redis Set key containing all the minions IDs under load for a scenario.
         */
        const val UNDERLOAD_MINIONS = "minion:under-load"

        /**
         * Postfix of the Redis Hash key containing the factory channel name owning the root of the minions
         * under load, where the minion ID is used as hash field.
         */
        const val MINION_ROOT_FACTORY_CHANNEL_NAME = "minion:root-factory-channel"

        /**
         * Postfix of the Redis Set key containing all the minions IDs not under load for a scenario.
         */
        const val SINGLETON_MINIONS = "minion:singleton"

        /**
         * Prefix of the Redis Set key containing the not yet assigned DAGs of a minion.
         */
        const val MINION_UNASSIGNED_DAGS_PREFIX = "minion:unassigned-dags:"

        /**
         * Prefix of the Redis Hash key containing the assignments DAGs to distribution channels of a minion.
         */
        const val MINION_ASSIGNED_DAGS_PREFIX = "minion:assigned-dags:"

        /**
         * Postfix of the Redis Hash containing the counters for the scenarios and minions by scenarios.
         */
        const val CAMPAIGN_COUNTERS = "counters"

        /**
         * Postfix of the Redis Hash containing the counters for the scenarios singletons.
         */
        const val SINGLETON_REGISTRY = "singletons"

        /**
         * Name of the field of Redis Hash referenced by the prefix [CAMPAIGN_COUNTERS] that contains the count of
         * scenarios to execute in the campaign.
         *
         * The value is decremented each time a scenario is complete (all the minions in the scenario are complete).
         */
        const val SCENARIOS_COUNT_FIELD = "scenarios"

    }
}