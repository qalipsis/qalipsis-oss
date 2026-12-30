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

import assertk.assertions.containsExactly
import io.qalipsis.test.mockk.verifyNever
import io.qalipsis.test.mockk.verifyOnce
import java.time.Instant
import io.qalipsis.core.campaigns.ScenarioSummary
import io.qalipsis.core.campaigns.ScenarioParameterSummary
import io.qalipsis.api.scenario.ScenarioParameter
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.core.executionprofile.DefaultExecutionProfileConfiguration
import io.qalipsis.core.campaigns.ScenarioConfiguration
import io.mockk.impl.annotations.MockK
import io.qalipsis.core.scenario.CampaignSpecificationBuilder
import assertk.Assert
import assertk.all
import assertk.assertThat
import assertk.assertions.hasSize
import assertk.assertions.index
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.containsOnly
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import assertk.assertions.startsWith
import io.aerisconsulting.catadioptre.coInvokeInvisible
import io.mockk.coEvery
import io.mockk.clearMocks
import io.mockk.coJustRun
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.excludeRecords
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.impl.annotations.SpyK
import io.mockk.justRun
import io.mockk.spyk
import io.mockk.verify
import io.mockk.verifyOrder
import io.qalipsis.api.exceptions.InvalidSpecificationException
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.runtime.Scenario
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecificationsKeeper
import io.qalipsis.api.scenario.StepSpecificationRegistry
import io.qalipsis.api.scenario.TestScenarioFactory
import io.qalipsis.api.steps.PipeStepSpecification
import io.qalipsis.api.steps.SingletonConfiguration
import io.qalipsis.api.steps.SingletonStepSpecification
import io.qalipsis.api.steps.SingletonType
import io.qalipsis.api.steps.Step
import io.qalipsis.api.steps.StepCreationContext
import io.qalipsis.api.steps.StepCreationContextImpl
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.StepSpecificationConverter
import io.qalipsis.api.steps.StepSpecificationDecoratorConverter
import io.qalipsis.api.sync.Latch
import io.qalipsis.core.factory.communication.FactoryChannel
import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.init.catadioptre.convertScenario
import io.qalipsis.core.factory.init.catadioptre.createNewDag
import io.qalipsis.core.factory.init.catadioptre.verifySingletonPlacement
import io.qalipsis.core.factory.init.catadioptre.decorateStep
import io.qalipsis.core.factory.init.catadioptre.injectDependencies
import io.qalipsis.core.factory.orchestration.LocalAssignmentStore
import io.qalipsis.core.factory.orchestration.MinionsKeeper
import io.qalipsis.core.factory.orchestration.Runner
import io.qalipsis.core.factory.orchestration.ScenarioRegistry
import io.qalipsis.core.factory.steps.BlackHoleStep
import io.qalipsis.core.factory.steps.DagTransitionStep
import io.qalipsis.core.factory.steps.DeadEndStep
import io.qalipsis.core.factory.steps.PipeStep
import io.qalipsis.core.factory.testDag
import io.qalipsis.core.factory.testScenario
import io.qalipsis.core.lifetime.ExitStatusException
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyExactly
import io.qalipsis.test.mockk.coVerifyNever
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * @author Eric Jessé
 */
@Suppress("UNCHECKED_CAST")
@WithMockk
internal class FactoryInitializerImplTest {

    @field:RegisterExtension
    val testDispatcherProvider = TestDispatcherProvider()

    private val coroutineDispatcher: CoroutineDispatcher = testDispatcherProvider.default()

    @RelaxedMockK
    private lateinit var initializationContext: InitializationContext

    @RelaxedMockK
    private lateinit var scenarioRegistry: ScenarioRegistry

    @RelaxedMockK
    private lateinit var scenarioSpecificationsKeeper: ScenarioSpecificationsKeeper

    @RelaxedMockK
    private lateinit var stepConverter1: StepSpecificationConverter<StepSpecification<Any?, Any?, *>>

    @RelaxedMockK
    private lateinit var stepConverter2: StepSpecificationConverter<StepSpecification<Any?, Any?, *>>

    @RelaxedMockK
    private lateinit var stepDecorator1: StepSpecificationDecoratorConverter<StepSpecification<Any?, Any?, *>>

    @RelaxedMockK
    private lateinit var stepDecorator2: StepSpecificationDecoratorConverter<StepSpecification<Any?, Any?, *>>

    @RelaxedMockK
    private lateinit var runner: Runner

    @RelaxedMockK
    private lateinit var minionsKeeper: MinionsKeeper

    @SpyK

    @RelaxedMockK
    private lateinit var dagTransitionStepFactory: DagTransitionStepFactory

    @RelaxedMockK
    private lateinit var factoryChannel: FactoryChannel

    @RelaxedMockK
    private lateinit var handshakeBlocker: HandshakeBlocker

    @RelaxedMockK
    private lateinit var factoryConfiguration: FactoryConfiguration

    @RelaxedMockK
    private lateinit var localAssignmentStore: LocalAssignmentStore

    @MockK
    private lateinit var campaignSpecificationBuilder: CampaignSpecificationBuilder

    // Generous enough for a slow or loaded machine, where the conversion of the scenarios is dominated by the
    // first instrumentation of the mocked classes.
    private val conversionTimeout: Duration = Duration.ofSeconds(8)

    @BeforeEach
    internal fun setUp() {
        // The initializer is created lazily, possibly while recording a stub: its dependencies are stubbed before.
        every { campaignSpecificationBuilder.stepTypes } returns setOf("http.request", "pipe")
    }

