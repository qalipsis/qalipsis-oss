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

package io.qalipsis.core.scenario.descriptor.steps

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasMessage
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import assertk.assertions.isNull
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepError
import io.qalipsis.api.meters.steps.TimerMeterStepSpecificationImpl
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.expression.ExpressionEvaluationException
import io.qalipsis.api.steps.CatchExhaustedContextStepSpecification
import io.qalipsis.api.steps.EvolutionVerificationStepSpecificationImpl
import io.qalipsis.api.steps.FilterStepSpecification
import io.qalipsis.api.steps.FlatMapStepSpecification
import io.qalipsis.api.steps.OnEachStepSpecification
import io.qalipsis.api.steps.SimpleStepSpecification
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.ValidationStepSpecification
import io.qalipsis.api.steps.VerificationStepSpecification
import io.qalipsis.core.scenario.descriptor.TestAssembler
import io.qalipsis.test.mockk.verifyOnce
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.slf4j.LoggerFactory
import java.time.Duration

/**
 * Verifies the errors of the core steps, when the scenario is loaded and when the steps are executed.
 */
internal class CoreStepsBindingTest {

    @ParameterizedTest
    @MethodSource("errors")
    internal fun `should refuse a wrong usage with its location`(load: String, message: String) {
        val exception = assertThrows<DescriptorException> { assembler.assemble(load = load) }

        assertThat(exception.message).isEqualTo("test.yaml:$message")
    }

    @Test
    internal fun `given unsatisfied rules when validating then there is an error for each one`() {
        val step = bind<ValidationStepSpecification<Any?>>(
            "validate: [ input > 5, input < 3, { expression: input > 10, message: 'Too small: {{ input }}' } ]"
        )

        assertThat(step.specification(1)).containsExactly(
            StepError("The condition `input > 5` is not satisfied"), StepError("Too small: 1")
        )
        assertThat(step.specification(2).map { it.message }.last()).isEqualTo("Too small: 2")
    }

    @Test
    internal fun `given unsatisfied rules when verifying then a single error is thrown with all the messages`() = runTest {
        val step = bind<VerificationStepSpecification<Any?, Any?>>(
            "verify: [ input > 5, input < 3, { expression: input > 10, message: 'Too small: {{ input }}' } ]"
        )

        val error = assertThrows<AssertionError> { step.verificationBlock(1) }
        assertThat(error).hasMessage("The condition `input > 5` is not satisfied; Too small: 1")
    }

    @Test
    internal fun `given a result of the wrong type when executing then the expression is in the error`() {
        val filter = bind<FilterStepSpecification<Any?>>("filter: input.value")
        val flatMap = bind<FlatMapStepSpecification<Any?, Any?>>("flatMap: input")
        val flatten = bind<FlatMapStepSpecification<Any?, Any?>>("flatten:")

        assertThat(assertThrows<ExpressionEvaluationException> { filter.specification(mapOf("value" to "yes")) })
            .hasMessage("The expression `input.value` should return a boolean, but returned String")
        assertThat(assertThrows<ExpressionEvaluationException> { flatMap.block(null) })
            .hasMessage("The expression `input` should return a list, but returned null")
        assertThat(assertThrows<IllegalArgumentException> { flatten.block(1) })
            .hasMessage("A list or a map is expected as input, but was Int")
    }

    @Test
    internal fun `given the last context of a minion when sending several values then only the last one is the tail`() = runTest {
        val step = bind<SimpleStepSpecification<Any?, Any?>>("execute: { forEach: input }")
        val sent = mutableListOf<Pair<Any?, Boolean>>()
        var tail = true
        val context = mockk<StepContext<Any?, Any?>>(relaxed = true) {
            every { isTail } answers { tail }
            every { isTail = any() } answers { tail = firstArg() }
        }
        coEvery { context.receive() } returns listOf(1, 2, 3)
        coEvery { context.send(any()) } answers { sent += firstArg<Any?>() to tail }

        step.specification(context)

        assertThat(sent).containsExactly(1L to false, 2L to false, 3L to true)
        assertThat(tail).isEqualTo(true)
    }

    @Test
    internal fun `given an exhausted context when catching it then it is recovered unless refused`() = runTest {
        val sent = mutableListOf<Any?>()
        val context = mockk<StepContext<Any?, Any?>>(relaxed = true)
        coEvery { context.send(any()) } answers { sent += firstArg<Any?>() }

        bind<CatchExhaustedContextStepSpecification<Any?>>("catchExhaustedContext: { send: \"'fallback'\" }").block(context)
        verifyOnce { context.isExhausted = false }
        assertThat(sent).containsExactly("fallback")

        bind<CatchExhaustedContextStepSpecification<Any?>>("catchExhaustedContext: { recover: false }").block(context)
        verifyOnce { context.isExhausted = false }
        assertThat(sent).containsExactly("fallback")
    }

