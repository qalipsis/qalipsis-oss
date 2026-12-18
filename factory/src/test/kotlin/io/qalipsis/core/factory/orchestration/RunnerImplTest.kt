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

package io.qalipsis.core.factory.orchestration

import io.qalipsis.core.factory.configuration.FactoryConfiguration
import io.qalipsis.core.factory.campaign.Campaign
import io.qalipsis.core.campaigns.FactoryScenarioAssignment
import io.qalipsis.api.meters.Counter
import io.qalipsis.api.events.LimitedEventsPublisher
import io.mockk.every
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.containsExactly
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.confirmVerified
import io.mockk.slot
import io.qalipsis.api.context.CompletionContext
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepStartStopContext
import io.qalipsis.api.meters.CampaignMeterRegistry
import io.qalipsis.api.report.CampaignReportLiveStateRegistry
import io.qalipsis.api.report.ReportMessageSeverity
import io.qalipsis.api.retry.RetryPolicy
import io.qalipsis.api.runtime.DirectedAcyclicGraph
import io.qalipsis.api.sync.SuspendedCountLatch
import io.qalipsis.core.factory.ForwarderTestStep
import io.qalipsis.core.factory.TestStep
import io.qalipsis.core.factory.generate
import io.qalipsis.core.factory.noOutput
import io.qalipsis.core.factory.steps
import io.qalipsis.core.factory.steps.CatchExhaustedContextStep
import io.qalipsis.core.factory.steps.ReportingStepDecorator
import io.qalipsis.core.factory.testDag
import io.qalipsis.test.coroutines.TestDispatcherProvider
import io.qalipsis.test.mockk.WithMockk
import io.qalipsis.test.mockk.coVerifyNever
import io.qalipsis.test.mockk.coVerifyOnce
import io.qalipsis.test.mockk.relaxedMockk
import io.qalipsis.test.mockk.verifyOnce
import io.qalipsis.test.time.QalipsisTimeAssertions
import io.qalipsis.test.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.extension.RegisterExtension
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * @author Eric Jessé
 */
@WithMockk
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
internal class RunnerImplTest {

    @field:RegisterExtension
    val testCoroutineDispatcher = TestDispatcherProvider()

    private val meterRegistry = relaxedMockk<CampaignMeterRegistry>()

    private val reportLiveStateRegistry = relaxedMockk<CampaignReportLiveStateRegistry>()

    private val lossListener = slot<(Int) -> Unit>()

    private val eventsPublisher = relaxedMockk<LimitedEventsPublisher> {
        every { hasCapacity } returns true
        every { onEventsLost(capture(lossListener)) } returns Unit
    }

    private val factoryConfiguration = FactoryConfiguration().apply {
        zone = "ca"
    }

    private val campaign = Campaign(
        campaignKey = "my-campaign",
        broadcastChannel = "broadcast",
        feedbackChannel = "feedback",
        assignments = listOf(
            FactoryScenarioAssignment("my-scenario", listOf("dag-1")),
            FactoryScenarioAssignment("other-scenario", listOf("dag-2"))
        )
    )

    @Test
    @Timeout(30)
    internal fun `should execute the full dag asynchronously`() = testCoroutineDispatcher.runTest {
        // given
        val dag = testDag {
            generate("step-1", 1).all {
                forward("step-2").processError("step-3")
                delayed("step-4", 2, 600).all {
                    forward("step-5")
                    processError("step-6")
                }
            }
        }
        val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
        val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

        // when
        val executionDuration = measureTime {
            runner.run(minion, dag)
        }
        minion.join()

        // then
        // The execution of the runner operation should return before the complete DAG is complete.
        QalipsisTimeAssertions.assertShorterOrEqualTo(Duration.ofMillis(550), executionDuration)
        val steps = dag.steps()
        (1..6).forEach {
            steps["step-$it"].let { step ->
                step!!.assertExecutionCount(1)
                step.assertCompletionCount(1)
                step.assertNotExhaustedContext()
            }
        }
        steps["step-1"]!!.let {
            Assertions.assertEquals(Unit, it.received)
            it.assertHasParent(null)
        }
        steps["step-2"]!!.let {
            Assertions.assertEquals(1, it.received)
            it.assertHasParent("step-1")
        }
        steps["step-3"]!!.let {
            Assertions.assertEquals(1, it.received)
            it.assertHasParent("step-2")
        }
        steps["step-4"]!!.let {
            Assertions.assertEquals(1, it.received)
            it.assertHasParent("step-1")
        }
        steps["step-5"]!!.let {
            Assertions.assertEquals(2, it.received)
            it.assertHasParent("step-4")
        }
        steps["step-6"]!!.let {
            Assertions.assertEquals(2, it.received)
            it.assertHasParent("step-4")
        }
    }

