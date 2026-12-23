/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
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

import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.handshake.RegistrationDirectedAcyclicGraph
import io.qalipsis.core.handshake.RegistrationScenario
import io.qalipsis.core.head.jdbc.entity.DirectedAcyclicGraphEntity
import io.qalipsis.core.head.jdbc.entity.DirectedAcyclicGraphTagEntity
import io.qalipsis.core.head.jdbc.entity.FactoryEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioEntity
import io.qalipsis.core.head.jdbc.entity.ScenarioParameterEntity
import io.qalipsis.core.head.jdbc.repository.DirectedAcyclicGraphRepository
import io.qalipsis.core.head.jdbc.repository.DirectedAcyclicGraphTagRepository
import io.qalipsis.core.head.jdbc.repository.ScenarioRepository
import jakarta.inject.Singleton
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList

@Singleton
class ScenarioDetailsUpdaterImpl(
    private val scenarioRepository: ScenarioRepository,
    private val directedAcyclicGraphRepository: DirectedAcyclicGraphRepository,
    private val directedAcyclicGraphTagRepository: DirectedAcyclicGraphTagRepository,
) : ScenarioDetailsUpdater {

    override suspend fun saveOrUpdateScenarios(
        tenantReference: String,
        registrationScenarios: List<RegistrationScenario>,
        existingFactory: FactoryEntity,
        deleteAbsentScenarios: Boolean
    ) {
        val inputScenarios = registrationScenarios.associateBy { it.name }.toMutableMap()
        val existingScenarios = scenarioRepository.findByFactoryId(tenantReference, existingFactory.id)

        val (keptScenarios, obsoleteScenarios) = existingScenarios.partition { it.name in inputScenarios.keys }
        if (deleteAbsentScenarios && obsoleteScenarios.isNotEmpty()) {
            scenarioRepository.deleteAll(obsoleteScenarios)
        }
        val scenariosToKeep = mutableListOf<ScenarioEntity>()
        if (keptScenarios.isNotEmpty()) {
            directedAcyclicGraphRepository.deleteByScenarioIdIn(keptScenarios.map { it.id })
            directedAcyclicGraphTagRepository.deleteByDirectedAcyclicGraphIdIn(keptScenarios.flatMap { it.dags }
                .map { it.id })

            scenariosToKeep += scenarioRepository.updateAll(keptScenarios.map {
                val scenario = inputScenarios.remove(it.name)!!
                // A declarative scenario can be replaced by a new version without the factory being restarted.
                it.copy(
                    enabled = true,
                    description = scenario.description,
                    scenarioVersion = scenario.version,
                    builtAt = scenario.builtAt,
                    defaultMinionsCount = scenario.minionsCount,
                    source = scenario.source,
                    parameters = scenario.parameters.map(ScenarioParameterEntity::from),
                    stepTypes = scenario.stepTypes.sorted(),
                    dags = emptyList()
                )
            }).toList()
        }
        if (inputScenarios.isNotEmpty()) {
            scenariosToKeep += scenarioRepository.saveAll(inputScenarios.values.map { it.toEntity(existingFactory) }).toList()
        }

        val scenariosToKeepByName = scenariosToKeep.associateBy { it.name }
        val dagsToSave = prepareDagsOfLivingScenarios(registrationScenarios, scenariosToKeepByName)
        saveDagsAndTags(dagsToSave, registrationScenarios.flatMap { it.directedAcyclicGraphs })
    }

    override suspend fun saveNewVersion(
        tenantReference: String,
        scenario: ScenarioSummary,
        factory: FactoryEntity
    ): ScenarioEntity {
        val versions = scenarioRepository.findByFactoryId(tenantReference, factory.id).filter { it.name == scenario.name }
        // A version is identified by its name and version on the factory: saving it again replaces its details.
        val saved = versions.firstOrNull { it.scenarioVersion == scenario.version }
            ?.let { replaceVersion(it, scenario, factory) }
            ?: scenarioRepository.save(scenario.toEntity(factory))
        // The previous versions, which are kept, are disabled only once the new one is saved.
        val previousVersions = versions.filter { it.enabled && it.id != saved.id }
        if (previousVersions.isNotEmpty()) {
            scenarioRepository.deleteAll(previousVersions)
        }
        saveDagsAndTags(prepareDagsOfLivingScenarios(listOf(scenario), mapOf(scenario.name to saved)), scenario.directedAcyclicGraphs)
        return saved
    }

    private suspend fun replaceVersion(existing: ScenarioEntity, scenario: ScenarioSummary, factory: FactoryEntity): ScenarioEntity {
        if (existing.dags.isNotEmpty()) {
            directedAcyclicGraphTagRepository.deleteByDirectedAcyclicGraphIdIn(existing.dags.map { it.id })
            directedAcyclicGraphRepository.deleteByScenarioIdIn(listOf(existing.id))
        }
        return scenarioRepository.update(scenario.toEntity(factory).copy(id = existing.id, version = existing.version))
    }

    private fun ScenarioSummary.toEntity(factory: FactoryEntity) = ScenarioEntity(
        factoryId = factory.id,
        scenarioName = name,
        scenarioDescription = description,
        scenarioVersion = version,
        builtAt = builtAt,
        defaultMinionsCount = minionsCount,
        source = source,
        parameters = parameters.map(ScenarioParameterEntity::from),
        stepTypes = stepTypes.sorted()
    )

    /**
     * Converts [DirectedAcyclicGraphSummary] of the scenarios to a collection of [DirectedAcyclicGraphEntity].
     */
    private fun prepareDagsOfLivingScenarios(
        registrationScenarios: List<RegistrationScenario>,
        existingScenariosToKeepByName: Map<String, ScenarioEntity>
    ): List<DirectedAcyclicGraphEntity> {
        return registrationScenarios.flatMap { scenario ->
            scenario.directedAcyclicGraphs.map { dag ->
                DirectedAcyclicGraphEntity(
                    scenarioId = existingScenariosToKeepByName[scenario.name]!!.id,
                    name = dag.name,
                    singleton = dag.isSingleton,
                    underLoad = dag.isUnderLoad,
                    numberOfSteps = dag.numberOfSteps,
                    root = dag.isRoot
                )
            }
        }
    }

    /**
     * Saves actual [DirectedAcyclicGraphEntity] and [DirectedAcyclicGraphTagEntity] entities.
     */
    private suspend fun saveDagsAndTags(
        dagsToSave: List<DirectedAcyclicGraphEntity>,
        registrationDags: List<RegistrationDirectedAcyclicGraph>
    ) {
        if (dagsToSave.isNotEmpty()) {
            val dagsEntities = directedAcyclicGraphRepository.saveAll(dagsToSave).toList().associateBy { it.name }
            val dagsTagsToSave = registrationDags.flatMap { dag ->
                dag.tags.map { (key, value) ->
                    DirectedAcyclicGraphTagEntity(
                        dagId = dagsEntities[dag.name]!!.id,
                        selectorKey = key,
                        selectorValue = value
                    )
                }
            }
            if (dagsTagsToSave.isNotEmpty()) {
                directedAcyclicGraphTagRepository.saveAll(dagsTagsToSave).collect()
            }
        }
    }

}