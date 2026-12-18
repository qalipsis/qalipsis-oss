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

package io.qalipsis.core.scenario.descriptor.binding

import assertk.all
import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import assertk.assertions.prop
import io.qalipsis.api.executionprofile.AcceleratingExecutionProfile
import io.qalipsis.api.executionprofile.CompletionMode
import io.qalipsis.api.executionprofile.ExecutionProfile
import io.qalipsis.api.executionprofile.ImmediateExecutionProfile
import io.qalipsis.api.executionprofile.MinionsStartingLine
import io.qalipsis.api.executionprofile.PercentageStage
import io.qalipsis.api.executionprofile.PercentageStageExecutionProfile
import io.qalipsis.api.executionprofile.ProgressiveVolumeExecutionProfile
import io.qalipsis.api.executionprofile.RegularExecutionProfile
import io.qalipsis.api.executionprofile.Stage
import io.qalipsis.api.executionprofile.StageExecutionProfile
import io.qalipsis.api.executionprofile.TimeFrameExecutionProfile
import io.qalipsis.api.retry.BackoffRetryPolicy
import io.qalipsis.api.retry.NoRetryPolicy
import io.qalipsis.api.scenario.ConfiguredScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSource
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.steps.PipeStepSpecification
import io.qalipsis.api.steps.SimpleStepSpecification
import io.qalipsis.api.steps.SingletonConfiguration
import io.qalipsis.api.steps.SingletonType
import io.qalipsis.api.steps.StageStepEndSpecification
import io.qalipsis.api.steps.StageStepStartSpecification
import io.qalipsis.api.steps.StepMonitoringConfiguration
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.core.scenario.descriptor.TestAssembler
import io.qalipsis.core.scenario.descriptor.TestSourceSpecification
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.time.Duration

internal class ScenarioAssemblerTest {

    @ParameterizedTest
    @MethodSource("profiles")
    internal fun `should create the same execution profile as in Kotlin`(source: String, expected: ExecutionProfile) {
        assertThat(assemble("profile: $source").executionProfile).isEqualTo(expected)
    }

    @Test
    internal fun `should create an immediate execution profile`() {
        assertThat(assemble("profile: Immediate").executionProfile).isNotNull().isInstanceOf(ImmediateExecutionProfile::class)
    }

    @Test
    internal fun `should evaluate the expressions of a defined profile`() {
        val profile = assemble("profile: { define: { count: 'totalMinions / 4', offsetMs: 'pastPeriodMs + 100' } }").executionProfile!!

        val iterator = profile.iterator(20, 1.0)
        assertThat(listOf(iterator.next(), iterator.next())).containsExactly(MinionsStartingLine(5, 100), MinionsStartingLine(5, 200))
    }

    @Test
    internal fun `should configure the scenario`() {
        val scenario = assemble("{ minionsCount: 20, retry: { backoff: { retries: 5, delay: 2s, multiplier: 2, maxDelay: 1m } } }")

        assertThat(scenario).all {
            prop(ConfiguredScenarioSpecification::minionsCount).isEqualTo(20)
            prop(ConfiguredScenarioSpecification::retryPolicy).isNotNull().isInstanceOf(BackoffRetryPolicy::class).all {
                prop(BackoffRetryPolicy::retries).isEqualTo(5)
                prop(BackoffRetryPolicy::delay).isEqualTo(Duration.ofSeconds(2))
                prop(BackoffRetryPolicy::multiplier).isEqualTo(2.0)
                prop(BackoffRetryPolicy::maxDelay).isEqualTo(Duration.ofMinutes(1))
            }
        }
    }

    @Test
    internal fun `should record the types of the steps used under load, in stages and in background`() {
        val scenario = assemble(load = "- stage: [ returns: 1 ]", background = "[ pipe: ]")

        assertThat((scenario as ScenarioSpecification).stepTypes).containsOnly("stage", "returns", "pipe")
    }

    @Test
    internal fun `should keep the defaults of the DSL`() {
        val scenario = assemble("")

        assertThat(scenario.minionsCount).isEqualTo(1)
        assertThat((scenario as ScenarioSpecification).source).isEqualTo(ScenarioSource.FILE)
        assertThat(scenario.parameters).isEmpty()
        assertThat(scenario.executionProfile).isNotNull().isInstanceOf(ImmediateExecutionProfile::class)
        assertThat(scenario.rootSteps.single()).all {
            prop(StepSpecification<*, *, *>::iterations).isEqualTo(1)
            transform { it.reporting.reportErrors }.isTrue()
            transform { it.timeout }.isEqualTo(null)
            transform { it.retryPolicy }.isEqualTo(null)
        }
    }

