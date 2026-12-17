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

package io.qalipsis.core.scenario.descriptor

import io.micronaut.core.annotation.Introspected
import io.qalipsis.api.annotations.PluginComponent
import io.qalipsis.api.lang.concurrentList
import io.qalipsis.api.logging.LoggerHelper
import io.qalipsis.api.scenario.ConfigurableScenarioSpecification
import io.qalipsis.api.scenario.ScenarioSpecification
import io.qalipsis.api.scenario.StepSpecificationRegistry
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.Placement
import io.qalipsis.api.scenario.descriptor.ScenarioDefaultsBinder
import io.qalipsis.api.scenario.descriptor.StepAnchor
import io.qalipsis.api.scenario.descriptor.StepBinder
import io.qalipsis.api.scenario.descriptor.properties
import io.qalipsis.api.scenario.descriptor.value
import io.qalipsis.api.steps.AbstractStepSpecification
import io.qalipsis.api.steps.BroadcastSpecification
import io.qalipsis.api.steps.SingletonConfiguration
import io.qalipsis.api.steps.SingletonType
import io.qalipsis.api.steps.StepMonitoringConfiguration
import io.qalipsis.api.steps.StepSpecification
import io.qalipsis.api.steps.UnicastSpecification
import io.qalipsis.api.steps.onEach
import io.qalipsis.api.steps.pipe
import io.qalipsis.api.steps.returns
import java.time.Duration

/**
 * Root step returning a value.
 */
@PluginComponent
internal class TestReturnsBinder : StepBinder {
    override val type = "returns"
    override val placement = Placement.ROOT
    override val properties = properties { template("value", "Value to return", required = true, shorthand = true) }

    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val value = context.value<String>(node.required("value"))
        return (anchor as StepAnchor.Root).scenario.returns(value)
    }
}

@PluginComponent
internal class TestPipeBinder : StepBinder {
    override val type = "pipe"
    override val placement = Placement.BOTH
    override val properties = properties { }

    @Suppress("UNCHECKED_CAST")
    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext) = when (anchor) {
        is StepAnchor.Root -> anchor.scenario.pipe<Any?>()
        is StepAnchor.Next -> (anchor.previous as StepSpecification<*, Any?, *>).pipe()
    }
}

/**
 * Keeps the received values, to verify what was executed.
 */
@PluginComponent
internal class TestCaptureBinder : StepBinder {
    override val type = "test.capture"
    override val placement = Placement.NEXT
    override val properties = properties { template("label", "Text to capture", required = true, shorthand = true) }

    @Suppress("UNCHECKED_CAST")
    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val label = context.value<String>(node.required("label"))
        return ((anchor as StepAnchor.Next).previous as StepSpecification<*, Any?, *>).onEach { captured += "$label:$it" }
    }

    companion object {
        val captured = concurrentList<String>()
    }
}

/**
 * Logs a message and fails with it.
 */
@PluginComponent
internal class TestFailureBinder : StepBinder {
    override val type = "test.failure"
    override val placement = Placement.NEXT
    override val properties = properties { template("message", "Message of the error", required = true, shorthand = true) }

    @Suppress("UNCHECKED_CAST")
    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val message = context.value<String>(node.required("message"))
        return ((anchor as StepAnchor.Next).previous as StepSpecification<*, Any?, *>).onEach {
            logger.warn(IllegalStateException(message)) { message }
            throw IllegalStateException(message)
        }
    }

    private companion object {
        val logger = LoggerHelper.run { logger() }
    }
}

@Introspected
internal class TestSourceSpecification(val default: String?) :
    AbstractStepSpecification<Unit, String, TestSourceSpecification>(), UnicastSpecification, BroadcastSpecification {
    override val singletonConfiguration = SingletonConfiguration(SingletonType.UNICAST)
    val monitoring = StepMonitoringConfiguration()
    var interval: Duration? = null
}

@PluginComponent
internal class TestSourceBinder : StepBinder {
    override val type = "test.source"
    override val placement = Placement.ROOT
    override val properties = properties {
        value("interval", Duration::class, "Polling interval", shorthand = true)
        monitoring()
    }

    override fun bind(anchor: StepAnchor, node: ObjectNode, context: BindingContext): StepSpecification<*, *, *> {
        val scenario = (anchor as StepAnchor.Root).scenario as ScenarioSpecification
        val step = TestSourceSpecification(TestDefaultsBinder.default)
        step.interval = context.value<Duration>(node, "interval")
        require(step.interval != Duration.ZERO) { "The interval is too short" }
        node["monitoring"]?.let { context.bindMonitoring(step.monitoring, it) }
        (scenario as StepSpecificationRegistry).add(step)
        return step
    }
}

@PluginComponent
internal class TestDefaultsBinder : ScenarioDefaultsBinder {
    override val namespace = "test"
    override val properties = properties { value("url", String::class, "Default URL") }

    override fun bind(scenario: ConfigurableScenarioSpecification, node: ObjectNode, context: BindingContext) {
        default = context.value<String>(node, "url")
    }

    companion object {
        var default: String? = null
    }
}