    @Test
    @Timeout(30)
    internal fun `should execute the error processing only`() = testCoroutineDispatcher.runTest {
        // given
        val dag = testDag {
            noOutput<Int>("step-1", generateException = true).forward("step-2").processError("step-3").forward("step-4")
                .decoratedProcessError("step-5")
        }
        val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
        val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

        // when
        runner.run(minion, dag)
        minion.join()

        // then
        val steps = dag.steps()
        steps["step-1"]!!.all {
            assertExecutionCount(1)
            assertCompletionCount(1)
        }
        steps["step-2"]!!.all {
            assertNotExecuted()
            assertCompletionCount(1)
        }
        steps["step-3"]!!.all {
            assertExecutionCount(1)
            assertCompletionCount(1)
        }
        steps["step-4"]!!.all {
            assertNotExecuted()
            assertCompletionCount(1)
        }
        steps["step-5"]!!.all {
            assertExecutionCount(1)
            assertCompletionCount(1)
        }
    }

    @Test
    @Timeout(10)
    internal fun `should execute the normal steps after recovery`() = testCoroutineDispatcher.runTest {
        // given
        val dag = testDag {
            noOutput<Int>("step-1", generateException = true)
                .forward("step-2").recoverError("step-3", 2).forward("step-4")
        }
        val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
        val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

        // when
        runner.run(minion, dag)
        minion.join()

        // then
        val steps = dag.steps()
        steps["step-1"]!!.apply {
            assertExecutionCount(1)
            assertCompletionCount(1)
        }
        steps["step-2"]!!.apply {
            assertNotExecuted()
            assertCompletionCount(1)
        }
        steps["step-3"]!!.apply {
            assertExecutionCount(1)
            assertCompletionCount(1)
        }
        steps["step-4"]!!.apply {
            assertExecutionCount(1)
            assertCompletionCount(1)
            Assertions.assertEquals(2, received)
        }
    }

    @Test
    @Timeout(10)
    fun `given a failed step when the exhausted context is caught and recovered then the next steps are executed`() =
        testCoroutineDispatcher.runTest {
            // given
            val next = TestStep<Int, Unit>("step-3")

            // when
            runAndJoin(failThenCatchExhausted(next) { context ->
                context.isExhausted = false
                context.send(2)
            })

            // then
            next.apply {
                assertExecutionCount(1)
                assertCompletionCount(1)
                assertNotExhaustedContext()
                assertThat(received).isEqualTo(2)
            }
        }

    @Test
    @Timeout(10)
    fun `given a failed step when the exhausted context is recovered without output then the next steps are only completed`() =
        testCoroutineDispatcher.runTest {
            // given
            val next = TestStep<Int, Unit>("step-3")

            // when
            runAndJoin(failThenCatchExhausted(next) { context -> context.isExhausted = false })

            // then
            next.apply {
                assertNotExecuted()
                assertCompletionCount(1)
            }
        }

    @Test
    @Timeout(10)
    fun `given a failed step when the exhausted context is caught but not recovered then the next steps are only completed`() =
        testCoroutineDispatcher.runTest {
            // given
            val next = TestStep<Int, Unit>("step-3")
            val caughtErrors = AtomicInteger()

            // when
            runAndJoin(failThenCatchExhausted(next) { context -> caughtErrors.addAndGet(context.errors.size) })

            // then
            assertThat(caughtErrors.get()).isEqualTo(1)
            next.apply {
                assertNotExecuted()
                assertCompletionCount(1)
            }
        }

    @Test
    @Timeout(10)
    internal fun `should not execute next steps when there is no output but complete them`() =
        testCoroutineDispatcher.runTest {
            // given
            val dag = testDag {
                noOutput<Int>("step-1").blackhole("step-2").all {
                    forward("step-3").processError("step-4")
                    forward("step-5")
                }
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion, dag)
            withTimeout(500) {
                minion.join()
            }

            // then
            val steps = dag.steps()
            steps["step-1"]!!.apply {
                assertExecutionCount(1)
                assertCompletionCount(1)
            }
            (2..5).forEach {
                steps["step-$it"]!!.apply {
                    assertNotExecuted()
                    assertCompletionCount(1)
                }
            }
        }

