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

import io.qalipsis.api.executionprofile.CompletionMode
import io.qalipsis.api.executionprofile.MinionsStartingLine
import io.qalipsis.api.executionprofile.PercentageStage
import io.qalipsis.api.executionprofile.PercentageStageExecutionProfile
import io.qalipsis.api.executionprofile.Stage
import io.qalipsis.api.executionprofile.StageExecutionProfile
import io.qalipsis.api.executionprofile.define
import io.qalipsis.api.executionprofile.faster
import io.qalipsis.api.executionprofile.immediate
import io.qalipsis.api.executionprofile.more
import io.qalipsis.api.executionprofile.regular
import io.qalipsis.api.executionprofile.timeframe
import io.qalipsis.api.scenario.ExecutionProfileSpecification
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesBuilder
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.positiveDuration
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import java.time.Duration
import kotlin.math.abs

/**
 * Execution profiles of the declarative scenarios, with the same names and parameters as in the Kotlin DSL.
 */
internal enum class ExecutionProfileBinding(
    val key: String,
    val properties: PropertiesDeclaration,
    private val binding: ExecutionProfileSpecification.(ObjectNode, BindingContext) -> Unit
) {

    IMMEDIATE("immediate", PropertiesDeclaration.NONE, { _, _ -> immediate() }),

    REGULAR("regular", properties {
        value("periodMs", Long::class, "Period between two launches, in milliseconds", required = true)
        value("minionsCountProLaunch", Int::class, "Number of minions to start at each launch", required = true)
    }, { node, context ->
        regular(context.positive(node, "periodMs"), context.positive(node, "minionsCountProLaunch"))
    }),

    FASTER("faster", properties {
        value("startPeriodMs", Long::class, "Period before the first launch, in milliseconds", required = true)
        value("accelerator", Double::class, "Factor accelerating the launches", required = true)
        value("minPeriodMs", Long::class, "Minimal period between two launches, in milliseconds", required = true)
        value("minionsCountProLaunch", Int::class, "Number of minions to start at each launch", required = true)
    }, { node, context ->
        faster(
            context.positive(node, "startPeriodMs"),
            context.positive(node, "accelerator"),
            context.positive(node, "minPeriodMs"),
            context.positive(node, "minionsCountProLaunch")
        )
    }),

    MORE("more", properties {
        value("periodMs", Long::class, "Period between two launches, in milliseconds", required = true)
        value("minionsCountProLaunchAtStart", Int::class, "Number of minions of the first launch", required = true)
        value("multiplier", Double::class, "Factor applied to the number of minions at each launch", required = true)
        value("maxMinionsCountProLaunch", Int::class, "Maximal number of minions to start at each launch", required = true)
    }, { node, context ->
        more(
            context.positive(node, "periodMs"),
            context.positive(node, "minionsCountProLaunchAtStart"),
            context.positive(node, "multiplier"),
            context.positive(node, "maxMinionsCountProLaunch")
        )
    }),

    TIMEFRAME("timeframe", properties {
        value("periodInMs", Long::class, "Period between two launches, in milliseconds", required = true)
        value("timeFrameInMs", Long::class, "Duration in which all the minions are started, in milliseconds", required = true)
    }, { node, context ->
        timeframe(context.positive(node, "periodInMs"), context.positive(node, "timeFrameInMs"))
    }),

    STAGES("stages", stagesOf {
        value("minionsPercentage", Double::class, "Percentage of the minions to start in the stage", required = true)
    }, { node, context ->
        val stages = context.stages(node) { stage, rampUp, total, resolution ->
            PercentageStage(context.positive(stage, "minionsPercentage"), rampUp, total, resolution)
        }
        val total = stages.sumOf { it.minionsPercentage }
        if (abs(total - 100.0) > PERCENTAGE_TOLERANCE) {
            throw node.required("stages").error("The sum of the percentages of all the stages should be 100, but was $total")
        }
        strategy(PercentageStageExecutionProfile(context.completion(node), stages))
    }),

    ABSOLUTE_STAGES("absoluteStages", stagesOf {
        value("minionsCount", Int::class, "Number of minions to start in the stage", required = true)
    }, { node, context ->
        strategy(
            StageExecutionProfile(
                context.completion(node),
                context.stages(node) { stage, rampUp, total, resolution ->
                    Stage(context.positive(stage, "minionsCount"), rampUp, total, resolution)
                }
            )
        )
    }),

    DEFINE("define", properties {
        expression("count", "Number of minions of the next launch", required = true)
        expression("offsetMs", "Delay before the next launch, in milliseconds", required = true)
    }, { node, context ->
        val count = context.expression(node.required("count"), DEFINE_VARIABLES)
        val offset = context.expression(node.required("offsetMs"), DEFINE_VARIABLES)
        define { pastPeriodMs, totalMinions, speedFactor ->
            val scope = EvaluationScope(
                null, mapOf("pastPeriodMs" to pastPeriodMs, "totalMinions" to totalMinions, "speedFactor" to speedFactor)
            )
            MinionsStartingLine(count.number(scope, "count").toInt(), offset.number(scope, "offsetMs").toLong())
        }
    });

    companion object {

        /**
         * Applies the execution profile written as `type` or `{ type: { options } }`.
         */
        fun bind(specification: ExecutionProfileSpecification, node: DescriptorNode, context: BindingContext) {
            val (type, options) = node.typeAndOptions("execution profile")
            val profile = values().firstOrNull { it.key.equals(type, ignoreCase = true) }
                ?: throw node.error("The execution profile '$type' is unknown, expected: ${values().joinToString { it.key }}")
            profile.properties.validate(options)
            profile.binding(specification, options, context)
        }
    }
}