    @Test
    internal fun `given integers and decimals when verifying the evolution then they are comparable`() {
        @Suppress("UNCHECKED_CAST")
        val step = bind<EvolutionVerificationStepSpecificationImpl<*, *>>(
            "verifyIncreasing: { name: up, key: 1, value: input, orderedBy: input }"
        ) as EvolutionVerificationStepSpecificationImpl<Any?, Comparable<Any>>

        assertThat(step.valueExtractor(10)!!.compareTo(step.valueExtractor(10.5)!!)).isLessThan(0)
        assertThat(step.valueExtractor(11)!!.compareTo(step.valueExtractor(10.5)!!)).isGreaterThan(0)
        assertThat(step.valueExtractor("b")!!.compareTo("a")).isGreaterThan(0)
        assertThat(step.valueExtractor(null)).isNull()
        assertThat(assertThrows<ExpressionEvaluationException> { step.valueExtractor(listOf(1)) }.message!!.substringBefore(", but"))
            .isEqualTo("The expression `input` should return a number, a text, a date or a duration")
    }

    @Test
    internal fun `given a number when recording a timer then it is in milliseconds`() {
        @Suppress("UNCHECKED_CAST")
        val step = bind<TimerMeterStepSpecificationImpl<*>>("timer: { name: t, value: input }") as TimerMeterStepSpecificationImpl<Any?>
        val context = mockk<StepContext<Any?, Any?>>(relaxed = true)

        assertThat(step.block(context, 5)).isEqualTo(Duration.ofMillis(5))
        assertThat(step.block(context, 1.5)).isEqualTo(Duration.ofNanos(1_500_000))
        assertThat(step.block(context, Duration.ofSeconds(2))).isEqualTo(Duration.ofSeconds(2))
    }

    @Test
    internal fun `given a disabled level when logging each input then the message is not created`() {
        val logger = LoggerFactory.getLogger("test.orders") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        logger.level = Level.INFO
        val info = bind<OnEachStepSpecification<Any?>>("onEach: { log: 'Order {{ input.id }}', logger: test.orders }")
        val debug = bind<OnEachStepSpecification<Any?>>("onEach: { log: 'Order {{ input.id }}', logger: test.orders, level: DEBUG }")

        // The message cannot be created from this input.
        debug.statement(emptyMap<String, Any>())
        assertThat(appender.list).isEmpty()

        info.statement(mapOf("id" to 7))
        assertThat(appender.list.map { it.level to it.formattedMessage }).containsExactly(Level.INFO to "Order 7")
        logger.detachAppender(appender)
    }

    /**
     * Returns the specification of the step, declared after a `pipe` because most of the steps cannot start a chain.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <S : StepSpecification<*, *, *>> bind(step: String): S =
        assembler.assemble(load = "- pipe:\n- $step").rootSteps.single().nextSteps.single() as S

    companion object {

        private lateinit var assembler: TestAssembler

        @BeforeAll
        @JvmStatic
        internal fun start() {
            assembler = TestAssembler("qalipsis.secrets.token" to "s3cr3t-token")
        }

        @AfterAll
        @JvmStatic
        internal fun close() {
            assembler.close()
        }

        /**
         * The step is written at the line 6.
         */
        private fun next(step: String, message: String) = Arguments.of("- pipe:\n- $step", "6:$message")