    @Test
    @Timeout(10)
    internal fun `should use retry policy instead of executing the step directly`() = testCoroutineDispatcher.runTest {
        // given
        val contextSlot = slot<StepContext<Unit, Int>>()
        val retryableFunctionSlot = slot<suspend (StepContext<Unit, Int>) -> Unit>()
        val step1Latch = SuspendedCountLatch(1)
        val retryPolicy: RetryPolicy = relaxedMockk {
            coEvery {
                execute(capture(contextSlot), capture(retryableFunctionSlot))
            } coAnswers {
                step1Latch.decrement()
                val context: StepContext<Unit, Int> = firstArg()
                context.send(123)
            }
        }
        val dag = testDag {
            generate("step-1", output = 12, retryPolicy = retryPolicy)
                .forward("step-2")
        }
        val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
        val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

        // when
        runner.run(minion, dag)
        step1Latch.await()

        // then
        coVerifyOnce { retryPolicy.execute<Int, Int>(any(), any()) }
        val steps = dag.steps()
        steps["step-1"]!!.apply {
            assertNotExecuted()
            assertCompletionCount(1)
        }
        steps["step-2"]!!.apply {
            assertExecutionCount(1)
            assertCompletionCount(1)
            Assertions.assertEquals(123, received)
        }
    }