private val DEFINE_VARIABLES = setOf("pastPeriodMs", "totalMinions", "speedFactor")

private const val PERCENTAGE_TOLERANCE = 1e-9

private const val DEFAULT_RESOLUTION_MS = 500L

/**
 * Declares the properties of the profiles made of stages: the common ones ([completion] and the timing of each stage),
 * plus the ones of the profile set by [load], for example the number of minions of each stage.
 */
private fun stagesOf(load: PropertiesBuilder.() -> Unit): PropertiesDeclaration = properties {
    value("completion", CompletionMode::class, "Whether the running minions are interrupted at the end, defaults to GRACEFUL")
    objects("stages", "Successive stages", required = true) {
        load()
        value("rampUp", Duration::class, "Duration to start all the minions of the stage", required = true)
        value("total", Duration::class, "Total duration of the stage, including the ramp-up", required = true)
        value("resolution", Duration::class, "Minimal delay between two launches, defaults to 500ms")
    }
}

/**
 * Reads how the profile ends, [CompletionMode.GRACEFUL] by default: the running minions complete their journey.
 */
private fun BindingContext.completion(node: ObjectNode): CompletionMode =
    value<CompletionMode>(node, "completion") ?: CompletionMode.GRACEFUL

/**
 * Reads and validates the timing of each stage of `stages`, then creates the stage with [factory].
 *
 * The durations are passed to [factory] in milliseconds: `rampUp` between 0 and `total`, `total` positive
 * and `resolution` ([DEFAULT_RESOLUTION_MS] by default) positive.
 */
private fun <T> BindingContext.stages(
    node: ObjectNode, factory: (stage: ObjectNode, rampUp: Long, total: Long, resolution: Long) -> T
): List<T> {
    val stages = node.required("stages").asList()
    if (stages.items.isEmpty()) throw stages.error("At least one stage is expected")
    return stages.items.map { it.asObject() }.map { stage ->
        val rampUp = value<Duration>(stage.required("rampUp"))
        val total = positiveDuration(stage, "total")!!
        if (rampUp.isNegative || rampUp > total) {
            throw stage.required("rampUp").error("The ramp-up should be between 0 and the total duration of the stage")
        }
        factory(stage, rampUp.toMillis(), total.toMillis(), positiveDuration(stage, "resolution")?.toMillis() ?: DEFAULT_RESOLUTION_MS)
    }
}

/**
 * Reads the required number [name] of [node], which should be strictly positive.
 */
private inline fun <reified T : Number> BindingContext.positive(node: ObjectNode, name: String): T =
    value<T>(node.required(name)).also {
        if (it.toDouble() <= 0) throw node.required(name).error("The value of '$name' should be positive")
    }

/**
 * Evaluates an expression of the profile `define`, which should return a number.
 *
 * @param name name of the property of the expression, for the error message
 */
private fun Expression<Any?>.number(scope: EvaluationScope, name: String): Number = evaluate(scope).let {
    it as? Number ?: throw IllegalArgumentException("The expression '$name' of the execution profile should return a number, but was $it")
}
