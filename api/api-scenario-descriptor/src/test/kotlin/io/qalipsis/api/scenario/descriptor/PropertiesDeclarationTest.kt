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

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsOnly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

internal class PropertiesDeclarationTest {

    @Test
    internal fun `given an object when normalizing then it is kept`() {
        val node = node("url" to scalar("a"))

        assertThat(DECLARATION.normalize(node)).isSameInstanceAs(node)
    }

    @Test
    internal fun `given an empty value when normalizing then an empty object is returned`() {
        assertThat(DECLARATION.normalize(scalar(null)).fields).isEmpty()
    }

    @Test
    internal fun `given a short form when normalizing then the shorthand property is set`() {
        val value = scalar("a")

        assertThat(DECLARATION.normalize(value).fields).containsOnly("url" to value)
    }

    @Test
    internal fun `given no shorthand when normalizing a value then it fails`() {
        val exception = assertThrows<DescriptorException> { PropertiesDeclaration.NONE.normalize(scalar("a")) }

        assertThat(exception.message).isEqualTo("test:1:1: An object is expected, but was 'a'")
    }

    @Test
    internal fun `given a valid object when validating then no error is thrown`() {
        DECLARATION.validate(
            node(
                "url" to scalar("a"),
                "headers" to node("any" to list()),
                "hosts" to list(scalar("a")),
                "stages" to list(node("count" to scalar(1))),
                "steps" to list(),
                "body" to list(node()),
                "request" to scalar("/orders"),
                "monitoring" to node("events" to scalar(true))
            )
        )
    }

    @ParameterizedTest
    @MethodSource("invalidNodes")
    internal fun `given an invalid object when validating then the error is located`(node: ObjectNode, message: String) {
        assertThat(assertThrows<DescriptorException> { DECLARATION.validate(node) }.message).isEqualTo(message)
    }

    @Test
    internal fun `given ambiguous properties when declaring them then it fails`() {
        assertThrows<IllegalArgumentException> {
            properties {
                value("a", String::class, "")
                expression("a", "")
            }
        }
        assertThrows<IllegalArgumentException> {
            properties {
                value("a", String::class, "", shorthand = true)
                value("b", String::class, "", shorthand = true)
            }
        }
    }

    @Test
    internal fun `given an object when splitting it then the locations are kept`() {
        val (matching, others) = node("a" to scalar(1), "b" to scalar(2), "c" to scalar(3)).partition { it == "b" }

        assertThat(matching.fields.keys.toList()).containsExactly("b")
        assertThat(others.fields.keys.toList()).containsExactly("a", "c")
        assertThat(others.locationOf("c")).isEqualTo(keyLocation("c"))
    }

    @Test
    internal fun `given short forms when reading the items then they are all objects`() {
        val rule = scalar("a")

        assertThat(RULES.itemsOf(rule).map { it.fields }).containsExactly(mapOf("expression" to rule))
        assertThat(RULES.itemsOf(list(rule, node("expression" to rule))).map { it.fields })
            .containsExactly(mapOf("expression" to rule), mapOf("expression" to rule))
        assertThrows<DescriptorException> { properties { value("a", String::class, "") }.itemsOf(rule) }
    }

    @Test
    internal fun `given expressions, rules and a source when validating then no error is thrown`() {
        val steps = node("steps" to list())

        SOURCES.validate(node("send" to scalar("a"), "that" to scalar("a"), "on" to scalar("a")))
        SOURCES.validate(node("send" to list(scalar("a")), "that" to list(scalar("a")), "on" to steps))
    }

    @ParameterizedTest
    @MethodSource("invalidSources")
    internal fun `given wrong expressions, rules or source when validating then the error is located`(
        node: ObjectNode, message: String
    ) {
        assertThat(assertThrows<DescriptorException> { SOURCES.validate(node) }.message).isEqualTo(message)
    }

    private companion object {

        val RULES = properties { expression("expression", "", required = true, shorthand = true) }

        val SOURCES = properties {
            expressions("send", "")
            objects("that", "", RULES)
            stepSource("on", "")
        }

        val LOCATION = SourceLocation("test", 1, 1)

        val DECLARATION = properties {
            value("url", String::class, "", required = true, shorthand = true)
            map("headers", "")
            values("hosts", String::class, "")
            objects("stages", "") { value("count", Int::class, "", required = true) }
            steps("steps", "")
            template("body", "")
            obj("request", "") { template("uri", "", required = true, shorthand = true) }
            monitoring()
        }

        /**
         * Gives a distinct location to each key, its column being the code of its first letter, to verify which one is reported.
         */
        fun keyLocation(name: String) = SourceLocation("test", 2, name.first().code)

        /**
         * Creates a single value, always located at `test:1:1`.
         */
        fun scalar(value: Any?) = ScalarNode(value, value?.toString().orEmpty(), LOCATION)

        /**
         * Creates a list, always located at `test:1:1`.
         */
        fun list(vararg items: DescriptorNode) = ListNode(items.toList(), LOCATION)

        /**
         * Creates an object, whose keys are located by [keyLocation].
         */
        fun node(vararg fields: Pair<String, DescriptorNode>) =
            ObjectNode(fields.toMap(), LOCATION, fields.associate { (name, _) -> name to keyLocation(name) })

        /**
         * Provides the node of a step and the expected error.
         */
        @JvmStatic
        fun invalidSources() = listOf(
            Arguments.of(node("send" to node()), "test:1:1: A single value is expected, but was an object"),
            Arguments.of(node("send" to list(list())), "test:1:1: A single value is expected, but was a list"),
            Arguments.of(node("that" to list(node())), "test:1:1: The property 'expression' is missing"),
            Arguments.of(node("on" to node()), "test:1:1: The property 'steps' is missing"),
            Arguments.of(node("on" to node("steps" to scalar("a"))), "test:1:1: A list is expected, but was 'a'")
        )

        /**
         * Provides the node of a step and the expected error.
         */
        @JvmStatic
        fun invalidNodes() = listOf(
            Arguments.of(node(), "test:1:1: The property 'url' is missing"),
            Arguments.of(node("url" to scalar("a"), "request" to scalar(null)), "test:1:1: The property 'uri' is missing"),
            Arguments.of(
                node("url" to scalar("a"), "b" to scalar(1)),
                "test:2:98: The property 'b' is unknown, expected: url, headers, hosts, stages, steps, body, request, monitoring"
            ),
            Arguments.of(node("url" to list()), "test:1:1: A single value is expected, but was a list"),
            Arguments.of(node("url" to scalar("a"), "headers" to scalar("b")), "test:1:1: An object is expected, but was 'b'"),
            Arguments.of(node("url" to scalar("a"), "steps" to node()), "test:1:1: A list is expected, but was an object"),
            Arguments.of(node("url" to scalar("a"), "stages" to list(node())), "test:1:1: The property 'count' is missing"),
            Arguments.of(
                node("url" to scalar("a"), "monitoring" to node("logs" to scalar(true))),
                "test:2:108: The property 'logs' is unknown, expected: events, meters"
            )
        )
    }
}