    @Test
    internal fun `should apply the common options`() {
        val scenario = assemble(
            load = """
            - pipe:
                name: my-step
                timeout: 500ms
                iterate: { times: 3, period: 10ms, stopOnError: true }
                retry: None
                tags: { zone: at, version: 1.10 }
                report: { reportErrors: false }
            """
        )

        assertThat(scenario.exists("my-step")).isTrue()
        assertThat(scenario.rootSteps.single()).all {
            prop(StepSpecification<*, *, *>::name).isEqualTo("my-step")
            transform { it.timeout }.isEqualTo(Duration.ofMillis(500))
            transform { it.iterations }.isEqualTo(3)
            transform { it.iterationPeriods }.isEqualTo(Duration.ofMillis(10))
            transform { it.stopIterationsOnError }.isTrue()
            transform { it.retryPolicy }.isNotNull().isInstanceOf(NoRetryPolicy::class)
            transform { it.tags }.isEqualTo(mapOf("zone" to "at", "version" to "1.10"))
            transform { it.reporting.reportErrors }.isFalse()
        }
    }

    @Test
    internal fun `should apply the singleton, monitoring and scenario defaults`() {
        val scenario = assemble(
            scenario = "defaults: { test: { url: 'http://localhost' } }",
            load = """
            - test.source:
                interval: 1s
                singleton: { type: BROADCAST, bufferSize: 10, idleTimeout: 5s }
                monitoring: { meters: true }
            """
        )

        assertThat(scenario.rootSteps.single()).isInstanceOf(TestSourceSpecification::class).all {
            prop(TestSourceSpecification::default).isEqualTo("http://localhost")
            prop(TestSourceSpecification::interval).isEqualTo(Duration.ofSeconds(1))
            prop(TestSourceSpecification::singletonConfiguration)
                .isEqualTo(SingletonConfiguration(SingletonType.BROADCAST, 10, Duration.ofSeconds(5)))
            prop(TestSourceSpecification::monitoring).isEqualTo(StepMonitoringConfiguration(events = false, meters = true))
        }
    }

    @Test
    internal fun `should use the configuration and the secrets in the values`() {
        val scenario = assemble(
            scenario = "minionsCount: \"{{ config.load.minions }}\", configuration: { load.minions: { type: integer }, pause: 2s }, " +
                    "defaults: { test: { url: \"{{ config('target.url') }}/{{ secret('db.password') }}\" } }",
            load = """
            - test.source: "{{ config.pause }}"
            """
        )

        assertThat(scenario.minionsCount).isEqualTo(20)
        assertThat(scenario.rootSteps.single()).isInstanceOf(TestSourceSpecification::class).all {
            prop(TestSourceSpecification::default).isEqualTo("http://shop/$SECRET")
            prop(TestSourceSpecification::interval).isEqualTo(Duration.ofSeconds(2))
        }
    }

    @Test
    internal fun `should chain, split and group the steps`() {
        val scenario = assemble(
            load = """
            - returns: { value: A }
              split:
                - pipe: { name: single }
                - [ pipe: { name: b1 }, pipe: { name: b2 } ]
            - stage: { name: group, timeout: 1s, steps: [ pipe: { name: in1 }, pipe: { name: in2 } ] }
            - pipe: { name: last }
            """,
            background = "[ pipe: { name: bg1 }, [ pipe: { name: bg2 }, pipe: { name: bg3 } ] ]"
        )

        // then
        assertThat(scenario.rootSteps).hasSize(3)
        val (load, background1, background2) = scenario.rootSteps
        assertThat(load).isInstanceOf(SimpleStepSpecification::class)
        assertThat(load.nextSteps.map { it.name }).containsExactly("single", "b1", "group")
        assertThat(load.nextSteps.map { it.directedAcyclicGraphName }.toSet()).hasSize(3)
        assertThat(load.nextSteps[1].nextSteps.single().name).isEqualTo("b2")

        val stage = load.nextSteps[2]
        assertThat(stage).isInstanceOf(StageStepStartSpecification::class)
        assertThat(stage.timeout).isEqualTo(Duration.ofSeconds(1))
        val end = stage.nextSteps.single().nextSteps.single().nextSteps.single()
        assertThat(end).isInstanceOf(StageStepEndSpecification::class)
        assertThat(end.nextSteps.single()).all {
            isInstanceOf(PipeStepSpecification::class)
            prop(StepSpecification<*, *, *>::name).isEqualTo("last")
        }

        assertThat(background1.name).isEqualTo("bg1")
        assertThat(background2.nextSteps.single().name).isEqualTo("bg3")
        val namesUnderLoad = flatten(load).map { it.directedAcyclicGraphName }.toSet()
        assertThat(scenario.dagsUnderLoad.toSet()).isEqualTo(namesUnderLoad)
    }

