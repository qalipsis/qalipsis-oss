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

import io.qalipsis.api.annotations.ScenarioParameter
import jakarta.inject.Named
import javax.lang.model.type.DeclaredType
import javax.lang.model.type.PrimitiveType
import javax.lang.model.type.TypeMirror

/**
 * Utility class to find out the type of a type.
 *
 * @author Eric Jessé
 */
internal class InjectionResolutionUtils(private val typeUtils: TypeUtils) {

    /**
     * Generates the reading of the configuration parameter [parameter] into an argument of type [paramType]. A
     * [SECRET_TYPE] is read each time it is used, since the secrets are only provided for the campaigns. A
     * [CAMPAIGN_VALUE_TYPE] reads the value of the running campaign each time it is used, and the value of the
     * factory or the default value when the campaign does not set it.
     */
    fun buildParameterResolution(parameter: ScenarioParameter, paramType: TypeMirror): String =
        if (isCampaignValue(paramType)) {
            buildCampaignValueResolution(parameter, paramType as DeclaredType)
        } else {
            buildPropertyResolution(parameter, paramType)
        }

    private fun buildPropertyResolution(parameter: ScenarioParameter, paramType: TypeMirror): String {
        val key = parameter.key.trim()
        val isOptional = typeUtils.isOptionalWithGeneric(paramType)
        val propertyTypeName = when {
            isOptional -> "${typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType)}.class"
            paramType is PrimitiveType -> PRIMITIVES_TYPES[paramType.toString()]
            else -> "${typeUtils.erase(paramType)}.class"
        }
        return when {
            isSecret(paramType) -> "$SECRET_TYPE.resolvedBy(() -> injector.getRequiredSecret(\"$key\").getValue())"
            isOptional -> "($paramType) injector.getProperty(\"$key\", $propertyTypeName)"
            parameter.defaultValue.isEmpty() -> "injector.getRequiredProperty(\"$key\", $propertyTypeName)"
            else -> "injector.getProperty(\"$key\", $propertyTypeName, ($paramType) injector.getConversionService().convertRequired(\"${parameter.defaultValue}\", $propertyTypeName))"
        }
    }

    fun isSecret(paramType: TypeMirror) = typeUtils.erase(paramType).toString() == SECRET_TYPE

    /**
     * Whether the argument reads the value of the parameter set for the running campaign, each time it is used.
     */
    fun isCampaignValue(paramType: TypeMirror) =
        paramType is DeclaredType && paramType.typeArguments.size == 1 && typeUtils.erase(paramType).toString() == CAMPAIGN_VALUE_TYPE

    /**
     * Type of the value of the parameter: the argument of the [CAMPAIGN_VALUE_TYPE], or the type of the argument.
     */
    fun valueType(paramType: TypeMirror): TypeMirror =
        if (isCampaignValue(paramType)) typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType) else paramType

    private fun buildCampaignValueResolution(parameter: ScenarioParameter, paramType: DeclaredType): String {
        val valueType = typeUtils.getTypeOfFirstGeneric(paramType)
        val key = parameter.key.trim()
        val fallback = buildParameterResolution(parameter, valueType)
        return if (typeUtils.isOptionalWithGeneric(valueType)) {
            val propertyType = typeUtils.erase(typeUtils.getTypeOfFirstGeneric(valueType as DeclaredType))
            "($paramType) () -> { $valueType value = ($valueType) injector.getCampaignProperty(getName(), \"$key\", $propertyType.class); return value.isPresent() ? value : $fallback; }"
        } else {
            "($paramType) () -> injector.getCampaignProperty(getName(), \"$key\", ${typeUtils.erase(valueType)}.class).orElseGet(() -> $fallback)"
        }
    }

    /**
     * Returns the type of the parameter as declared to the head: `integer`, `decimal`, `boolean`, `duration` or
     * `string`, depending on the type of the value of the argument.
     */
    fun parameterType(paramType: TypeMirror): String {
        val argumentValueType = valueType(paramType)
        val valueType = if (typeUtils.isOptionalWithGeneric(argumentValueType)) {
            typeUtils.getTypeOfFirstGeneric(argumentValueType as DeclaredType)
        } else {
            argumentValueType
        }
        val typeName = if (valueType is PrimitiveType) valueType.toString() else typeUtils.erase(valueType).toString()
        return PARAMETER_TYPES.entries.firstOrNull { (_, typeNames) -> typeName in typeNames }?.key ?: STRING_PARAMETER_TYPE
    }

    fun buildUnqualifiedResolution(paramType: TypeMirror): String {
        return when {
            typeUtils.isOptionalWithGeneric(paramType) -> {
                val genericType = typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType)
                """injector.findBean(${genericType}.class)"""
            }

            typeUtils.isIterableWithGeneric(paramType) -> {
                val genericType = typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType)
                """($paramType) injector.getConversionService().convertRequired(injector.getBeansOfType(${genericType}.class), 
                    ${typeUtils.erase(paramType)}.class)""".trimIndent()
            }

            else -> {
                """injector.getBean(${paramType}.class)"""
            }
        }
    }

    fun buildNamedQualifierResolution(named: Named, paramType: TypeMirror): String {
        return when {
            typeUtils.isOptionalWithGeneric(paramType) -> {
                val genericType = typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType)
                """injector.findBean(${genericType}.class, io.micronaut.inject.qualifiers.Qualifiers.byName("${named.value}"))"""
            }

            typeUtils.isIterableWithGeneric(paramType) -> {
                val genericType = typeUtils.getTypeOfFirstGeneric(paramType as DeclaredType)
                """($paramType) injector.getConversionService().convertRequired(injector.getBeansOfType(${genericType}.class, io.micronaut.inject.qualifiers.Qualifiers.byName("${named.value}")), ${
                    typeUtils.erase(
                        paramType
                    )
                }.class)"""
            }

            else -> {
                """injector.getBean(${paramType}.class, io.micronaut.inject.qualifiers.Qualifiers.byName("${named.value}"))"""
            }
        }
    }

    companion object {

        const val SECRET_TYPE = "io.qalipsis.api.scenario.Secret"

        const val CAMPAIGN_VALUE_TYPE = "java.util.function.Supplier"

        private const val STRING_PARAMETER_TYPE = "string"

        private val PARAMETER_TYPES = mapOf(
            "integer" to setOf(
                "int", "long", "short", "byte", "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.lang.Byte",
                "java.math.BigInteger"
            ),
            "decimal" to setOf("float", "double", "java.lang.Float", "java.lang.Double", "java.math.BigDecimal"),
            "boolean" to setOf("boolean", "java.lang.Boolean"),
            "duration" to setOf("java.time.Duration"),
        )

        @JvmStatic
        private val PRIMITIVES_TYPES = mapOf(
            "boolean" to "java.lang.Boolean.TYPE",
            "byte" to "java.lang.Byte.TYPE",
            "short" to "java.lang.Short.TYPE",
            "int" to "java.lang.Integer.TYPE",
            "long" to "java.lang.Long.TYPE",
            "char" to "java.lang.Character.TYPE",
            "float" to "java.lang.Float.TYPE",
            "double" to "java.lang.Double.TYPE"
        )
    }
}
