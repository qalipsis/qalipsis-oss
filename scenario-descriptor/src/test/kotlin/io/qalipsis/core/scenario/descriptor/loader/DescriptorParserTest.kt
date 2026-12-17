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

package io.qalipsis.core.scenario.descriptor.loader

import assertk.all
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import assertk.assertions.startsWith
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.SourceLocation
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

internal class DescriptorParserTest {

    @Test
    internal fun `should read the values of a YAML document with their locations`() {
        val root = parse("a: 1\nb:\n  - text\n  - 1.10\n  - true\n  -\n").single()

        assertThat(root["a"] as ScalarNode).all {
            prop(ScalarNode::value).isEqualTo(1)
            prop(ScalarNode::location).isEqualTo(SourceLocation("test.yaml", 1, 4))
        }
        val items = root.required("b").asList().items.map { it.asScalar() }
        assertThat(items.map { it.value }).containsExactly("text", 1.10, true, null)
        assertThat(items[1]).all {
            prop(ScalarNode::text).isEqualTo("1.10")
            prop(ScalarNode::location).isEqualTo(SourceLocation("test.yaml", 4, 5))
        }
        assertThat(root.locationOf("b")).isEqualTo(SourceLocation("test.yaml", 2, 1))
    }

    @Test
    internal fun `should locate the names and the values of the fields`() {
        val root = parse("name: login\ntimeout: PT5S\nretries: three\n").single()

        assertThat(listOf("name", "timeout", "retries").map(root::locationOf)).containsExactly(
            SourceLocation("test.yaml", 1, 1), SourceLocation("test.yaml", 2, 1), SourceLocation("test.yaml", 3, 1)
        )
        assertThat(root.required("retries").location).isEqualTo(SourceLocation("test.yaml", 3, 10))
        assertThat(root.errorOn("retries", "The property 'retries' is unknown").message)
            .isEqualTo("test.yaml:3:1: The property 'retries' is unknown")
    }

    @Test
    internal fun `should read a JSON document with the locations`() {
        val root = DescriptorParser.parse("test.JSON", "{\n\t\"a\": [\"x\\/y\"]}").single().asObject()

        assertThat(root.required("a").asList().items.single().asScalar()).all {
            prop(ScalarNode::value).isEqualTo("x/y")
            prop(ScalarNode::location).isEqualTo(SourceLocation("test.JSON", 2, 8))
        }
    }

    @Test
    internal fun `should read all the documents of a file but the empty ones`() {
        val documents = parse("---\na: 1\n---\n---\na: 2\n")

        assertThat(documents).hasSize(2)
        assertThat(documents[1].location.line).isEqualTo(5)
    }

    @Test
    internal fun `should resolve the aliases`() {
        val root = parse("a: &x { b: 1 }\nc: *x\nd: &y [text]\ne: [5, *y]").single()

        assertThat(root["c"]).isSameInstanceAs(root["a"])
        assertThat(root.required("e").asList().items[1]).isSameInstanceAs(root["d"])
        assertThat(assertThrows<DescriptorException> { parse("a: &x 1\nb: *x") }.message)
            .isEqualTo("test.yaml:2:4: The anchor 'x' is not the one of an object or a list")
    }

    @Test
    internal fun `should locate the errors`() {
        assertThat(assertThrows<DescriptorException> { parse("a: 1\nb: [1\nc: 2") }.location.source).isEqualTo("test.yaml")
        assertThat(assertThrows<DescriptorException> { parse("a: 1\na: 2") }.message!!)
            .isEqualTo("test.yaml:2:1: The property 'a' is set several times")
        assertThat(assertThrows<DescriptorException> { DescriptorParser.parse("a.json", "{\"a\": ]") }.message!!).startsWith("a.json:1:")
    }

    /**
     * Parses the content as a file named `test.yaml`, whose documents should all be objects.
     */
    private fun parse(content: String): List<ObjectNode> = DescriptorParser.parse("test.yaml", content).map { it.asObject() }
}
