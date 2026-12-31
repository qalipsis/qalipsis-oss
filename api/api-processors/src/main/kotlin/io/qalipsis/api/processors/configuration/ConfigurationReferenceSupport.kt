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

package io.qalipsis.api.processors.configuration

import java.io.File

/**
 * Rules shared by the processors of KAPT and KSP generating the reference of the configuration.
 *
 * @author Eric Jessé
 */
internal object ConfigurationReferenceSupport {

    private val VALUE_EXPRESSION_REGEX = Regex("""\$\{([^:}]+)(?::([^}]*))?}""")

    private val overrideReader = ConfigurationOverrideReader()

    private val tableGenerator = AsciidocTableGenerator()

    /**
     * Writes the reference of the [properties], completed with the overrides of [resourcesDir], into the file
     * `configuration-reference.adoc` of [outputDir], and returns the number of documented properties.
     */
    fun write(properties: Collection<ConfigurationProperty>, outputDir: String, resourcesDir: String): Int {
        val overrides = overrideReader.read(resourcesDir)
        val finalProperties = applyOverrides(properties.toList(), overrides.properties)
        if (finalProperties.isNotEmpty()) {
            File(outputDir).apply { mkdirs() }
                .resolve("configuration-reference.adoc")
                .writeText(tableGenerator.generate(finalProperties, overrides.groups))
        }
        return finalProperties.size
    }

    /**
     * Parses a `@Value` expression like `"${path:default}"` into a pair of (path, default).
     */
    fun parseValueExpression(expression: String): Pair<String?, String?> {
        val match = VALUE_EXPRESSION_REGEX.find(expression) ?: return null to null
        val path = match.groupValues[1]
        val defaultValue = match.groupValues[2].ifEmpty { null }
        return path to defaultValue
    }

    /**
     * Applies overrides: ignore properties, replace descriptions, and add extra entries.
     */
    fun applyOverrides(
        properties: List<ConfigurationProperty>,
        overrides: Map<String, PropertyOverride>
    ): List<ConfigurationProperty> {
        val result = mutableListOf<ConfigurationProperty>()

        for (prop in properties) {
            val override = overrides[prop.path]
            if (override != null) {
                if (override.ignore) continue
                result.add(
                    prop.copy(
                        description = override.description ?: prop.description,
                        defaultValue = override.default ?: prop.defaultValue,
                        type = override.type ?: prop.type
                    )
                )
            } else {
                result.add(prop)
            }
        }

        // Add extra entries from overrides that are not found in code.
        val existingPaths = result.map { it.path }.toSet()
        for ((path, override) in overrides) {
            if (path !in existingPaths && !override.ignore && override.type != null) {
                result.add(
                    ConfigurationProperty(
                        path = path,
                        type = override.type,
                        defaultValue = override.default,
                        description = override.description
                    )
                )
            }
        }

        return result
    }

    /**
     * Simplifies a fully qualified type name to its simple form.
     * Strips annotation prefixes (e.g. `@Positive int` -> `int`) and package qualifiers.
     */
    fun simplifyTypeName(typeName: String): String {
        // Strip annotation prefixes like @Positive, @NotEmpty, etc.
        val withoutAnnotations = typeName.replace(Regex("""@[\w.]+ """), "")
        return withoutAnnotations
            .replace(Regex("""[\w.]+\.(\w+)"""), "$1")
    }

    /**
     * Cleans up a doc comment string: strips leading `*`, whitespace, and `@param`/`@author` tags.
     * Returns null if the comment is blank or null.
     */
    fun cleanDocComment(docComment: String?): String? {
        if (docComment.isNullOrBlank()) return null

        val lines = docComment.lines()
            .map { it.trimStart().removePrefix("*").trimStart() }
            .dropWhile { it.isBlank() }

        val result = StringBuilder()
        for (line in lines) {
            // Stop at tag lines.
            if (line.startsWith("@")) break
            if (line.isBlank() && result.isNotEmpty()) break
            if (result.isNotEmpty()) result.append(" ")
            result.append(line.trim())
        }

        return result.toString().ifBlank { null }
    }
}
