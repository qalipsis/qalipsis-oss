/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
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

package io.qalipsis.api.scenario.descriptor

/**
 * Position in the source of a declarative scenario. [line] and [column] start at 1.
 */
data class SourceLocation(val source: String, val line: Int, val column: Int) {

    override fun toString() = "$source:$line:$column"
}

/**
 * Error in a declarative scenario, the message starts with the location of the faulty node.
 */
class DescriptorException(
    val location: SourceLocation,
    val reason: String,
    cause: Throwable? = null
) : IllegalArgumentException("$location: $reason", cause)

/**
 * Element of a declarative scenario, independently of its format.
 */
sealed class DescriptorNode {

    abstract val location: SourceLocation

    /**
     * Description of the kind of node, for the error messages.
     */
    internal abstract val kind: String

    /**
     * Creates an error located on the node.
     */
    fun error(reason: String, cause: Throwable? = null) = DescriptorException(location, reason, cause)

    /**
     * Returns the node as an [ObjectNode], or fails with an error located on it.
     */
    fun asObject(): ObjectNode = this as? ObjectNode ?: throw error("An object is expected, but was $kind")

    /**
     * Returns the node as a [ListNode], or fails with an error located on it.
     */
    fun asList(): ListNode = this as? ListNode ?: throw error("A list is expected, but was $kind")

    /**
     * Returns the node as a [ScalarNode], or fails with an error located on it.
     */
    fun asScalar(): ScalarNode = this as? ScalarNode ?: throw error("A single value is expected, but was $kind")
}

/**
 * Single value.
 *
 * @property value typed value: a [String], a [Number], a [Boolean] or `null`
 * @property text value as written in the source, for example `1.10` when the value is the number `1.1`
 */
class ScalarNode(val value: Any?, val text: String, override val location: SourceLocation) : DescriptorNode() {

    override val kind get() = if (value == null) "empty" else "'$text'"
}

/**
 * Ordered items, a sequence in YAML, an array in JSON. [location] is where the list starts.
 */
class ListNode(val items: List<DescriptorNode>, override val location: SourceLocation) : DescriptorNode() {

    override val kind get() = "a list"
}

/**
 * Set of named fields, in the order of the source: a mapping in YAML, an object in JSON.
 *
 * An object knows three kinds of locations, so that each error points to the most relevant place of the source:
 * - [location]: where the object starts, used when something is wrong with the object as a whole,
 *   for example a missing required field (see [required]);
 * - the location of the name of each field, returned by [locationOf] and used by [errorOn],
 *   for example for an unknown or forbidden field;
 * - the location of the value of each field, carried by the field itself ([DescriptorNode.location]),
 *   used when the value is invalid, for example with `fields["timeout"]!!.error("...")`.
 *
 * Example, for the following file `scenario.yaml`:
 *
 * ```yaml
 * name: login        # line 1
 * timeout: PT5S      # line 2
 * retries: three     # line 3
 * ```
 *
 * The root object has the fields `name`, `timeout` and `retries`, and its key locations are:
 *
 * ```
 * name    -> scenario.yaml:1:1
 * timeout -> scenario.yaml:2:1
 * retries -> scenario.yaml:3:1
 * ```
 *
 * The values have their own locations: the scalar `three` is at `scenario.yaml:3:10`. Then:
 * - `errorOn("retries", "The property 'retries' is unknown")` fails with `scenario.yaml:3:1: The property 'retries' is unknown`;
 * - `required("retries").error("A number is expected")` fails with `scenario.yaml:3:10: A number is expected`.
 *
 * @param keyLocations locations of the names of the fields, by name. A name absent from it is located at [location],
 * which is the case of the objects created by code rather than parsed from a source.
 */
class ObjectNode(
    val fields: Map<String, DescriptorNode>,
    override val location: SourceLocation,
    private val keyLocations: Map<String, SourceLocation> = emptyMap()
) : DescriptorNode() {

    override val kind get() = "an object"

    /**
     * Returns the field, or `null` when it is absent.
     */
    operator fun get(name: String): DescriptorNode? = fields[name]

    /**
     * Returns the field, or fails when it is absent.
     */
    fun required(name: String): DescriptorNode = fields[name] ?: throw error("The property '$name' is missing")

    /**
     * Returns the location of the name of a field.
     */
    fun locationOf(name: String): SourceLocation = keyLocations[name] ?: location

    /**
     * Creates an error located on the name of a field.
     */
    fun errorOn(name: String, reason: String, cause: Throwable? = null) =
        DescriptorException(locationOf(name), reason, cause)

    /**
     * Splits the fields in two objects: the ones matching the predicate, then the others.
     */
    fun partition(predicate: (String) -> Boolean): Pair<ObjectNode, ObjectNode> {
        val (matching, others) = fields.entries.partition { predicate(it.key) }
        return copy(matching) to copy(others)
    }

    /**
     * Creates an object with the given fields only. The locations of all the keys are kept, since they are only read by name.
     */
    private fun copy(entries: List<Map.Entry<String, DescriptorNode>>) =
        ObjectNode(entries.associate { it.toPair() }, location, keyLocations)
}
