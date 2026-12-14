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

import io.qalipsis.api.retry.BackoffRetryPolicy
import io.qalipsis.api.retry.NoRetryPolicy
import io.qalipsis.api.retry.RetryPolicy
import io.qalipsis.api.scenario.descriptor.BindingContext
import io.qalipsis.api.scenario.descriptor.CommonStepProperties
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.value
import java.time.Duration

/**
 * Creates the retry policy of a scenario or of a step: `none`, `backoff` or `{ backoff: { ... } }`.
 */
internal fun BindingContext.retryPolicy(node: DescriptorNode): RetryPolicy {
    val (type, options) = node.typeAndOptions("retry policy")
    return when (type) {
        "none" -> NoRetryPolicy().also { options.fields.keys.firstOrNull()?.let { throw options.errorOn(it, "No option is expected") } }
        "backoff" -> backoff(options)
        else -> throw node.error("The retry policy '$type' is unknown, expected: none, backoff")
    }
}

/**
 * Creates a [BackoffRetryPolicy] from its options, each absent option keeping the default value of the policy.
 *
 * For example `{ backoff: { retries: 3, delay: PT1S, multiplier: 2, maxDelay: PT10S } }` retries after 1, 2 and 4 seconds.
 */
private fun BindingContext.backoff(options: ObjectNode): RetryPolicy {
    CommonStepProperties.BACKOFF_DECLARATION.validate(options)
    val default = BackoffRetryPolicy()
    return BackoffRetryPolicy(
        retries = atLeast(options, "retries", 0) ?: default.retries,
        delay = positiveDuration(options, "delay") ?: default.delay,
        multiplier = atLeast(options, "multiplier", 1.0) ?: default.multiplier,
        maxDelay = positiveDuration(options, "maxDelay") ?: default.maxDelay
    )
}

/**
 * Reads the nodes written as `type` or `{ type: { options } }`.
 */
internal fun DescriptorNode.typeAndOptions(description: String): Pair<String, ObjectNode> = when (this) {
    is ScalarNode -> text to ObjectNode(emptyMap(), location)
    else -> asObject().fields.entries.singleOrNull()?.let { (type, options) ->
        type to if (options is ScalarNode && options.value == null) ObjectNode(emptyMap(), options.location) else options.asObject()
    } ?: throw error("A single $description is expected")
}

/**
 * Reads the optional number [name] of [node], failing when it is lower than [minimum].
 */
internal inline fun <reified T> BindingContext.atLeast(node: ObjectNode, name: String, minimum: T): T?
        where T : Number, T : Comparable<T> =
    value<T>(node, name)?.also {
        if (it < minimum) throw node.required(name).error("The value of '$name' should be at least $minimum")
    }

/**
 * Reads the optional duration [name] of [node], failing when it is zero or negative.
 */
internal fun BindingContext.positiveDuration(node: ObjectNode, name: String): Duration? =
    value<Duration>(node, name)?.also {
        if (it <= Duration.ZERO) throw node.required(name).error("The duration '$name' should be positive")
    }