    private val factoryInitializer: FactoryInitializerImpl by lazy(LazyThreadSafetyMode.NONE) {
        spyk(
            FactoryInitializerImpl(
                testDispatcherProvider.default(),
                initializationContext,
                scenarioRegistry,
                scenarioSpecificationsKeeper,
                listOf(stepConverter1, stepConverter2),
                listOf(stepDecorator1, stepDecorator2),
                runner,
                minionsKeeper,
                dagTransitionStepFactory,
                factoryChannel,
                factoryConfiguration,
                handshakeBlocker,
                conversionTimeout,
                localAssignmentStore = localAssignmentStore,
                campaignSpecificationBuilders = listOf(campaignSpecificationBuilder)
            ), recordPrivateCalls = true
        )
    }

    @Test
    internal fun `should successfully init the factory`() {
        // given

        justRun { factoryInitializer.refresh() }

        // when
        factoryInitializer.init()

        // then
        verifyOrder {
            factoryInitializer.refresh()
        }
        confirmVerified(handshakeBlocker, initializationContext, factoryChannel, runner)
    }

    @Test
    internal fun `should fail to init the factory when the number of step specifications in scenario step exceeds the limit`() {
        // given
        every { factoryConfiguration.campaign.maxScenarioStepSpecificationsCount } returns 100
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk {
            every { size } returns 1003
        }
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf("scenario-1" to scenarioSpecification)

        // when
        val exception = assertThrows<Exception> {
            factoryInitializer.init()
        }

        // then
        assertThat(exception.message).isEqualTo(
            "java.lang.IllegalArgumentException: " +
                    "The maximal number of steps in a scenario should not exceed 100, but was 1003"
        )

        verifyOrder {
            factoryInitializer.refresh()
            scenarioSpecificationsKeeper.reload()
            scenarioSpecificationsKeeper.scenariosSpecifications
            handshakeBlocker.cancel()
        }
        // The calls of the refresh run in another thread, where the mocks can record them twice: their exact count
        // is not confirmed.
        confirmVerified(handshakeBlocker, initializationContext, factoryChannel, runner)
    }

    @Test
    @Timeout(30)
    internal fun `should fail to init the factory`() {
        // given
        val exception = RuntimeException()
        every { factoryInitializer.refresh() } throws exception
        coJustRun { handshakeBlocker.cancel() }

        // when
        val caught = assertThrows<Exception> {
            factoryInitializer.init()
        }

        // then
        assertThat(caught).isSameInstanceAs(exception)
        verifyOrder {
            factoryInitializer.refresh()
            handshakeBlocker.cancel()
        }
        confirmVerified(handshakeBlocker, initializationContext, factoryChannel, runner)
    }

    @Test
    internal fun `should decorate converted step`() = testDispatcherProvider.runTest {
        // given
        val scenarioSpecification: StepSpecificationRegistry = relaxedMockk { }
        val dag: DirectedAcyclicGraph = relaxedMockk { }
        val stepSpecification: StepSpecification<Any?, Any?, *> = relaxedMockk { }
        val createdStep: Step<Any?, Any?> = relaxedMockk { }
        val context = StepCreationContextImpl(scenarioSpecification, dag, stepSpecification)
        context.createdStep(createdStep)

        // when
        factoryInitializer.coInvokeInvisible<Void>("decorateStep", context)

        // then
        coVerifyOnce {
            (stepDecorator1).decorate(refEq(context))
            (stepDecorator2).decorate(refEq(context))
        }
    }

    @Test
    internal fun `should not decorate unconverted step`() = testDispatcherProvider.runTest {
        // given
        val scenarioSpecification: StepSpecificationRegistry = relaxedMockk { }
        val dag: DirectedAcyclicGraph = relaxedMockk { }
        val stepSpecification: StepSpecification<Any?, Any?, *> = relaxedMockk { }
        val context = StepCreationContextImpl(scenarioSpecification, dag, stepSpecification)

        // when
        factoryInitializer.coInvokeInvisible<Void>("decorateStep", context)

        // then
        coVerifyNever {
            (stepDecorator1).decorate(refEq(context))
            (stepDecorator2).decorate(refEq(context))
        }
    }

    @Test
    internal fun `should convert single step`() = testDispatcherProvider.runTest {
        // given
        val scenarioSpecification: StepSpecificationRegistry = relaxedMockk { }
        val dag: DirectedAcyclicGraph = relaxedMockk { }
        val stepSpecification: StepSpecification<Any?, Any?, *> = relaxedMockk { }
        val context = StepCreationContextImpl(scenarioSpecification, dag, stepSpecification)
        coEvery { stepConverter2.support(stepSpecification) } returns true

        // when
        factoryInitializer.coInvokeInvisible<Void>("convertSingleStep", context)

        // then
        coVerifyOnce {
            (stepConverter1).support(refEq(stepSpecification))
            (stepConverter2).support(refEq(stepSpecification))
            (stepConverter2).convert<Any?, Any?>(refEq(context))
        }
        coVerifyNever {
            (stepConverter1).convert<Any?, Any?>(context)
        }
    }

    @Test
    internal fun `should not convert single step when no converter is found`() = testDispatcherProvider.runTest {
        // given
        val scenarioSpecification: StepSpecificationRegistry = relaxedMockk { }
        val dag: DirectedAcyclicGraph = relaxedMockk { }
        val stepSpecification: StepSpecification<Any?, Any?, *> = relaxedMockk { }
        val context = StepCreationContextImpl(scenarioSpecification, dag, stepSpecification)

        // when
        factoryInitializer.coInvokeInvisible<Void>("convertSingleStep", context)

        // then
        coVerifyOnce {
            (stepConverter1).support(refEq(stepSpecification))
            (stepConverter2).support(refEq(stepSpecification))
        }
        coVerifyNever {
            (stepConverter2).convert<Any?, Any?>(refEq(context))
            (stepConverter1).convert<Any?, Any?>(refEq(context))
        }
    }

