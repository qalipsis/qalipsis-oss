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

package io.qalipsis.api.processors

/**
 * Rules and formats shared by the processors of the scenarios of KAPT and KSP.
 *
 * @author Eric Jessé
 */
internal object ScenarioMetadata {

    /**
     * Folder of the JSON metadata of the scenarios, one file per scenario named after its loader.
     */
    const val SCENARIOS_DIR = "META-INF/services/qalipsis/scenarios"

    /**
     * Package of the generated loaders of the scenarios.
     */
    const val LOADER_PACKAGE = "io.qalipsis.api.scenariosloader"

    /**
     * Validation rule for kebab-case scenario names.
     */
    val SCENARIO_NAME_VALIDATION_REGEX = Regex("^[-a-z0-9-]+$")

    /**
     * EPOCH for QALIPSIS, to create new versions.
     */
    private const val QALIPSIS_EPOCH = 1704067200

    /**
     * Name of the loader of the scenario declared by the function [functionName] of the JVM class [ownerSimpleName].
     */
    fun loaderClassName(ownerSimpleName: String, functionName: String) = "$ownerSimpleName\$\$$functionName"

    /**
     * Creates a version for a scenario declared without one, increasing at each compilation.
     */
    fun createVersion() = "0.${(System.currentTimeMillis() / 1000) - QALIPSIS_EPOCH}"

    /**
     * Content of the JSON metadata file of a scenario.
     */
    fun json(name: String, description: String, version: String, loader: String): String =
        """
            |{
            |  "name": "${escapeJson(name)}",
            |  "description": "${escapeJson(description)}",
            |  "version": "${escapeJson(version)}",
            |  "loader": "${escapeJson(loader)}"
            |}
        """.trimMargin()

    private fun escapeJson(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")

    /**
     * Type of a scenario parameter as declared to the head, by the qualified names of the types of its values.
     */
    val PARAMETER_TYPES = mapOf(
        "integer" to setOf(
            "int", "long", "short", "byte", "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.lang.Byte",
            "java.math.BigInteger", "kotlin.Int", "kotlin.Long", "kotlin.Short", "kotlin.Byte"
        ),
        "decimal" to setOf(
            "float", "double", "java.lang.Float", "java.lang.Double", "java.math.BigDecimal", "kotlin.Float", "kotlin.Double"
        ),
        "boolean" to setOf("boolean", "java.lang.Boolean", "kotlin.Boolean"),
        "duration" to setOf("java.time.Duration"),
    )

    /**
     * Type of the scenario parameters whose values have no other known type.
     */
    const val STRING_PARAMETER_TYPE = "string"

    /**
     * Returns the type of a scenario parameter whose value has the type [qualifiedName].
     */
    fun parameterType(qualifiedName: String) =
        PARAMETER_TYPES.entries.firstOrNull { (_, typeNames) -> qualifiedName in typeNames }?.key ?: STRING_PARAMETER_TYPE
}
