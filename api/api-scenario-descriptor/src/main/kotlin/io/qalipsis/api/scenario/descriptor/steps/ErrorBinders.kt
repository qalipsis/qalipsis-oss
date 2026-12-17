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
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.catchExhaustedContext
import io.qalipsis.api.steps.logErrors
import io.qalipsis.api.steps.recover
import org.slf4j.LoggerFactory

/**
 * Logs the errors of the previous steps: `logErrors:` or `logErrors: com.acme.orders`.
 */
@PluginComponent
internal class LogErrorsBinder : NextStepBinder("logErrors") {

    override val properties = properties {
        value(LOGGER, String::class, "Name of the logger, defaults to `ERRORS`", shorthand = true, display = true)
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) =
        context.value<String>(node, LOGGER)?.let { previous.logErrors(LoggerFactory.getLogger(it)) } ?: previous.logErrors()

    private companion object {
        const val LOGGER = "logger"
    }
}

/**
 * Continues the scenario after the failure of a previous step: `recover:`.
 */
@PluginComponent
internal class RecoverBinder : NextStepBinder("recover") {

    override val properties = PropertiesDeclaration.NONE

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext) = previous.recover()
}

/**
 * Executed only after the failure of a previous step, for example to continue with a fallback value:
 * `catchExhaustedContext: { send: '{"status": "unknown"}' }`. Without failure, the input is forwarded.
 */
@PluginComponent
internal class CatchExhaustedContextBinder : NextStepBinder("catchExhaustedContext") {

    override val properties = properties {
        value(RECOVER, Boolean::class, "Executes the next steps, defaults to true")
        expression(SEND, "Expression returning the value to send to the next steps, using `context`")
    }

    override fun bind(previous: AnyStep, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val recover = context.value<Boolean>(node, RECOVER) ?: true
        val value = node[SEND]?.let { context.expression(it, CONTEXT_ONLY) }
        return previous.catchExhaustedContext<Any?> { stepContext ->
            if (recover) stepContext.isExhausted = false
            value?.let { stepContext.send(it.evaluate(stepContext.scope(null))) }
        }
    }

    private companion object {
        const val RECOVER = "recover"
        const val SEND = "send"
    }
}
