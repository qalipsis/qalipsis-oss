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

import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.meters.steps.GaugeOperation
import io.qalipsis.api.meters.steps.RateIncrement
import io.qalipsis.api.meters.steps.counter
import io.qalipsis.api.meters.steps.gauge
import io.qalipsis.api.meters.steps.rate
import io.qalipsis.api.meters.steps.summary
import io.qalipsis.api.meters.steps.throughput
import io.qalipsis.api.meters.steps.timer
import io.qalipsis.api.scenario.ScenarioLoader
import io.qalipsis.api.scenario.ScenarioLoaderProvider
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.scenario
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.acceleratingPace
import io.qalipsis.api.steps.blackHole
import io.qalipsis.api.steps.catchExhaustedContext
import io.qalipsis.api.steps.collect
import io.qalipsis.api.steps.constantPace
import io.qalipsis.api.steps.delay
import io.qalipsis.api.steps.execute
import io.qalipsis.api.steps.filter
import io.qalipsis.api.steps.filterNotNull
import io.qalipsis.api.steps.flatMap
import io.qalipsis.api.steps.flatten
import io.qalipsis.api.steps.innerJoin
import io.qalipsis.api.steps.logErrors
import io.qalipsis.api.steps.map
import io.qalipsis.api.steps.mapWithContext
import io.qalipsis.api.steps.onEach
import io.qalipsis.api.steps.pace
import io.qalipsis.api.steps.pipe
import io.qalipsis.api.steps.randomDelay
import io.qalipsis.api.steps.recover
import io.qalipsis.api.steps.returns
import io.qalipsis.api.steps.shelve
import io.qalipsis.api.steps.singletonPipe
import io.qalipsis.api.steps.stage
import io.qalipsis.api.steps.unshelve
import io.qalipsis.api.steps.unshelveAndDelete
import io.qalipsis.api.steps.validate
import io.qalipsis.api.steps.verify
import io.qalipsis.api.steps.verifyAndMap
import io.qalipsis.api.steps.verifyDecreasing
import io.qalipsis.api.steps.verifyIncreasing
import io.qalipsis.api.steps.zip
import io.qalipsis.api.steps.zipLast
import io.qalipsis.core.scenario.descriptor.TestCaptureBinder
import kotlinx.coroutines.flow.asFlow
import java.time.Duration
import java.time.Instant

/**
 * Steps written in YAML and in Kotlin, which should be equivalent.
 *
 * @property name unique name of the case, in kebab case
 * @property yaml items of the key `load`
 * @property outputs texts of the values sent by the last step, in any order, or `null` when the steps cannot be executed
 * @property background items of the key `background`
 * @property failing whether a step fails, making the campaign fail although the next steps are executed
 * @property kotlin creates the steps from the scenario under load and the scenario itself, and returns the last one
 */
internal class StepCase(
    val name: String,
    val yaml: String,
    val outputs: List<String>?,
    val background: String = "[]",
    val failing: Boolean = false,
    val kotlin: (load: ScenarioSpecification, scenario: ScenarioSpecification) -> StepSpecification<*, *, *>
) {
    override fun toString() = name
}

private val ORDER = mapOf("id" to 7, "price" to 10.5, "items" to listOf("a", "b"))

private const val ORDER_YAML = "- returns: { value: { id: 7, price: 10.5, items: [ a, b ] } }"

/**
 * Kotlin equivalent of [ORDER_YAML].
 */
private fun ScenarioSpecification.order(): StepSpecification<*, Map<String, Any>, *> = returns(ORDER)

/**
 * Starts a chain with several records, for the steps working on more than one.
 */
private fun ScenarioSpecification.numbers(): StepSpecification<*, Int, *> = execute { context -> context.sendEach(1, 2, 3) }

/**
 * Only the last value is the tail, else the next steps would complete after the first one.
 */
