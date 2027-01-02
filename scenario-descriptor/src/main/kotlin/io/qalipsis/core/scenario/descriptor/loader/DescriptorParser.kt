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

import tools.jackson.core.JacksonException
import tools.jackson.core.JsonParser
import tools.jackson.core.JsonToken
import tools.jackson.core.ObjectReadContext
import tools.jackson.core.TokenStreamLocation
import tools.jackson.core.json.JsonFactory
import tools.jackson.dataformat.yaml.YAMLFactory
import tools.jackson.dataformat.yaml.YAMLParser
import io.qalipsis.api.scenario.descriptor.DescriptorException
import io.qalipsis.api.scenario.descriptor.DescriptorNode
import io.qalipsis.api.scenario.descriptor.ListNode
import io.qalipsis.api.scenario.descriptor.ObjectNode
import io.qalipsis.api.scenario.descriptor.ScalarNode
import io.qalipsis.api.scenario.descriptor.SourceLocation

/**
 * Reads the YAML and JSON documents into trees of [DescriptorNode]s, keeping the location of all the nodes,
 * so that any later error, even detected when binding a step, can point to the line and column of the faulty value.
 *
 * Jackson is used as a streaming parser, and not to build its own tree, because its tree does not keep the locations.
 *
 * Beyond the JSON data model, the YAML features supported are:
 * - several documents in a file, separated by `---`;
 * - anchors and aliases of objects and lists, to reuse a part of the document:
 *   ```yaml
 *   retry: &standard-retry { backoff: { retries: 3 } }
 *   steps:
 *     - http: { url: /orders, retry: *standard-retry }
 *   ```
 *   The alias gives the same node as the anchor, with its original location. The anchors of single values are not
 *   supported, because Jackson does not provide them.
 *
 * A property set twice in the same object is an error, while Jackson would silently keep the last value.
 */
internal object DescriptorParser {

    private val json = JsonFactory()

    private val yaml = YAMLFactory()

    /**
     * Returns the root nodes of all the documents of a file, ignoring the empty ones.
     *
     * @param source name of the file, the ones ending with `.json` are read as JSON, and the others as YAML
     */
    fun parse(source: String, content: String): List<DescriptorNode> {
        val factory = if (source.endsWith(".json", ignoreCase = true)) json else yaml
        return factory.createParser(ObjectReadContext.empty(), content).use { parser ->
            try {
                DocumentReader(parser, source).readAll()
            } catch (e: JacksonException) {
                throw DescriptorException(e.location.toSourceLocation(source), e.originalMessage, e)
            }
        }
    }

    /**
     * Converts the location of Jackson, which can be absent or unknown (negative values), into a [SourceLocation].
     */
    private fun TokenStreamLocation?.toSourceLocation(source: String) =
        SourceLocation(source, this?.lineNr?.coerceAtLeast(1) ?: 1, this?.columnNr?.coerceAtLeast(1) ?: 1)

    /**
     * Reads the tokens of a single file, one node after the other. A reader is not thread-safe and used only once.
     */
    private class DocumentReader(private val parser: JsonParser, private val source: String) {

        // Objects and lists having an anchor in YAML, by anchor name, to resolve the later aliases.
        private val anchors = mutableMapOf<String, DescriptorNode>()

        /**
         * Reads the root node of each document of the file. A document without content, such as the one before
         * a leading `---`, is read as a null value and ignored.
         */
        fun readAll(): List<DescriptorNode> = generateSequence { parser.nextToken() }
            .map { read() }
            .filterNot { it is ScalarNode && it.value == null }
            .toList()

        /**
         * Reads the node starting at the current token, the whole object or list included, and leaves the parser
         * on the last token of the node.
         *
         * A scalar keeps both its typed value and its text as written: `1.10` is the number `1.1` and the text `1.10`.
         */
        private fun read(): DescriptorNode {
            val location = location()
            if ((parser as? YAMLParser)?.isCurrentAlias == true) {
                return anchors[parser.string]
                    ?: throw DescriptorException(location, "The anchor '${parser.string}' is not the one of an object or a list")
            }
            return when (parser.currentToken()) {
                JsonToken.START_OBJECT -> anchored { readObject(location) }
                JsonToken.START_ARRAY -> anchored { readList(location) }
                JsonToken.VALUE_NULL -> ScalarNode(null, "", location)
                JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE -> ScalarNode(parser.booleanValue, parser.string, location)
                JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT -> ScalarNode(parser.numberValue, parser.string, location)
                JsonToken.VALUE_STRING -> ScalarNode(parser.string, parser.string, location)
                else -> throw DescriptorException(location, "The value is not supported")
            }
        }

        /**
         * Keeps the node by its anchor, if any. The parser does not provide the anchors of the single values.
         */
        private fun anchored(read: () -> DescriptorNode): DescriptorNode {
            val anchor = (parser as? YAMLParser)?.objectId?.toString()
            return read().also { node -> anchor?.let { anchors[it] = node } }
        }

        /**
         * Reads the fields of an object until its end, with the location of each name.
         *
         * @param location location of the start of the object
         */
        private fun readObject(location: SourceLocation): ObjectNode {
            val fields = linkedMapOf<String, DescriptorNode>()
            val keyLocations = mutableMapOf<String, SourceLocation>()
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                val name = parser.currentName()
                val keyLocation = location()
                if (keyLocations.put(name, keyLocation) != null) {
                    throw DescriptorException(keyLocation, "The property '$name' is set several times")
                }
                parser.nextToken()
                fields[name] = read()
            }
            return ObjectNode(fields, location, keyLocations)
        }

        /**
         * Reads the items of a list until its end.
         *
         * @param location location of the start of the list
         */
        private fun readList(location: SourceLocation): ListNode {
            val items = mutableListOf<DescriptorNode>()
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                items += read()
            }
            return ListNode(items, location)
        }

        /**
         * Location of the current token: the start of a value, or the name of a field.
         */
        private fun location() = parser.currentTokenLocation().toSourceLocation(source)
    }
}