    @Test
    internal fun `should complete only once per minion even when there is no output`() =
        testCoroutineDispatcher.runTest {
            // given
            val dag = testDag {
                generate("step-1", 1).repeated("step-2", 4).forward("step-3").all {
                    forward("step-4").processError("step-5")
                    blackhole("step-6").all {
                        forward("step-7")
                        processError("step-8")
                    }
                }
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion1 = MinionImpl("my-minion-1", "my-campaign", "my-scenario", false, false)
            val minion2 = MinionImpl("my-minion-2", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion1, dag)
            runner.run(minion2, dag)
            withTimeout(500) {
                minion1.join()
                minion2.join()
            }

            // then
            val steps = dag.steps()
            (1..2).forEach {
                steps["step-$it"]!!.apply {
                    assertExecutionCount(2)
                    assertCompletionCount(2)
                }
            }
            (3..6).forEach {
                steps["step-$it"]!!.apply {
                    assertExecutionCount(8)
                    assertCompletionCount(2)
                }
            }
            (7..8).forEach {
                steps["step-$it"]!!.apply {
                    assertNotExecuted()
                    assertCompletionCount(2)
                }
            }
        }

    @Test
    fun `should forward a tail context when no tail output was generated`() =
        testCoroutineDispatcher.runTest {
            // given
            val dag = testDag {
                noOutput<Unit>("step-1").repeated("step-2", 4).forward("step-3").all {
                    forward("step-4").processError("step-5")
                    blackhole("step-6").all {
                        forward("step-7")
                        processError("step-8")
                    }
                }
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion1 = MinionImpl("my-minion-1", "my-campaign", "my-scenario", false, false)
            val minion2 = MinionImpl("my-minion-2", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion1, dag)
            runner.run(minion2, dag)
            withTimeout(500) {
                minion1.join()
                minion2.join()
            }

            // then
            val steps = dag.steps()
            steps["step-1"]!!.apply {
                assertExecutionCount(2)
                assertCompletionCount(2)
            }
            (2..8).forEach {
                steps["step-$it"]!!.apply {
                    assertExecutionCount(0)
                    assertCompletionCount(2)
                }
            }
        }

    @Test
    @Timeout(10)
    fun `given records before the tail when they are slower then the next steps complete after all of them`() =
        testCoroutineDispatcher.runTest {
            // given
            val witness = CompletionWitnessTestStep<Int>("step-4")
            val dag = testDag {
                generate("step-1", 1).repeated("step-2", 5).addNext(SlowBeforeTailTestStep<Int>("step-3").also {
                    it.addNext(witness)
                })
            }

            // when
            runAndJoin(dag)

            // then
            witness.apply {
                assertExecutionCount(5)
                assertCompletionCount(1)
                assertThat(executionsAtCompletion).containsExactly(5)
            }
        }

    @Test
    @Timeout(10)
    fun `given records without tail when slower than the generated tail then the next steps complete after them`() =
        testCoroutineDispatcher.runTest {
            // given
            val witness = CompletionWitnessTestStep<Int>("step-3")
            val dag = testDag {
                addStep(RecordsBeforeTailTestStep("step-1", recordsCount = 3, failing = false).also { root ->
                    root.addNext(SlowBeforeTailTestStep<Int>("step-2").also { it.addNext(witness) })
                })
            }

            // when
            runAndJoin(dag)

            // then
            witness.apply {
                assertExecutionCount(3)
                assertCompletionCount(1)
                assertThat(executionsAtCompletion).containsExactly(3)
            }
        }

    @Test
    @Timeout(10)
    fun `given records before a failure when slower than the exhausted tail then the next steps complete after them`() =
        testCoroutineDispatcher.runTest {
            // given
            val witness = CompletionWitnessTestStep<Int>("step-3")
            val dag = testDag {
                addStep(RecordsBeforeTailTestStep("step-1", recordsCount = 2, failing = true).also { root ->
                    root.addNext(SlowBeforeTailTestStep<Int>("step-2").also { it.addNext(witness) })
                })
            }

            // when
            runAndJoin(dag)

            // then
            witness.apply {
                assertExecutionCount(2)
                assertCompletionCount(1)
                assertThat(executionsAtCompletion).containsExactly(2)
            }
        }

    @Test
    @Timeout(30)
    fun `given a minion interrupted to fail its records when records are in flight then they are counted as failures`() =
        testCoroutineDispatcher.runTest {
            // given
            val blockingStep = BlockingTestStep<Int>("step-2")
            val dag = testDag {
                addStep(RecordsAndTailTestStep("step-1", recordsCount = 2).also { it.addNext(reported(blockingStep)) })
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)
            runner.failRecordsOfInterruptedMinions()
            runner.run(minion, dag)
            // The records before the tail are being executed, the tail waits for them.
            repeat(2) { blockingStep.entered.receive() }

            // when
            interruptWhileBlocked(minion, blockingStep)

            // then
            coVerifyOnce {
                reportLiveStateRegistry.recordFailedStepExecution("my-campaign", "my-scenario", "step-2", 1)
            }
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given a minion interrupted without failing its records when records are in flight then they are ignored`() =
        testCoroutineDispatcher.runTest {
            // given
            val blockingStep = BlockingTestStep<Int>("step-2")
            val dag = testDag {
                addStep(RecordsAndTailTestStep("step-1", recordsCount = 2).also { it.addNext(reported(blockingStep)) })
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)
            runner.run(minion, dag)
            repeat(2) { blockingStep.entered.receive() }

            // when
            interruptWhileBlocked(minion, blockingStep)

            // then
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given a minion completed when records are still generated then an error is reported`() =
        // The jobs waiting for the completion of the refused records are never completed, and are cancelled after the test.
        testCoroutineDispatcher.run {
            // given
            val generator = GatedRecordsTestStep("step-1")
            val nextStep = SignalingTestStep<Int>("step-2")
            val dag = testDag {
                addStep(generator.also { it.addNext(reported(nextStep)) })
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)
            runner.run(minion, dag)
            nextStep.entered.receive()

            // when
            minion.stop(interrupt = false)
            generator.gate.complete(Unit)
            generator.completed.await()

            // then
            // The refused record is reported by the coroutine consuming the output, concurrently to the step.
            coVerify(exactly = 1, timeout = 2000) {
                reportLiveStateRegistry.put(
                    "my-campaign",
                    "my-scenario",
                    "step-2",
                    ReportMessageSeverity.ERROR,
                    "dropped-records-step-2",
                    "1 record(s) could not be processed, because their minion completed before"
                )
            }
            coVerifyNever { reportLiveStateRegistry.recordFailedStepExecution(any(), any(), any(), any(), any()) }
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given a minion completing normally when all the records are processed then neither error nor failure is reported`() =
        testCoroutineDispatcher.runTest {
            // given
            val generator = GatedRecordsTestStep("step-1").also { it.gate.complete(Unit) }
            val dag = testDag {
                addStep(generator.also { it.addNext(reported(TestStep<Int, Unit>("step-2"))) })
            }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            runner.failRecordsOfInterruptedMinions()
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion, dag)
            withTimeout(5000) {
                minion.join()
            }

            // then
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given events not exported fast enough when running then the steps wait and the slowdown is reported`() =
        testCoroutineDispatcher.run {
            // given
            val capacity = CompletableDeferred<Unit>()
            every { eventsPublisher.hasCapacity } returns false
            coEvery { eventsPublisher.awaitCapacity() } coAnswers { capacity.await() }
            val step = SignalingTestStep<Unit>("step-1")
            val dag = testDag { addStep(step) }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            runner.init(campaign)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion, dag)
            delay(100)

            // then
            step.assertExecutionCount(0)

            // when
            capacity.complete(Unit)
            withTimeout(5000) { minion.join() }
            runner.close(campaign)

            // then
            step.assertExecutionCount(1)
            coVerifyOnce {
                reportLiveStateRegistry.put(
                    "my-campaign", "my-scenario", "", ReportMessageSeverity.INFO,
                    match<String> { it.contains("in the zone ca") && it.contains("1 steps were delayed") }
                )
            }
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given events exported fast enough when the campaign is closed then nothing is reported`() =
        testCoroutineDispatcher.runTest {
            // given
            val step = SignalingTestStep<Unit>("step-1")
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            runner.init(campaign)
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)

            // when
            runner.run(minion, testDag { addStep(step) })
            withTimeout(5000) { minion.join() }
            runner.close(campaign)

            // then
            step.assertExecutionCount(1)
            coVerifyNever { eventsPublisher.awaitCapacity() }
            confirmVerified(reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given lost events when the campaign is closed then the losses are reported in all its scenarios`() =
        testCoroutineDispatcher.runTest {
            // given
            val lossCounter = relaxedMockk<Counter>()
            every { meterRegistry.counter("", "", "_events-export-lost", any<Map<String, String>>()) } returns lossCounter
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            lossListener.captured(1000) // Lost before the campaign.
            runner.init(campaign)

            // when
            lossListener.captured(3)
            lossListener.captured(4)
            runner.close(campaign)
            lossListener.captured(1000) // Lost after the campaign.

            // then
            verifyOnce { lossCounter.increment(3.0) }
            verifyOnce { lossCounter.increment(4.0) }
            listOf("my-scenario", "other-scenario").forEach { scenario ->
                coVerifyOnce {
                    reportLiveStateRegistry.put(
                        "my-campaign", scenario, "", ReportMessageSeverity.WARN,
                        "7 events of the campaign could not be exported by a factory in the zone ca and are lost"
                    )
                }
            }
            confirmVerified(lossCounter, reportLiveStateRegistry)
        }

    @Test
    @Timeout(30)
    fun `given a step waiting for the export of the events when the minion is interrupted then the record is reported`() =
        testCoroutineDispatcher.run {
            // given
            val waiting = CompletableDeferred<Unit>()
            every { eventsPublisher.hasCapacity } returns false
            coEvery { eventsPublisher.awaitCapacity() } coAnswers {
                waiting.complete(Unit)
                awaitCancellation()
            }
            val step = SignalingTestStep<Unit>("step-1")
            val dag = testDag { addStep(reported(step)) }
            val runner = RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration)
            runner.failRecordsOfInterruptedMinions()
            val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)
            runner.run(minion, dag)
            waiting.await()

            // when
            minion.stop(interrupt = true)

            // then
            coVerify(exactly = 1, timeout = 2000) {
                reportLiveStateRegistry.recordFailedStepExecution("my-campaign", "my-scenario", "step-1", 1, any())
            }
            step.assertExecutionCount(0)
        }

    /**
     * Interrupts [minion], while the records being executed by [blockingStep] are still not released.
     */
    private suspend fun interruptWhileBlocked(minion: MinionImpl, blockingStep: BlockingTestStep<*>) {
        minion.stop(interrupt = true)
        blockingStep.release.complete(Unit)
        // Lets the cancelled jobs complete.
        delay(100)
    }

    /**
     * Wraps [step] into a started [ReportingStepDecorator], reporting to a registry other than [reportLiveStateRegistry].
     */
    private suspend fun <I, O> reported(step: TestStep<I, O>): ReportingStepDecorator<I, O> =
        ReportingStepDecorator(step, false, relaxedMockk(), relaxedMockk(), relaxedMockk()).also {
            it.start(StepStartStopContext("my-campaign", "my-scenario", "my-dag", step.name, 1))
        }

    /**
     * Creates a DAG with a failing step, then one executing [block] on the exhausted context, then [next].
     */
    private fun failThenCatchExhausted(next: TestStep<Int, Unit>, block: suspend (StepContext<*, Int>) -> Unit) = testDag {
        addStep(TestStep<Unit, Int>("step-1", generateException = true).also { root ->
            root.addNext(CatchExhaustedContextStep("step-2", block).also { it.addNext(next) })
        })
    }

    private suspend fun CoroutineScope.runAndJoin(dag: DirectedAcyclicGraph) {
        val minion = MinionImpl("my-minion", "my-campaign", "my-scenario", false, false)
        RunnerImpl(this, meterRegistry, reportLiveStateRegistry, listOf(eventsPublisher), factoryConfiguration).run(minion, dag)
        withTimeout(5000) {
            minion.join()
        }
    }

    /**
     * Step generating [recordsCount] records that are not the tail, then failing when [failing] is true.
     */
    private class RecordsBeforeTailTestStep(id: String, private val recordsCount: Int, private val failing: Boolean) :
        TestStep<Unit, Int>(id) {

        override suspend fun execute(context: StepContext<Unit, Int>) {
            super.execute(context)
            context.isTail = false
            repeat(recordsCount) { context.send(it) }
            context.isTail = true
            if (failing) {
                throw RuntimeException()
            }
        }
    }

    /**
     * Step generating [recordsCount] records that are not the tail, then a record as tail.
     */
    private class RecordsAndTailTestStep(id: String, private val recordsCount: Int) : TestStep<Unit, Int>(id) {

        override suspend fun execute(context: StepContext<Unit, Int>) {
            super.execute(context)
            context.isTail = false
            repeat(recordsCount) { context.send(it) }
            context.isTail = true
            context.send(recordsCount)
        }
    }

    /**
     * Step generating a first record, then a second one once [gate] is open.
     */
    private class GatedRecordsTestStep(id: String) : TestStep<Unit, Int>(id) {

        val gate = CompletableDeferred<Unit>()

        val completed = CompletableDeferred<Unit>()

        override suspend fun execute(context: StepContext<Unit, Int>) {
            super.execute(context)
            context.isTail = false
            context.send(0)
            gate.await()
            context.send(1)
            context.isTail = true
            completed.complete(Unit)
        }
    }

    /**
     * Step signaling each of its executions.
     */
    private open class SignalingTestStep<I>(id: String) : TestStep<I, Unit>(id) {

        val entered = Channel<Unit>(Channel.UNLIMITED)

        override suspend fun execute(context: StepContext<I, Unit>) {
            super.execute(context)
            entered.send(Unit)
        }
    }

    /**
     * Step blocking each of its executions until it is cancelled, then until [release] is completed, in order to
     * simulate a slow cancellation.
     */
    private class BlockingTestStep<I>(id: String) : SignalingTestStep<I>(id) {

        val release = CompletableDeferred<Unit>()

        override suspend fun execute(context: StepContext<I, Unit>) {
            super.execute(context)
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { release.await() }
            }
        }
    }

    /**
     * Step forwarding its input, and delaying the records that are not the tail.
     */
    private class SlowBeforeTailTestStep<I>(id: String) : ForwarderTestStep<I>(id) {

        override suspend fun execute(context: StepContext<I, I>) {
            if (!context.isTail) {
                delay(RECORDS_BEFORE_TAIL_DELAY_MS)
            }
            super.execute(context)
        }
    }

    /**
     * Step recording its count of executions at the time it is completed.
     */
    private class CompletionWitnessTestStep<I>(id: String) : TestStep<I, Unit>(id) {

        private val executions = AtomicInteger()

        val executionsAtCompletion: MutableList<Int> = CopyOnWriteArrayList()

        override suspend fun execute(context: StepContext<I, Unit>) {
            super.execute(context)
            executions.incrementAndGet()
        }

        override suspend fun complete(completionContext: CompletionContext) {
            super.complete(completionContext)
            executionsAtCompletion += executions.get()
        }
    }

    private companion object {

        const val RECORDS_BEFORE_TAIL_DELAY_MS = 100L
    }
}