private suspend fun <O> StepContext<*, O>.sendEach(vararg values: O) {
    val wasTail = isTail
    values.forEachIndexed { index, value ->
        isTail = wasTail && index == values.lastIndex
        send(value)
    }
}

/**
 * Creates a case whose Kotlin scenario does not need the steps in background.
 */
private fun case(
    name: String, yaml: String, vararg outputs: String, background: String = "[]", failing: Boolean = false,
    kotlin: (ScenarioSpecification) -> StepSpecification<*, *, *>
) = StepCase(name, yaml, outputs.toList(), background, failing) { load, _ -> kotlin(load) }

internal val STEP_CASES: List<StepCase> = listOf(
    case("returns-expression", "- returns: context.scenarioName.size() * 0 + 5", "5") { it.returns<Int> { 5 } },
    case("returns-value", "- returns: { value: 'index {{ context.stepIterationIndex }}' }", "index 0") {
        it.returns<String> { context -> "index ${context.stepIterationIndex}" }
    },
    case("execute-root", "- execute: [ 1, \"'two'\" ]", "1", "two") {
        it.execute<Any> { context -> context.sendEach(1, "two") }
    },
    case("execute-next", "$ORDER_YAML\n- execute: [ input.id, input.price ]", "7", "10.5") {
        it.order().execute<Map<String, Any>, Any?> { context ->
            val input = context.receive()
            context.sendEach(input["id"], input["price"])
        }
    },
    case("execute-for-each", "$ORDER_YAML\n- execute: { forEach: input.items }", "a", "b") {
        it.order().execute<Map<String, Any>, Any?> { context ->
            context.sendEach(*(context.receive()["items"] as List<*>).toTypedArray())
        }
    },
    case(
        "execute-for-each-as",
        "$ORDER_YAML\n- execute: { forEach: input.items, as: sku, send: [ sku + '-' + toString(input.id), context.stepIterationIndex ] }",
        "a-7", "0", "b-7", "0"
    ) {
        it.order().execute<Map<String, Any>, Any?> { context ->
            val input = context.receive()
            val values = (input["items"] as List<*>).flatMap { item -> listOf("$item-${input["id"]}", context.stepIterationIndex) }
            context.sendEach(*values.toTypedArray())
        }
    },
    case("pipe-root", "- pipe:\n- map: \"'piped'\"", "piped") { it.pipe<Unit>().map { "piped" } },
    case("pipe-next", "- returns: 1\n- pipe:", "1") { it.returns(1).pipe() },
    // After a step under load, the singleton minion never receives the record and the campaign does not complete.
    StepCase("singleton-pipe", "- returns: 1\n- singletonPipe:", null) { load, _ -> load.returns(1).singletonPipe() },
    case("black-hole", "- returns: 1\n- blackHole:") { it.returns(1).blackHole() },
    case("stage", "- stage: [ returns: 1, map: input + 1 ]\n- stage: { name: next, steps: [ map: input * 10 ] }", "20") {
        it.stage { returns(1).map { value -> value + 1 } }.stage("next") { map { value -> value * 10 } }
    },
    case("split", "- returns: 1\n  split:\n    - map: input + 1\n- map: input * 10", "10") {
        it.returns(1).split { map { value -> value + 1 } }.map { value -> value * 10 }
    },

    case("map", "$ORDER_YAML\n- map: input.price * 2.0", "21.0") { it.order().map { input -> input["price"] as Double * 2 } },
    case("map-identity", "- returns: 1\n- map:", "1") { it.returns(1).map<Int, Int>() },
    case("map-with-context", "- returns: 1\n- mapWithContext: input + context.stepIterationIndex", "1") {
        it.returns(1).mapWithContext { context, input -> input + context.stepIterationIndex }
    },
    case("flat-map", "$ORDER_YAML\n- flatMap: input.items", "a", "b") {
        it.order().flatMap { input -> (input["items"] as List<*>).asFlow() }
    },
    case("flatten-list", "- returns: '[1, 2, 3]'\n- flatten:", "1", "2", "3") { it.returns(listOf(1, 2, 3)).flatten() },
    case("flatten-map", "- returns: { value: { a: 1, b: 2 } }\n- flatten:", "(a, 1)", "(b, 2)") {
        it.returns(mapOf("a" to 1, "b" to 2)).flatten()
    },
    case("filter", "- execute: [ 1, 2, 3 ]\n- filter: input > 1", "2", "3") { it.numbers().filter { input -> input > 1 } },
    case("filter-not-null", "- execute: [ 1, 'null', 3 ]\n- filterNotNull:", "1", "3") {
        it.execute<Int?> { context -> context.sendEach(1, null, 3) }.filterNotNull()
    },
    case("on-each", "- returns: 1\n- onEach: 'Received {{ input }}'", "1") { it.returns(1).onEach { } },
    case("collect", "- returns: 1\n- collect: { timeout: 100ms, batchSize: 3 }", "[1]") {
        it.returns(1).collect(Duration.ofMillis(100), 3)
    },
    case("collect-timeout", "- returns: 1\n- collect: { timeout: 100ms }", "[1]") {
        it.returns(1).collect(Duration.ofMillis(100))
    },
    case("collect-batch", "- returns: 1\n- collect: { batchSize: 1 }", "[1]") { it.returns(1).collect(batchSize = 1) },

    case("shelve-input", "- returns: 1\n- shelve: a\n- map: input + 1\n- unshelve: a", "(2, 1)") {
        it.returns(1).shelve("a").map { input -> input + 1 }.unshelve<Int, Int>("a")
    },
    case(
        "shelve-value", "$ORDER_YAML\n- shelve: { key: a, value: input.id }\n- map: 0\n- unshelve: { key: a, delete: false }", "(0, 7)"
    ) {
        it.order().shelve("a") { input -> input["id"] }.map { 0 }.unshelve<Int, Int>("a", false)
    },
    case(
        "shelve-values",
        "$ORDER_YAML\n- shelve: { values: { a: '{{ input.id }}', b: fix } }\n- map: 0\n- unshelve: { keys: [ a, b ] }",
        "(0, {a=7, b=fix})"
    ) {
        it.order().shelve { input -> mapOf("a" to input["id"], "b" to "fix") }.map { 0 }.unshelve("a", "b")
    },
    case(
        "unshelve-and-delete", "- returns: 1\n- shelve: a\n- unshelve: { keys: [ a ], delete: true }", "(1, {a=1})"
    ) {
        it.returns(1).shelve("a").unshelveAndDelete("a")
    },

    case("delay", "- returns: 1\n- delay: 5ms", "1") { it.returns(1).delay(5) },
    case("random-delay", "- returns: 1\n- randomDelay: { min: 1ms, max: 5ms }", "1") { it.returns(1).randomDelay(1, 5) },
    case("random-delay-defaults", "- returns: 1\n- randomDelay:", "1") { it.returns(1).randomDelay() },
    case("pace-constant", "- returns: 1\n- pace: { constant: 5ms }", "1") { it.returns(1).constantPace(Duration.ofMillis(5)) },
    case(
        "pace-accelerating",
        "- returns: 1\n- pace: { accelerating: { startPeriodMs: 10, accelerator: 2, minPeriodMs: 1 } }", "1"
    ) { it.returns(1).acceleratingPace(10, 2.0, 1) },
    case("pace-expression", "- returns: 1\n- pace: { expression: pastPeriodMs + 5 }", "1") {
        it.returns(1).pace { pastPeriodMs -> pastPeriodMs + 5 }
    },

    case(
        "inner-join",
        """
        - returns: 1
        - innerJoin:
            using: record.value
            on: { steps: [ returns: 2, map: input + 1 ] }
            having: record.value - 2
            cacheTimeout: 30s
        """,
        "(1, 3)"
    ) {
        it.returns(1).innerJoin().using { record -> record.value }
            .on { scenario -> scenario.returns(2).map { input -> input + 1 } }
            .having { record -> record.value - 2 }
            .apply { cacheTimeout = Duration.ofSeconds(30) }
    },
    StepCase(
        "inner-join-by-name",
        "- returns: 1\n- innerJoin: { using: record.value, on: other, having: record.value - 1 }",
        listOf("(1, 2)"),
        "[ returns: { expression: 2, name: other } ]"
    ) { load, scenario ->
        val last = load.returns(1).innerJoin().using { record -> record.value }
            .on<Int>("other").having { record -> record.value - 1 }
        scenario.returns(2).configure { name = "other" }
        last
    },
    case("zip", "- returns: 1\n- zip: { on: { steps: [ returns: 2 ] } }", "(1, 2)") {
        it.returns(1).zip { scenario -> scenario.returns(2) }
    },
    case("zip-last", "- returns: 1\n- delay: 200ms\n- zipLast: { on: { steps: [ returns: 2 ] } }", "(1, 2)") {
        it.returns(1).delay(200).zipLast { scenario -> scenario.returns(2) }
    },

    case("recover", "- returns: 1\n- verify: input == 2\n- logErrors:\n- recover:\n- map: \"'recovered'\"", "recovered", failing = true) {
        it.returns(1).verify { input -> if (input != 2) throw AssertionError("Wrong") }.logErrors().recover().map { "recovered" }
    },
    case(
        "catch-exhausted-context",
        "- returns: 1\n- verify: input == 2\n" +
                "- catchExhaustedContext: { recover: true, send: \"'fallback'\" }\n- map: input + '!'",
        "fallback!",
        failing = true
    ) {
        it.returns(1).verify { input -> if (input != 2) throw AssertionError("Wrong") }
            .catchExhaustedContext<String> { context ->
                context.isExhausted = false
                context.send("fallback")
            }.map { input -> "$input!" }
    },

    case("validate", "- returns: 1\n- validate: [ input > 0, { expression: input < 5, message: 'Too big' } ]", "1") {
        it.returns(1).validate { emptyList() }
    },
    case("verify", "- returns: 1\n- verify: input == 1", "1") { it.returns(1).verify { } },
    case("verify-and-map", "- returns: 1\n- verifyAndMap: { that: [ input == 1 ], map: input + 1 }", "2") {
        it.returns(1).verifyAndMap { input -> input + 1 }
    },
    case(
        "verify-increasing",
        "- execute: [ 1, 2, 3 ]\n- verifyIncreasing: { name: up, key: context.minionId, value: input, percentile: 95 }",
        "1", "2", "3"
    ) {
        it.numbers().verifyIncreasing("up", { context, _ -> context.minionId }, { input -> input }).shouldSatisfy { percentile(95.0) }
    },
    case(
        "verify-decreasing",
        "- execute: [ 1, 2, 3 ]\n- verifyDecreasing: { name: down, key: 1, value: 0 - input, orderedBy: input }", "1", "2", "3"
    ) {
        it.numbers().verifyDecreasing("down", { _, _ -> 1 }, { input -> -input }).orderedBy { input -> input }
    },

    case(
        "counter",
        "- returns: 2\n- counter: { name: c, value: input, shouldSatisfy: [ { statistic: count, isGreaterThan: 1 } ] }", "2"
    ) {
        it.returns(2).counter("c") { _, input -> input.toDouble() }.shouldSatisfy { count.isGreaterThan(1.0) }
    },
    case(
        "gauge",
        "- returns: 2\n- gauge: { name: g, operation: ADD, value: input, shouldSatisfy: [ { statistic: value, isEqual: 2 } ] }", "2"
    ) {
        it.returns(2).gauge("g", GaugeOperation.ADD) { _, input -> input.toDouble() }.shouldSatisfy { value.isEqual(2.0) }
    },
    case(
        "rate", "- returns: 2\n- rate: { name: r, value: { observedDelta: \"input == 2 ? 1 : 0\", totalDelta: 1 } }", "2"
    ) {
        it.returns(2).rate("r") { _, input -> RateIncrement(if (input == 2) 1.0 else 0.0, 1.0) }
    },
    // The current value of a rate is always NaN in a standalone execution, hence the expectations cannot be satisfied.
    StepCase(
        "rate-expectations",
        """
        - returns: 2
        - rate:
            name: r
            value: { observedDelta: 1, totalDelta: 1 }
            shouldSatisfy: [ { statistic: current, isGreaterThanOrEqual: 0.5 }, { statistic: current, isLessThanOrEqual: 1 } ]
        """,
        null
    ) { load, _ ->
        load.returns(2).rate("r") { _, _ -> RateIncrement(1.0, 1.0) }.shouldSatisfy {
            current.isGreaterThanOrEqual(0.5)
            current.isLessThanOrEqual(1.0)
        }
    },
    case("throughput-default", "- returns: 2\n- throughput: { name: t }", "2") { it.returns(2).throughput("t") },
    case(
        "throughput",
        """
        - returns: 2
        - throughput:
            name: t
            value: input
            percentiles: [ 50 ]
            shouldSatisfy: [ { statistic: current, isLessThan: 1000 }, { statistic: max, isLessThan: 1000 } ]
        """,
        "2"
    ) {
        it.returns(2).throughput("t") { _, input -> input.toDouble() }.shouldSatisfy {
            percentile(50.0)
            current.isLessThan(1000.0)
            max.isLessThan(1000.0)
        }
    },
    case(
        "summary",
        """
        - returns: 2
        - summary:
            name: s
            value: input
            shouldSatisfy:
              - { statistic: mean, isBetween: [ 1, 3 ] }
              - { statistic: max, isNotBetween: [ 5, 6 ] }
              - { statistic: percentile(99.9), isLessThan: 3 }
        """,
        "2"
    ) {
        it.returns(2).summary("s") { _, input -> input.toDouble() }.shouldSatisfy {
            mean.isBetween(1.0, 3.0)
            max.isNotBetween(5.0, 6.0)
            percentile(99.9).isLessThan(3.0)
        }
    },
    case(
        "timer",
        """
        - returns: 20
        - timer:
            name: d
            value: toDuration(input)
            shouldSatisfy:
              - { statistic: mean, isLessThan: 1s }
              - { statistic: max, isLessThan: 2s }
              - { statistic: percentile(95), isBetween: [ 10ms, 1s ] }
        """,
        "20"
    ) {
        it.returns(20).timer("d") { _, input -> Duration.ofMillis(input.toLong()) }.shouldSatisfy {
            mean.isLessThan(Duration.ofSeconds(1))
            max.isLessThan(Duration.ofSeconds(2))
            percentile(95.0).isBetween(Duration.ofMillis(10), Duration.ofSeconds(1))
        }
    }
)

/**
 * Provides the [STEP_CASES] as Kotlin scenarios named `kotlin-<name>`, when the property [ENABLED] is set.
 */
class KotlinCasesLoaderProvider : ScenarioLoaderProvider {

    override fun loaders(injector: Injector): Collection<ScenarioLoader> =
        if (injector.getProperty(ENABLED, Boolean::class.java, false)) {
            STEP_CASES.filter { it.outputs != null }.map(::KotlinCaseLoader)
        } else emptyList()

    private class KotlinCaseLoader(private val case: StepCase) : ScenarioLoader {

        override val name = "kotlin-${case.name}"

        override val version = "1"

        override val builtAt: Instant = Instant.EPOCH

        override fun load(injector: Injector) {
            val scenario = scenario { }
            @Suppress("UNCHECKED_CAST")
            (case.kotlin(scenario.start(), scenario as ScenarioSpecification) as StepSpecification<*, Any?, *>)
                .onEach { TestCaptureBinder.captured += "$name:$it" }
        }
    }

    internal companion object {
        const val ENABLED = "test.kotlin-cases"
    }
}