        /**
         * Provides the steps under load and the expected error, starting with its line and column.
         */
        @JvmStatic
        fun errors() = listOf(
            // Missing, unknown or incompatible properties.
            next("filter:", "10: The property 'expression' is missing"),
            next("map: { value: 1 }", "10: The property 'value' is unknown for the step 'map', expected: expression, name, timeout, " +
                    "iterate, retry, tags, report, singleton"),
            next("pace: {}", "9: One of the properties constant, accelerating, expression is expected"),
            next("pace: { constant: 1s, expression: 1 }", "25: The properties 'constant' and 'expression' cannot be used together"),
            next("shelve: { values: { a: 1 }, value: 1 }", "31: The properties 'values' and 'value' cannot be used together"),
            next("shelve: { values: {} }", "21: At least one value is expected"),
            next("shelve: { value: 1 }", "11: One of the properties key, values is expected"),
            next("shelve: ' '", "11: The key should not be blank"),
            next("unshelve: { keys: [] }", "21: At least one key is expected"),
            next("execute: []", "12: At least one expression is expected"),
            next("execute:", "11: The property 'send' is missing"),
            next("execute: { send: 1, as: a }", "23: The property 'as' is only used with 'forEach'"),
            next("execute: { forEach: input, as: input }", "34: The name of variable 'input' is not valid"),
            next("validate: []", "13: At least one condition is expected"),
            next("verify: { that: [ { message: a } ] }", "21: The property 'expression' is missing"),
            // Expressions.
            next("filter: \"'a'\"", "11: The expression `'a'` should return a boolean, but returned String"),
            next("flatMap: 1", "12: The expression `1` should return a list, but returned Long"),
            next("map: context.minionId", "8: undeclared reference to 'context' (in container '') (line 1, column 1 of the expression)"),
            next("delay: \"{{ input.delay }}\"", "10: The value has to be known when the scenario is loaded, it cannot depend on the " +
                    "input, the context or a random value"),
            // Constraints.
            next("delay: 0ms", "3: The delay should be at least 1 ms long"),
            next("randomDelay: { min: 2s }", "3: The maximal random delay should not be shorter than the minimal one"),
            next("collect:", "3: Either the timeout or the batch size or both should be set."),
            next("collect: { batchSize: 0 }", "25: The value of 'batchSize' should be at least 1"),
            next(
                "pace: { accelerating: { startPeriodMs: 1, accelerator: 0, minPeriodMs: 1 } }",
                "58: The value of 'accelerator' should be positive"
            ),
            next("onEach: { log: a, level: LOUD }", "28: The value 'LOUD' is not a valid Level"),
            next("onEach: \"{{ secret('token') }}\"", "11: A secret cannot be used in 'log', which is displayed"),
            next(
                "verify: { that: [ { expression: input, message: \"{{ secret('token') }}\" } ] }",
                "51: A secret cannot be used in 'message', which is displayed"
            ),
            next(
                "verifyIncreasing: { name: a, key: 1, value: 1, percentile: 101 }",
                "3: The percentile should be greater than 0 and less than or equal to 100, but was 101.0"
            ),
            // References to other steps.
            next("zip: { on: other }", "14: The step 'other' does not exist in the scenario"),
            next("zip: { on: {} }", "14: The property 'steps' is missing"),
            next("zip: { name: a, on: a }", "23: The step 'a' cannot be used here, because it is executed after this step"),
            next(
                "innerJoin: { using: 1, on: later, having: 1 }\n- pipe: { name: later }",
                "30: The step 'later' cannot be used here, because it is executed after this step"
            ),
            next("zipLast: { on: { steps: [ pipe: , unknown: ] } }", "37: The step 'unknown' is unknown, expected: "
                    + STEPS.joinToString()),
            // Meters.
            next("counter: { name: a }", "12: The property 'value' is missing"),
            next("counter: { name: a, value: 1 }\n- pipe: { name: a }", "18").let {
                Arguments.of(it.get()[0], "7:17: The step name 'a' is already used at test.yaml:6:20")
            },
            next("rate: { name: a, value: { totalDelta: 1 } }", "27: The property 'observedDelta' is missing"),
            expectation("{ statistic: median, isEqual: 1 }", "65: The statistic 'median' is unknown, expected: max, mean, percentile(...)"),
            expectation("{ statistic: percentile(0), isEqual: 1 }", "65: The percentile should be greater than 0 and at most 100"),
            expectation("{ statistic: mean }", "52: One of the properties isEqual, isGreaterThan, isGreaterThanOrEqual, isLessThan, " +
                    "isLessThanOrEqual, isBetween, isNotBetween is expected"),
            expectation("{ statistic: mean, isBetween: [ 1 ] }", "82: Two values are expected: the lower and the upper bounds"),
            expectation("{ statistic: mean, isBetween: [ 2, 1 ] }", "82: The lower bound should not be greater than the upper one")
        )

        /**
         * Expects an error in the expectations of a meter. The spaces before the expectation only keep the columns easy to compute.
         */
        private fun expectation(expectation: String, message: String) =
            next("summary: { name: a, value: 1, shouldSatisfy: [   $expectation ] }", message)

        private val STEPS = listOf(
            "blackHole", "catchExhaustedContext", "collect", "counter", "delay", "execute", "filter", "filterNotNull", "flatMap",
            "flatten", "gauge", "innerJoin", "logErrors", "map", "mapWithContext", "onEach", "pace", "pipe", "randomDelay", "rate",
            "recover", "returns", "shelve", "singletonPipe", "stage", "summary", "test.capture", "test.failure", "test.records",
            "test.source", "throughput", "timer", "unshelve", "validate", "verify", "verifyAndMap", "verifyDecreasing", "verifyIncreasing", "zip",
            "zipLast"
        )
    }
}