    @Test
    internal fun `should create a stage as root`() {
        val scenario = assemble(load = "- stage: [ returns: 1, pipe: ]")

        assertThat(flatten(scenario.rootSteps.single()).map { it::class }).containsExactly(
            StageStepStartSpecification::class, SimpleStepSpecification::class, PipeStepSpecification::class,
            StageStepEndSpecification::class
        )
    }

    @ParameterizedTest
    @MethodSource("errors")
    internal fun `should locate the errors`(scenario: String, load: String, message: String) {
        val exception = assertThrows<DescriptorException> { assemble(scenario, load) }

        assertThat(exception.message).isEqualTo(message)
    }

    /**
     * Returns the step and all the ones that follow it, depth first.
     */
    private fun flatten(step: StepSpecification<*, *, *>): List<StepSpecification<*, *, *>> =
        listOf(step) + step.nextSteps.flatMap(::flatten)

    /**
     * Assembles a minimal valid scenario, in which only the part relevant for the test is replaced.
     */
    private fun assemble(scenario: String = "", load: String = "- pipe:", background: String = "[]") =
        assembler.assemble(scenario, load, background)

    companion object {

        private const val SECRET = "p@ssw0rd"

        private lateinit var assembler: TestAssembler

        @BeforeAll
        @JvmStatic
        internal fun startContext() {
            assembler = TestAssembler("load.minions" to 20, "target.url" to "http://shop", "qalipsis.secrets.db.password" to SECRET)
        }

        @AfterAll
        @JvmStatic
        internal fun closeContext() {
            assembler.close()
        }

        /**
         * Provides the execution profile in YAML and the expected one.
         */
        @JvmStatic
        fun profiles() = listOf(
            Arguments.of("{ regular: { periodMs: 100, minionsCountProLaunch: 5 } }", RegularExecutionProfile(100, 5)),
            Arguments.of(
                "{ faster: { startPeriodMs: 1000, accelerator: 1.5, minPeriodMs: 50, minionsCountProLaunch: 5 } }",
                AcceleratingExecutionProfile(1000, 1.5, 50, 5)
            ),
            Arguments.of(
                "{ more: { periodMs: 100, minionsCountProLaunchAtStart: 2, multiplier: 2, maxMinionsCountProLaunch: 50 } }",
                ProgressiveVolumeExecutionProfile(100, 2, 2.0, 50)
            ),
            Arguments.of("{ timeframe: { periodInMs: 100, timeFrameInMs: 2000 } }", TimeFrameExecutionProfile(100, 2000)),
            Arguments.of(
                "{ stages: { completion: HARD, stages: [ { minionsPercentage: 40, rampUp: 1s, total: 2s }, " +
                        "{ minionsPercentage: 60, rampUp: 1s, total: 1m, resolution: 100ms } ] } }",
                PercentageStageExecutionProfile(
                    CompletionMode.HARD, listOf(PercentageStage(40.0, 1000, 2000, 500), PercentageStage(60.0, 1000, 60_000, 100))
                )
            ),
            Arguments.of(
                "{ absoluteStages: { stages: [ { minionsCount: 12, rampUp: 1s, total: 2s } ] } }",
                StageExecutionProfile(CompletionMode.GRACEFUL, listOf(Stage(12, 1000, 2000, 500)))
            )
        )

        /**
         * Expects an error in the configuration of the scenario, the steps being valid.
         */
        private fun scenarioError(scenario: String, message: String) = Arguments.of(scenario, "- pipe:", message)

        /**
         * Expects an error in the steps, the configuration of the scenario being valid.
         */
        private fun stepError(load: String, message: String) = Arguments.of("", load, message)

        /**
         * Provides the configuration of the scenario, the steps under load, and the expected error.
         */
        @JvmStatic
        fun errors() = listOf(
            scenarioError("minionsCount: 0", "test.yaml:3:31: The value of 'minionsCount' should be at least 1"),
            scenarioError("retry: always", "test.yaml:3:24: The retry policy 'always' is unknown, expected: none, backoff"),
            scenarioError(
                "retry: { backoff: { multiplier: 0.5 } }", "test.yaml:3:49: The value of 'multiplier' should be at least 1.0"
            ),
            scenarioError(
                "profile: fast", "test.yaml:3:26: The execution profile 'fast' is unknown, " +
                        "expected: immediate, regular, faster, more, timeframe, stages, absoluteStages, define"
            ),
            scenarioError("profile: { regular: { periodMs: 10 } }", "test.yaml:3:37: The property 'minionsCountProLaunch' is missing"),
            scenarioError(
                "profile: { stages: { stages: [ { minionsPercentage: 40, rampUp: 1s, total: 2s } ] } }",
                "test.yaml:3:46: The sum of the percentages of all the stages should be 100, but was 40.0"
            ),
            scenarioError("defaults: { other: {} }", "test.yaml:3:29: There is no default configuration for 'other'"),
            stepError(
                "- unknown:",
                "test.yaml:5:3: The step 'unknown' is unknown, expected: blackHole, catchExhaustedContext, collect, counter, delay, " +
                        "execute, filter, filterNotNull, flatMap, flatten, gauge, innerJoin, logErrors, map, mapWithContext, onEach, " +
                        "pace, pipe, randomDelay, rate, recover, returns, shelve, singletonPipe, stage, summary, test.capture, " +
                        "test.failure, test.records, test.source, throughput, timer, unshelve, validate, verify, verifyAndMap, " +
                        "verifyDecreasing, verifyIncreasing, zip, zipLast"
            ),
            stepError("- { pipe: , returns: A }", "test.yaml:5:3: Exactly one step is expected, but found: pipe, returns"),
            stepError("- test.capture: A", "test.yaml:5:3: The step 'test.capture' cannot be the first one of a chain"),
            stepError("- pipe:\n- returns: A", "test.yaml:6:3: The step 'returns' can only be the first one of a chain"),
            stepError("- returns: {}", "test.yaml:5:12: One of the properties expression, value is expected"),
            stepError(
                "- pipe:\n    nam: A", "test.yaml:6:5: The property 'nam' is unknown for the step 'pipe', " +
                        "expected: name, timeout, iterate, retry, tags, report, singleton"
            ),
            stepError(
                "- pipe: { name: a }\n- pipe: { name: a }", "test.yaml:6:17: The step name 'a' is already used at test.yaml:5:17"
            ),
            stepError(
                "- pipe: { singleton: { type: UNICAST } }", "test.yaml:5:30: The step does not support the singleton type UNICAST"
            ),
            scenarioError("configuration: { region: }", "test.yaml:3:34: The configuration property 'region' is required, but is not set"),
            stepError(
                "- returns: config.region",
                "test.yaml:5:12: The configuration property 'region' is not set (line 1, column 7 of the expression)"
            ),
            stepError(
                "- returns: \"{{ config.region }}\"",
                "test.yaml:5:12: An expression is expected, it should be written without {{ }}"
            ),
            // The secrets are neither displayed nor in the errors.
            stepError(
                "- pipe: { name: \"a-{{ secret('db.password') }}\" }",
                "test.yaml:5:17: A secret cannot be used in 'name', which is displayed"
            ),
            stepError(
                "- pipe: { tags: { zone: \"{{ secret('db.password') }}\" } }",
                "test.yaml:5:25: A secret cannot be used in 'tags', which is displayed"
            ),
            stepError(
                "- test.source: \"{{ secret('db.password') }}\"",
                "test.yaml:5:16: The value '{{ secret('db.password') }}' is not a valid Duration"
            ),
            // Error thrown by the DSL or the plugin.
            stepError("- test.source: 0s", "test.yaml:5:3: The interval is too short"),
            // Constraints of the specifications, also inside a group.
            stepError(
                "- pipe:\n- stage:\n  - pipe: { iterate: { times: 0 } }", "test.yaml:7:5: iterations: must be greater than 0"
            )
        )
    }
}
