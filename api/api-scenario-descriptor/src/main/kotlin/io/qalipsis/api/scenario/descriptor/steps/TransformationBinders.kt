/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package io.qalipsis.api.scenario.descriptor.steps

import io.qalipsis.api.annotations.PluginComponent
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.PropertiesDeclaration
import io.qalipsis.api.scenario.descriptor.atLeast
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.positiveDuration
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.collect
import io.qalipsis.api.steps.filter
import io.qalipsis.api.steps.filterNotNull
import io.qalipsis.api.steps.flatMap
import io.qalipsis.api.steps.map
import io.qalipsis.api.steps.mapWithContext
import io.qalipsis.api.steps.onEach
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import java.time.Duration

private const val EXPRESSION = "expression"

/**
 * Converts the input: `map: input.price * 2`. Without expression, the input is forwarded.
 */
@PluginComponent
internal class MapBinder : NextStepBinder("map") {

    override val properties = properties {
        expression(EXPRESSION, "Expression returning the output, using `input`, defaults to the input", shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        node[EXPRESSION]?.let { context.expression(it, INPUT_ONLY) }
            ?.let { output -> previous.map<Any?, Any?> { output.evaluate(EvaluationScope(it)) } }
            ?: previous.map<Any?, Any?>()
}

/**
 * Converts the input with the help of the context: `mapWithContext: input + context.minionId`.
 */
@PluginComponent
internal class MapWithContextBinder : NextStepBinder("mapWithContext") {

    override val properties = properties {
        expression(EXPRESSION, "Expression returning the output, using `input` and `context`, defaults to the input", shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        node[EXPRESSION]?.let { context.expression(it, INPUT_AND_CONTEXT) }
            ?.let { output -> previous.mapWithContext<Any?, Any?> { stepContext, input -> output.evaluate(stepContext.scope(input)) } }
            ?: previous.mapWithContext<Any?, Any?>()
}

/**
 * Sends each item of a list computed from the input: `flatMap: input.items`.
 */
@PluginComponent
internal class FlatMapBinder : NextStepBinder("flatMap") {

    override val properties = properties {
        expression(EXPRESSION, "Expression returning the list of the values to send, using `input`", required = true, shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        context.values(node.required(EXPRESSION)).let { output -> previous.flatMap { output.evaluate(EvaluationScope(it)) } }
}

/**
 * Sends each item of the input, which should be a list, or a map whose entries are sent as pairs: `flatten:`.
 */
@PluginComponent
internal class FlattenBinder : NextStepBinder("flatten") {

    override val properties = PropertiesDeclaration.NONE

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) = previous.flatMap { input ->
        requireNotNull(asFlow(input)) {
            "A list or a map is expected as input, but was ${input?.let { it::class.simpleName } ?: "null"}"
        }
    }
}

/**
 * Only forwards the input when a condition is satisfied: `filter: input.status == 200`.
 */
@PluginComponent
internal class FilterBinder : NextStepBinder("filter") {

    override val properties = properties {
        expression(EXPRESSION, "Condition to forward the input, using `input`", required = true, shorthand = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        context.condition(node.required(EXPRESSION)).let { condition ->
            previous.filter { condition.evaluate(EvaluationScope(it)) }
        }
}

/**
 * Only forwards the input when it is not null: `filterNotNull:`.
 */
@PluginComponent
internal class FilterNotNullBinder : NextStepBinder("filterNotNull") {

    override val properties = PropertiesDeclaration.NONE

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) = previous.filterNotNull<Any>()
}

/**
 * Logs a message for each input:
 *
 * ```yaml
 * - onEach: "Received {{ input.id }}"
 * - onEach: { log: "Received {{ input.id }}", level: DEBUG, logger: com.acme.orders }
 * ```
 */
@PluginComponent
internal class OnEachBinder : NextStepBinder("onEach") {

    override val properties = properties {
        template(LOG, "Message to log, whose placeholders can use `input`", required = true, shorthand = true, display = true)
        value(LEVEL, Level::class, "Level of the message, defaults to INFO")
        value(LOGGER, String::class, "Name of the logger, defaults to `$DEFAULT_LOGGER`", display = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        LoggerFactory.getLogger(context.value<String>(node, LOGGER) ?: DEFAULT_LOGGER).let { logger ->
            val level = context.value<Level>(node, LEVEL) ?: Level.INFO
            val message = context.template(node.required(LOG), INPUT_ONLY)
            previous.onEach { input -> logger.log(level) { message.evaluate(EvaluationScope(input)).toString() } }
        }

    /**
     * Logs the message, which is only created when the level is enabled.
     */
    private fun Logger.log(level: Level, message: () -> String) = when (level) {
        Level.ERROR -> if (isErrorEnabled) error(message()) else Unit
        Level.WARN -> if (isWarnEnabled) warn(message()) else Unit
        Level.INFO -> if (isInfoEnabled) info(message()) else Unit
        Level.DEBUG -> if (isDebugEnabled) debug(message()) else Unit
        Level.TRACE -> if (isTraceEnabled) trace(message()) else Unit
    }

    private companion object {
        const val LOG = "log"
        const val LEVEL = "level"
        const val LOGGER = "logger"

        // The messages of this package are displayed by the default configuration of the logs, from the level INFO.
        const val DEFAULT_LOGGER = "io.qalipsis.scenario"
    }
}

/**
 * Groups the inputs of all the minions into lists: `collect: { timeout: 1s, batchSize: 100 }`.
 */
@PluginComponent
internal class CollectBinder : NextStepBinder("collect") {

    override val properties = properties {
        value(TIMEOUT, Duration::class, "Maximal delay between two lists, defaults to no limit")
        value(BATCH_SIZE, Int::class, "Maximal number of records in a list, defaults to no limit")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        previous.collect(context.positiveDuration(node, TIMEOUT), context.atLeast(node, BATCH_SIZE, 1) ?: 0)

    private companion object {
        const val TIMEOUT = "timeout"
        const val BATCH_SIZE = "batchSize"
    }
}