    @Test
    internal fun `should convert steps and followers on 2 isolated DAGs`() = testDispatcherProvider.run {
        // given
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk(
            ScenarioSpecification::class, StepSpecificationRegistry::class
        )
        val scenario = testScenario()
        val stepSpecification1: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { directedAcyclicGraphName } returns "dag-1"
            every { tags } returns emptyMap()
        }
        val stepSpecification2: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { directedAcyclicGraphName } returns "dag-2"

        }
        val stepSpecification3: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { nextSteps } returns mutableListOf(stepSpecification2)
            every { directedAcyclicGraphName } returns "dag-2"
            every { tags } returns mapOf("key1" to "value1", "key2" to "value2")
        }
        val atomicInteger = AtomicInteger()
        coEvery {
            factoryInitializer.coInvokeInvisible<Unit>(
                "convertSingleStep",
                any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()
            )
        } answers {
            (firstArg() as StepCreationContext<*>).createdStep(PipeStep<Any?>("step-${atomicInteger.incrementAndGet()}"))
        }
        coEvery { factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()) } answers {}
        val deadEndStep1 = relaxedMockk<DeadEndStep<*>> { }
        every { dagTransitionStepFactory.createDeadEnd(any(), "dag-1") } returns deadEndStep1
        val deadEndStep2 = relaxedMockk<DeadEndStep<*>> { }
        every { dagTransitionStepFactory.createDeadEnd(any(), "dag-2") } returns deadEndStep2

        // when
        factoryInitializer.coInvokeInvisible<Void>(
            "convertNextSteps",
            scenarioSpecification, scenario, null, null,
            // Only the root steps are passed.
            listOf(stepSpecification1, stepSpecification3)
        )

        // then
        // Only two dags were created.
        assertThat(scenario["dag-1"]).isNotNull().all {
            prop(DirectedAcyclicGraph::stepsCount).isEqualTo(3)
            prop(DirectedAcyclicGraph::tags).isEmpty()
            prop(DirectedAcyclicGraph::rootStep)
                .transform { it.forceGet() }.prop(Step<*, *>::next)
                .index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next)
                .index(0).isSameInstanceAs(deadEndStep1)
        }
        assertThat(scenario["dag-2"]).isNotNull().all {
            prop(DirectedAcyclicGraph::stepsCount).isEqualTo(4)
            prop(DirectedAcyclicGraph::tags).isEqualTo(mapOf("key1" to "value1", "key2" to "value2"))
            prop(DirectedAcyclicGraph::rootStep).transform { it.forceGet() }.prop(Step<*, *>::next)
                .index(0).prop(Step<*, *>::next)
                .index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next)
                .index(0).isSameInstanceAs(deadEndStep2)
        }
        // 3 steps were created.
        coVerifyExactly(3) {
            factoryInitializer.convertSingleStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
            factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
        }
        coVerifyExactly(6) {
            factoryInitializer.injectDependencies(any<Step<*, *>>())
        }
    }

    @Test
    internal fun `should convert steps and followers on two consecutive DAGs`() = testDispatcherProvider.run {
        // given
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk(
            ScenarioSpecification::class, StepSpecificationRegistry::class
        )
        val scenario = testScenario()
        val stepSpecification1: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { directedAcyclicGraphName } returns "dag-1"
            every { tags } returns emptyMap()
        }
        val stepSpecification2: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { nextSteps } returns mutableListOf(stepSpecification1)
            every { directedAcyclicGraphName } returns "dag-2"

        }
        val stepSpecification3: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { nextSteps } returns mutableListOf(stepSpecification2)
            every { directedAcyclicGraphName } returns "dag-2"
            every { tags } returns mapOf("key1" to "value1", "key2" to "value2")
        }
        val atomicInteger = AtomicInteger()
        coEvery {
            factoryInitializer.coInvokeInvisible<Unit>(
                "convertSingleStep",
                any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()
            )
        } answers {
            (firstArg() as StepCreationContext<*>).createdStep(BlackHoleStep<Any?>("step-${atomicInteger.incrementAndGet()}"))
        }
        coEvery { factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()) } answers {}
        val deadEndStep = relaxedMockk<DeadEndStep<*>> { }
        every { dagTransitionStepFactory.createDeadEnd(any(), "dag-1") } returns deadEndStep
        val dagTransitionStep = relaxedMockk<DagTransitionStep<*>> { }
        excludeRecords { dagTransitionStep.name }
        every { dagTransitionStepFactory.createTransition(any(), "dag-2", "dag-1", true) } returns dagTransitionStep

        // when
        factoryInitializer.coInvokeInvisible<Void>(
            "convertNextSteps",
            scenarioSpecification, scenario, null, null,
            // Only the root steps are passed.
            listOf(stepSpecification3)
        )

        // then
        // Only two dags were created.
        assertThat(scenario["dag-1"]).isNotNull().all {
            prop(DirectedAcyclicGraph::stepsCount).isEqualTo(3)
            prop(DirectedAcyclicGraph::tags).isEmpty()
            prop(DirectedAcyclicGraph::rootStep).transform { it.forceGet() }.isInstanceOf(BlackHoleStep::class)
                .prop(Step<*, *>::next)
                .index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next)
                .index(0).isSameInstanceAs(deadEndStep)
        }
        assertThat(scenario["dag-2"]).isNotNull().all {
            prop(DirectedAcyclicGraph::stepsCount).isEqualTo(4)
            prop(DirectedAcyclicGraph::tags).isEqualTo(mapOf("key1" to "value1", "key2" to "value2"))
            prop(DirectedAcyclicGraph::rootStep).transform { it.forceGet() }.isInstanceOf(BlackHoleStep::class)
                .prop(Step<*, *>::next).all {
                    hasSize(1)
                    index(0).isInstanceOf(BlackHoleStep::class).prop(Step<*, *>::next).all {
                        hasSize(1)
                        index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next).all {
                            hasSize(1)
                            index(0).isSameInstanceAs(dagTransitionStep)
                        }
                    }
                }
        }
        // 3 steps were created.
        coVerifyExactly(3) {
            factoryInitializer.convertSingleStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
            factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
        }
        coVerifyExactly(6) {
            factoryInitializer.injectDependencies(any<Step<*, *>>())
        }
        coVerifyOnce {
            dagTransitionStepFactory.createTransition(any(), "dag-2", "dag-1", true)
            dagTransitionStepFactory.createDeadEnd(any(), "dag-1")
            dagTransitionStep.addNext(refEq(scenario["dag-1"]!!.rootStep.forceGet()))
        }
        confirmVerified(dagTransitionStepFactory, dagTransitionStep)
    }

    @Test
    internal fun `should convert steps and followers on two consecutive DAGs but not notify the DAG completion when splitting`() =
        testDispatcherProvider.run {
            // given
            val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk(
                ScenarioSpecification::class, StepSpecificationRegistry::class
            )
            val scenario = testScenario()
            val stepSpecification1: StepSpecification<Any?, Any?, *> = relaxedMockk {
                every { directedAcyclicGraphName } returns "dag-1"
                every { tags } returns emptyMap()
            }
            val stepSpecification2: StepSpecification<Any?, Any?, *> = relaxedMockk {
                every { directedAcyclicGraphName } returns "dag-2"

            }
            val stepSpecification3: StepSpecification<Any?, Any?, *> = relaxedMockk {
                every { nextSteps } returns mutableListOf(stepSpecification1, stepSpecification2)
                every { directedAcyclicGraphName } returns "dag-2"

            }
            val stepSpecification4: StepSpecification<Any?, Any?, *> = relaxedMockk {
                every { nextSteps } returns mutableListOf(stepSpecification3)
                every { directedAcyclicGraphName } returns "dag-2"
                every { tags } returns mapOf("key1" to "value1", "key2" to "value2")
            }
            val atomicInteger = AtomicInteger()
            coEvery {
                factoryInitializer.coInvokeInvisible<Unit>(
                    "convertSingleStep",
                    any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()
                )
            } answers {
                (firstArg() as StepCreationContext<*>).createdStep(BlackHoleStep<Any?>("step-${atomicInteger.incrementAndGet()}"))
            }
            coEvery { factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()) } answers {}
            val deadEndStep1 = relaxedMockk<DeadEndStep<*>> { }
            every { dagTransitionStepFactory.createDeadEnd(any(), "dag-1") } returns deadEndStep1
            val deadEndStep2 = relaxedMockk<DeadEndStep<*>> { }
            every { dagTransitionStepFactory.createDeadEnd(any(), "dag-2") } returns deadEndStep2
            val dagTransitionStep = relaxedMockk<DagTransitionStep<*>> { }
            excludeRecords { dagTransitionStep.name }
            every {
                dagTransitionStepFactory.createTransition(
                    any(),
                    "dag-2",
                    "dag-1",
                    false
                )
            } returns dagTransitionStep

            // when
            factoryInitializer.coInvokeInvisible<Void>(
                "convertNextSteps",
                scenarioSpecification, scenario, null, null,
                // Only the root steps are passed.
                listOf(stepSpecification4)
            )

            // then
            // Only two dags were created.
            assertThat(scenario["dag-1"]).isNotNull().all {
                prop(DirectedAcyclicGraph::stepsCount).isEqualTo(3)
                prop(DirectedAcyclicGraph::tags).isEmpty()
                prop(DirectedAcyclicGraph::rootStep).transform { it.forceGet() }.isInstanceOf(BlackHoleStep::class)
                    .prop(Step<*, *>::next)
                    .index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next)
                    .index(0).isSameInstanceAs(deadEndStep1)
            }
            assertThat(scenario["dag-2"]).isNotNull().all {
                prop(DirectedAcyclicGraph::stepsCount).isEqualTo(6)
                prop(DirectedAcyclicGraph::tags).isEqualTo(mapOf("key1" to "value1", "key2" to "value2"))
                prop(DirectedAcyclicGraph::rootStep).transform { it.forceGet() }.isInstanceOf(BlackHoleStep::class)
                    .prop(Step<*, *>::next).all {
                        hasSize(1)
                        index(0).isInstanceOf(BlackHoleStep::class).prop(Step<*, *>::next).all {
                            hasSize(2)
                            // The order of children is non-deterministic due to concurrent processing.
                            // Find each child by type instead of relying on index.
                            transform("same-dag step") { children ->
                                children.first { it !is PipeStep<*> }
                            }.prop(Step<*, *>::next).all {
                                hasSize(1)
                                index(0).isInstanceOf(PipeStep::class).prop(Step<*, *>::next).all {
                                    hasSize(1)
                                    index(0).isSameInstanceAs(deadEndStep2)
                                }
                            }
                            transform("dag-transition step") { children ->
                                children.filterIsInstance<PipeStep<*>>().single()
                            }.prop(Step<*, *>::next).all {
                                hasSize(1)
                                index(0).isSameInstanceAs(dagTransitionStep)
                            }
                        }
                    }
            }
            // 4 steps were created.
            coVerifyExactly(4) {
                factoryInitializer.convertSingleStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
                factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
            }
            coVerifyExactly(8) {
                factoryInitializer.injectDependencies(any<Step<*, *>>())
            }

            coVerifyOnce {
                dagTransitionStepFactory.createTransition(any(), "dag-2", "dag-1", false)
                dagTransitionStepFactory.createDeadEnd(any(), "dag-1")
                dagTransitionStepFactory.createDeadEnd(any(), "dag-2")
                dagTransitionStep.addNext(refEq(scenario["dag-1"]!!.rootStep.forceGet()))
            }
            confirmVerified(dagTransitionStepFactory, dagTransitionStep)
        }

    @Test
    internal fun `should not convert followers when step is not converted`() = testDispatcherProvider.run {
        // given
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk(
            ScenarioSpecification::class, StepSpecificationRegistry::class
        )
        val scenario = spyk(testScenario())
        val stepSpecification1: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { name } returns "step-1"
            every { directedAcyclicGraphName } returns "dag-1"
        }
        val stepSpecification2: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { name } returns "step-2"
            every { directedAcyclicGraphName } returns "dag-2"

        }
        val stepSpecification3: StepSpecification<Any?, Any?, *> = relaxedMockk {
            every { name } returns "step-3"
            every { directedAcyclicGraphName } returns "dag-2"
            every { nextSteps } returns mutableListOf(stepSpecification2)
        }
        coEvery { factoryInitializer.convertSingleStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()) } answers {
            val context: StepCreationContext<*> = firstArg()
            if (context.stepSpecification.name != "step-3") {
                context.createdStep(relaxedMockk {
                    every { name } returns context.stepSpecification.name
                })
            }
        }
        coEvery { factoryInitializer.decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>()) } answers {}

        // when
        factoryInitializer.coInvokeInvisible<Void>(
            "convertNextSteps",
            scenarioSpecification, scenario, null, null,
            // Only the root steps are passed.
            listOf(stepSpecification1, stepSpecification3)
        )

        // then
        assertEquals(3, scenario["dag-1"]!!.stepsCount)
        assertEquals(0, scenario["dag-2"]!!.stepsCount)
        coVerifyExactly(2) {
            // 2 steps were tried.
            (factoryInitializer).convertSingleStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
            (factoryInitializer).decorateStep(any<StepCreationContextImpl<StepSpecification<Any?, Any?, *>>>())
            (factoryInitializer).injectDependencies(any<Step<*, *>>())
        }
    }

    @Test
    @Timeout(30)
    internal fun `should convert scenario`() = testDispatcherProvider.run {
        // given
        val scenarioRootSteps = emptyList<StepSpecification<*, *, *>>()
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk {
            every { dagsUnderLoad } returns listOf("")
            every { executionProfile } returns relaxedMockk()
            every { retryPolicy } returns relaxedMockk()
            every { minionsCount } returns 123
            every { rootSteps } returns scenarioRootSteps
        }
        val latch = Latch(true)
        coEvery {
            factoryInitializer.convertNextSteps(
                any<ConfiguredScenarioSpecification>(),
                any<Scenario>(),
                any<Step<*, *>>(),
                any<DirectedAcyclicGraph>(),
                any<List<StepSpecification<Any?, Any?, *>>>()
            )
        } coAnswers { latch.release() }

        // when
        val scenario = factoryInitializer.convertScenario("my-scenario", scenarioSpecification)

        // then
        latch.await()
        assertThat(scenario).all {
            prop(Scenario::name).isEqualTo("my-scenario")
            prop(Scenario::minionsCount).isEqualTo(123)
            prop(Scenario::executionProfile).isSameInstanceAs(scenarioSpecification.executionProfile)
            prop(Scenario::defaultRetryPolicy).isSameInstanceAs(scenarioSpecification.retryPolicy)
        }

        coVerify {
            factoryInitializer.convertNextSteps(
                any<ConfiguredScenarioSpecification>(),
                any<Scenario>(),
                any<Step<*, *>>(),
                any<DirectedAcyclicGraph>(),
                any<List<StepSpecification<Any?, Any?, *>>>()
            )
        }
    }

    @Test
    internal fun `should not convert scenario without profile`() {
        // given
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk {
            every { executionProfile } returns null
            every { retryPolicy } returns relaxedMockk()
            every { minionsCount } returns 123
            every { rootSteps } returns relaxedMockk()
        }

        // when
        assertThrows<InvalidSpecificationException> {
            factoryInitializer.convertScenario("my-scenario", scenarioSpecification)
        }

        // then
        coVerifyNever {
            factoryInitializer.convertNextSteps(
                any<ConfiguredScenarioSpecification>(),
                any<Scenario>(),
                any<Step<*, *>>(),
                any<DirectedAcyclicGraph>(),
                any<List<StepSpecification<Any?, Any?, *>>>()
            )
        }
    }

    @Test
    @Timeout(30)
    internal fun `should load scenarios, convert them and publish handshake request`() {
        // given
        val scenarioSpecification1: ConfiguredScenarioSpecification = relaxedMockk { }
        val scenarioSpecification2: ConfiguredScenarioSpecification = relaxedMockk { }
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf(
            "scenario-1" to scenarioSpecification1,
            "scenario-2" to scenarioSpecification2
        )
        val scenario1: Scenario = relaxedMockk { }
        val scenario2: Scenario = relaxedMockk { }
        every {
            factoryInitializer.convertScenario(
                eq("scenario-1"),
                refEq(scenarioSpecification1)
            )
        } returns scenario1
        every {
            factoryInitializer.convertScenario(
                eq("scenario-2"),
                refEq(scenarioSpecification2)
            )
        } returns scenario2
        coJustRun { initializationContext.startHandshake(any()) }

        // when
        factoryInitializer.refresh()

        // then
        val publishedScenarios: MutableList<Collection<Scenario>> = mutableListOf()
        coVerify {
            factoryInitializer.convertScenario(eq("scenario-2"), refEq(scenarioSpecification2))
            factoryInitializer.convertScenario(eq("scenario-1"), refEq(scenarioSpecification1))
            initializationContext.startHandshake(capture(publishedScenarios), any())
        }
        // The refresh runs in another thread, where the mock can record the handshake twice under load: each
        // recorded handshake has to publish exactly the two converted scenarios.
        assertThat(publishedScenarios).isNotEmpty()
        publishedScenarios.forEach { assertThat(it).containsOnly(scenario1, scenario2) }
    }

    @Test
    @Timeout(30)
    fun `given scenarios already loaded when refreshing then the replaced ones are destroyed and the absent ones removed`() {
        // given
        val replaced: Scenario = relaxedMockk { every { name } returns "replaced" }
        val absent: Scenario = relaxedMockk { every { name } returns "absent" }
        every { scenarioRegistry.all() } returns listOf(replaced, absent)
        val specification: ConfiguredScenarioSpecification = relaxedMockk { }
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf("replaced" to specification)
        val newVersion: Scenario = relaxedMockk { every { name } returns "replaced" }
        every { factoryInitializer.convertScenario(eq("replaced"), refEq(specification)) } returns newVersion
        coJustRun { initializationContext.startHandshake(any()) }

        // when
        factoryInitializer.refresh()

        // then
        verify {
            scenarioRegistry.remove("absent")
            replaced.destroy()
            absent.destroy()
        }
        verifyNever {
            scenarioRegistry.remove("replaced")
            newVersion.destroy()
        }
        coVerify { initializationContext.startHandshake(listOf(newVersion), sortedSetOf("http.request", "pipe")) }
    }

    @Test
    @Timeout(30)
    fun `given a configuration of a campaign when configuring then the scenario is replaced until it is restored`() {
        // given
        val specification: ConfiguredScenarioSpecification = relaxedMockk { }
        val original = loadScenario("my-scenario", specification)
        val configuredSpecification: ConfiguredScenarioSpecification = relaxedMockk { }
        every { campaignSpecificationBuilder.build(refEq(specification), mapOf("load.minions" to "200")) } returns configuredSpecification
        val configured: Scenario = relaxedMockk {
            every { name } returns "my-scenario"
            every { dags } returns emptyList()
        }
        every { factoryInitializer.convertScenario(eq("my-scenario"), refEq(configuredSpecification)) } returns configured
        every { scenarioRegistry.contains(any()) } returns true
        every { scenarioRegistry["my-scenario"] } returnsMany listOf(original, configured)

        // when
        factoryInitializer.configureScenarios(
            mapOf("my-scenario" to campaignScenario(mapOf("load.minions" to "200")), "other-scenario" to campaignScenario())
        )

        // then
        verify { factoryInitializer.convertScenario(eq("my-scenario"), refEq(configuredSpecification)) }
        verifyOnce { campaignSpecificationBuilder.build(any<ConfiguredScenarioSpecification>(), any()) }
        verifyNever { configured.destroy() }

        // when
        factoryInitializer.restoreScenarios()

        // then
        verifyOrder {
            configured.destroy()
            scenarioRegistry.add(refEq(original))
        }
        verifyNever { original.destroy() }
    }

    @Test
    @Timeout(30)
    fun `given a scenario not built by a builder when configuring then the scenario of the factory is kept`() {
        // given
        val specification: ConfiguredScenarioSpecification = relaxedMockk { }
        loadScenario("my-scenario", specification)
        every { campaignSpecificationBuilder.build(any<ConfiguredScenarioSpecification>(), any()) } returns null
        every { scenarioRegistry.contains(any()) } returns true
        // Only the calls of the configuration are verified, the spy can record the calls of the refresh twice.
        clearMocks(factoryInitializer, answers = false)

        // when
        factoryInitializer.configureScenarios(mapOf("my-scenario" to campaignScenario(mapOf("load.minions" to "200"))))

        // then
        verifyOnce { campaignSpecificationBuilder.build(any<ConfiguredScenarioSpecification>(), any()) }
        verifyNever { factoryInitializer.convertScenario(any(), any()) }
    }

    @Test
    @Timeout(30)
    fun `given a document of the campaign when configuring then the scenario is added until it is restored`() {
        // given
        loadScenario("my-scenario", relaxedMockk { })
        val specification: ConfiguredScenarioSpecification = relaxedMockk { }
        every { campaignSpecificationBuilder.build("campaign-scenario", "the document", mapOf("a" to "b")) } returns specification
        val added: Scenario = relaxedMockk {
            every { name } returns "campaign-scenario"
            every { dags } returns emptyList()
        }
        every { factoryInitializer.convertScenario(eq("campaign-scenario"), refEq(specification)) } returns added
        every { scenarioRegistry["campaign-scenario"] } returnsMany listOf(null, null, added)

        // when
        factoryInitializer.configureScenarios(
            mapOf("campaign-scenario" to campaignScenario(mapOf("a" to "b"), descriptor = "the document"))
        )

        // then
        verify { factoryInitializer.convertScenario(eq("campaign-scenario"), refEq(specification)) }

        // when
        factoryInitializer.restoreScenarios()

        // then
        verifyOrder {
            added.destroy()
            scenarioRegistry.remove("campaign-scenario")
        }
    }

    @Test
    @Timeout(30)
    fun `given a document of the campaign for a scenario in Kotlin when configuring then it is refused`() {
        // given
        loadScenario("my-scenario", relaxedMockk { })
        every { scenarioRegistry["my-scenario"] } returns relaxedMockk { every { source } returns ScenarioSource.CODE }

        // when
        val exception = assertThrows<IllegalArgumentException> {
            factoryInitializer.configureScenarios(mapOf("my-scenario" to campaignScenario(descriptor = "the document")))
        }

        // then
        assertThat(exception.message).isEqualTo(
            "The scenario my-scenario of the factory is written in Kotlin and cannot be replaced by a declarative scenario"
        )
        verifyNever { campaignSpecificationBuilder.build(any<String>(), any(), any()) }
    }

    private fun campaignScenario(configuration: Map<String, String> = emptyMap(), descriptor: String = "") =
        ScenarioConfiguration(1, DefaultExecutionProfileConfiguration(), configuration = configuration, descriptor = descriptor)

    /**
     * Loads the scenario [name] from [specification] with a refresh, and returns it.
     */
    @Test
    fun `given a document when dry-running then the scenarios are described without being made available`() {
        // given
        val specification: ConfiguredScenarioSpecification = relaxedMockk { }
        val configuration = mapOf("uploaded" to mapOf("target.url" to "https://qalipsis.io"))
        every { campaignSpecificationBuilder.buildAll("the document", configuration) } returns mapOf("uploaded" to specification)
        val built: Scenario = relaxedMockk {
            every { name } returns "uploaded"
            every { version } returns "1"
            every { builtAt } returns Instant.EPOCH
            every { source } returns ScenarioSource.FILE
            every { minionsCount } returns 3
            every { parameters } returns listOf(ScenarioParameter("target.url", "string", required = true))
            every { dags } returns emptyList()
        }
        every { factoryInitializer["buildScenario"]("uploaded", refEq(specification), false) } returns built

        // when
        val summaries = factoryInitializer.dryRun("the document", configuration)

        // then
        assertThat(summaries.single()).all {
            prop(ScenarioSummary::name).isEqualTo("uploaded")
            prop(ScenarioSummary::source).isEqualTo(ScenarioSource.FILE)
            prop(ScenarioSummary::minionsCount).isEqualTo(3)
            prop(ScenarioSummary::parameters).containsExactly(ScenarioParameterSummary("target.url", "string", required = true))
        }
        verify { built.destroy() }
        confirmVerified(scenarioRegistry)
    }

    @Test
    fun `given no builder for the documents when dry-running then the document is refused`() {
        // given
        every { campaignSpecificationBuilder.buildAll(any()) } returns null

        // when
        val exception = assertThrows<IllegalArgumentException> { factoryInitializer.dryRun("the document") }

        // then
        assertThat(exception.message).isEqualTo("The factory does not support the declarative scenarios")
    }

    private fun loadScenario(name: String, specification: ConfiguredScenarioSpecification): Scenario {
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf(name to specification)
        val scenario: Scenario = relaxedMockk {
            every { this@relaxedMockk.name } returns name
            every { dags } returns emptyList()
        }
        every { factoryInitializer.convertScenario(eq(name), refEq(specification)) } returns scenario
        coJustRun { initializationContext.startHandshake(any()) }
        factoryInitializer.refresh()
        return scenario
    }

    @Test
    @Timeout(30)
    fun `given a failing conversion when refreshing then the scenarios previously loaded are restored`() {
        // given
        val previous: Scenario = relaxedMockk {
            every { name } returns "my-scenario"
            every { dags } returns emptyList()
        }
        val partiallyConverted: Scenario = relaxedMockk { every { name } returns "my-scenario" }
        every { scenarioRegistry.all() } returnsMany listOf(listOf(previous), listOf(partiallyConverted))
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf("my-scenario" to relaxedMockk<ConfiguredScenarioSpecification>())
        val exception = RuntimeException("conversion failed")
        every { factoryInitializer.convertScenario(any(), any()) } throws exception

        // when
        assertThrows<ExitStatusException> { factoryInitializer.refresh() }

        // then
        verifyOrder {
            scenarioRegistry.remove("my-scenario")
            partiallyConverted.destroy()
            scenarioRegistry.add(refEq(previous))
        }
        verifyNever { previous.destroy() }
        coVerifyNever { initializationContext.startHandshake(any()) }
    }

    @Test
    @Timeout(30)
    internal fun `should generate an exception when the conversion is too long`() {
        // given
        every { scenarioSpecificationsKeeper.reload() } answers { Thread.sleep(conversionTimeout.toMillis() + 1000) }

        // when
        assertThrows<TimeoutException> {
            factoryInitializer.refresh()
        }
    }

    @Test
    @Timeout(30)
    internal fun `should throw the conversion exception`() {
        // given
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns mapOf("scenario-1" to TestScenarioFactory.scenario())
        val exception = relaxedMockk<Exception>()
        every { factoryInitializer.convertScenario(any(), any()) } throws exception

        // when
        val caught = assertThrows<ExitStatusException> {
            factoryInitializer.refresh()
        }

        // then
        assertThat(caught).all {
            prop(ExitStatusException::cause).isNotNull().isSameInstanceAs(exception)
            prop(ExitStatusException::exitStatus).isEqualTo(103)
        }
    }

    @Test
    @Timeout(30)
    internal fun `should generate an exit status exception when there is no scenario to convert`() {
        // given
        every { scenarioSpecificationsKeeper.scenariosSpecifications } returns emptyMap()

        // when
        val caught = assertThrows<ExitStatusException> {
            factoryInitializer.refresh()
        }

        // then
        assertThat(caught).prop(ExitStatusException::exitStatus).isEqualTo(102)
    }

    @Test
    internal fun `should generate an error when converting a scenario without dag under load`() {
        // given
        val scenarioSpecification: ConfiguredScenarioSpecification = relaxedMockk(
            ScenarioSpecification::class, StepSpecificationRegistry::class
        ) {
            every { dagsUnderLoad } returns emptyList()
        }

        // when
        assertThrows<InvalidSpecificationException> {
            factoryInitializer.convertScenario("my-scenario", scenarioSpecification)
        }
    }

    @Test
    internal fun `given a step without parent in the loaded branch when creating its DAG then the DAG is a root under load`() {
        // given
        val scenario = testScenario()
        val stepSpecification = stepSpecification(tags = mapOf("zone" to "at"))

        // when
        val dag = factoryInitializer.createNewDag(
            "dag-1", stepSpecification, scenarioWithDagsUnderLoad("dag-1"), null, scenario
        )

        // then
        assertThat(dag).isEqualTo(
            DirectedAcyclicGraph(
                name = "dag-1",
                scenario = scenario,
                isRoot = true,
                isUnderLoad = true,
                isSingleton = false,
                tags = mapOf("zone" to "at")
            )
        )
    }

    @Test
    internal fun `given a step without parent out of the loaded branch when creating its DAG then the DAG is a root not under load`() {
        // when
        val dag = createDag(stepSpecification(), parentDag = null, dagsUnderLoad = arrayOf("dag-other"))

        // then
        assertThat(dag).hasNature(isRoot = true, isUnderLoad = false, isSingleton = false)
    }

    @Test
    internal fun `given a singleton step when creating its DAG then the DAG is a singleton`() {
        // when
        val dag = createDag(singletonStepSpecification(SingletonType.UNICAST), parentDag = null)

        // then
        assertThat(dag).hasNature(isRoot = true, isUnderLoad = false, isSingleton = true)
    }

    @Test
    internal fun `given a sequential singleton step when creating its DAG then the DAG is not a singleton`() {
        // when
        val dag = createDag(singletonStepSpecification(SingletonType.SEQUENTIAL), parentDag = null)

        // then
        assertThat(dag).hasNature(isRoot = true, isUnderLoad = false, isSingleton = false)
    }

    @Test
    internal fun `given a step with a non-singleton parent when creating its DAG then the DAG is not a root`() {
        // when
        val dag = createDag(
            stepSpecification(), parentDag = testDag(isUnderLoad = true), dagsUnderLoad = arrayOf("dag-1")
        )

        // then
        assertThat(dag).hasNature(isRoot = false, isUnderLoad = true, isSingleton = false)
    }

    @Test
    internal fun `given a step with a singleton parent not under load when creating its DAG then the DAG is a singleton but not a root`() {
        // when
        val dag = createDag(stepSpecification(), parentDag = testDag(isSingleton = true))

        // then
        assertThat(dag).hasNature(isRoot = false, isUnderLoad = false, isSingleton = true)
    }

    @Test
    internal fun `given a step with a singleton parent under load when creating its DAG then the DAG is a root but not a singleton`() {
        // when
        val dag = createDag(
            stepSpecification(),
            parentDag = testDag(isSingleton = true, isUnderLoad = true),
            dagsUnderLoad = arrayOf("dag-1")
        )

        // then
        assertThat(dag).hasNature(isRoot = true, isUnderLoad = true, isSingleton = false)
    }

    @Test
    internal fun `given a singleton step after a step under load when verifying its placement then it is refused`() {
        // given
        val singleton = singletonStepSpecification(SingletonType.UNICAST)
        every { singleton.name } returns "my-singleton"
        every { singleton.directedAcyclicGraphName } returns "my-dag"

        // when
        val exception = assertThrows<InvalidSpecificationException> {
            factoryInitializer.verifySingletonPlacement(testScenario("my-scenario"), singleton, testDag("my-dag", isUnderLoad = true))
        }

        // then
        assertThat(exception.message).isNotNull().startsWith(
            "The step 'my-singleton' of the scenario my-scenario is a singleton and cannot receive the records of the previous step."
        )
    }

    @Test
    internal fun `given a singleton step in another DAG than its parent not under load when verifying its placement then it is refused`() {
        // given
        val singleton = singletonStepSpecification(SingletonType.BROADCAST)
        every { singleton.directedAcyclicGraphName } returns "dag-2"

        // when, then
        assertThrows<InvalidSpecificationException> {
            factoryInitializer.verifySingletonPlacement(testScenario(), singleton, testDag("dag-1"))
        }
    }

    @Test
    internal fun `given steps allowed at their position when verifying their placement then they are accepted`() {
        val scenario = testScenario()
        val singleton = singletonStepSpecification(SingletonType.UNICAST)
        every { singleton.directedAcyclicGraphName } returns "my-dag"

        assertDoesNotThrow {
            factoryInitializer.verifySingletonPlacement(scenario, singleton, null)
            factoryInitializer.verifySingletonPlacement(scenario, singleton, testDag("my-dag"))
            factoryInitializer.verifySingletonPlacement(
                scenario, singletonStepSpecification(SingletonType.SEQUENTIAL), testDag(isUnderLoad = true)
            )
            factoryInitializer.verifySingletonPlacement(scenario, stepSpecification(), testDag(isUnderLoad = true))
        }
    }

    private fun createDag(
        stepSpecification: StepSpecification<Any?, Any?, *>,
        parentDag: DirectedAcyclicGraph?,
        vararg dagsUnderLoad: String
    ) = factoryInitializer.createNewDag(
        "dag-1", stepSpecification, scenarioWithDagsUnderLoad(*dagsUnderLoad), parentDag, testScenario()
    )

    private fun scenarioWithDagsUnderLoad(vararg dags: String): ConfiguredScenarioSpecification = relaxedMockk {
        every { dagsUnderLoad } returns dags.toList()
    }

    private fun stepSpecification(tags: Map<String, String> = emptyMap()): StepSpecification<Any?, Any?, *> =
        relaxedMockk { every { this@relaxedMockk.tags } returns tags }

    private fun singletonStepSpecification(type: SingletonType): StepSpecification<Any?, Any?, *> =
        relaxedMockk<StepSpecification<Any?, Any?, *>>(SingletonStepSpecification::class) {
            every { tags } returns emptyMap()
            every { (this@relaxedMockk as SingletonStepSpecification).isReallySingleton } answers { callOriginal() }
            every { (this@relaxedMockk as SingletonStepSpecification).singletonConfiguration } returns
                    SingletonConfiguration(type)
        }

    private fun Assert<DirectedAcyclicGraph>.hasNature(isRoot: Boolean, isUnderLoad: Boolean, isSingleton: Boolean) =
        all {
            prop(DirectedAcyclicGraph::isRoot).isEqualTo(isRoot)
            prop(DirectedAcyclicGraph::isUnderLoad).isEqualTo(isUnderLoad)
            prop(DirectedAcyclicGraph::isSingleton).isEqualTo(isSingleton)
        }
}
