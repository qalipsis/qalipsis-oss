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

package io.qalipsis.api.processors.ksp

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSValueParameter
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.qalipsis.api.processors.ScenarioMetadata

/**
 * Generates the Kotlin code resolving the arguments of the functions declaring scenarios, and of the constructors of
 * their classes, from the [io.qalipsis.api.scenario.Injector] named `injector`.
 *
 * The classes of the values are the primitive ones for the non-nullable primitive arguments, and the boxed ones in the
 * generic types, as the Java code generated with KAPT does.
 *
 * @author Eric Jessé
 */
internal class KspInjectionResolution(resolver: Resolver) {

    private val iterableType = resolver.builtIns.iterableType

    private val anyType = resolver.builtIns.anyType

    /**
     * Generates the resolution of the argument [parameter].
     */
    fun resolve(parameter: KSValueParameter): CodeBlock {
        val type = parameter.type.resolve().expanded()
        val scenarioParameter = parameter.annotationNamed(SCENARIO_PARAMETER_ANNOTATION)
        val named = parameter.annotationNamed(NAMED_ANNOTATION)
        return when {
            scenarioParameter != null -> buildParameterResolution(scenarioParameter, type)
            named != null -> buildBeanResolution(type, CodeBlock.of("%T.byName(%S)", QUALIFIERS, named.stringArgument("value")))
            else -> buildBeanResolution(type, null)
        }
    }

    /**
     * Generates the reading of the configuration parameter [parameter] into an argument of type [type]. A secret is
     * read each time it is used, since the secrets are only provided for the campaigns. A campaign value reads the
     * value of the running campaign each time it is used, and the value of the factory or the default value when the
     * campaign does not set it.
     */
    private fun buildParameterResolution(parameter: KSAnnotation, type: KSType): CodeBlock =
        if (isCampaignValue(type)) {
            buildCampaignValueResolution(parameter, type)
        } else {
            buildPropertyResolution(parameter, type, boxed = false)
        }

    private fun buildPropertyResolution(parameter: KSAnnotation, type: KSType, boxed: Boolean): CodeBlock {
        val key = parameter.stringArgument("key").trim()
        val defaultValue = parameter.stringArgument("defaultValue")
        return when {
            isSecret(type) -> CodeBlock.of("%T.resolvedBy { injector.getRequiredSecret(%S).value }", SECRET, key)
            isOptional(type) -> CodeBlock.of("injector.getProperty(%S, %L)", key, classLiteral(firstGeneric(type), boxed = true))
            defaultValue.isEmpty() -> CodeBlock.of("injector.getRequiredProperty(%S, %L)", key, classLiteral(type, boxed))
            else -> {
                val valueClass = classLiteral(type, boxed)
                CodeBlock.of(
                    "injector.getProperty(%S, %L, injector.conversionService.convertRequired(%S, %L))",
                    key, valueClass, defaultValue, valueClass
                )
            }
        }
    }

    private fun buildCampaignValueResolution(parameter: KSAnnotation, type: KSType): CodeBlock {
        val valueType = firstGeneric(type)
        val key = parameter.stringArgument("key").trim()
        val fallback = buildPropertyResolution(parameter, valueType, boxed = true)
        return if (isOptional(valueType)) {
            CodeBlock.of(
                "%T { injector.getCampaignProperty(name, %S, %L).takeIf { it.isPresent } ?: %L }",
                SUPPLIER, key, classLiteral(firstGeneric(valueType), boxed = true), fallback
            )
        } else {
            CodeBlock.of(
                "%T { injector.getCampaignProperty(name, %S, %L).orElseGet { %L } }",
                SUPPLIER, key, classLiteral(valueType, boxed = true), fallback
            )
        }
    }

    private fun buildBeanResolution(type: KSType, qualifier: CodeBlock?): CodeBlock {
        val qualifierArgument = qualifier?.let { CodeBlock.of(", %L", it) } ?: CodeBlock.of("")
        return when {
            isOptional(type) -> CodeBlock.of("injector.findBean(%L%L)", classLiteral(firstGeneric(type), boxed = true), qualifierArgument)
            isIterable(type) -> CodeBlock.of(
                "injector.conversionService.convertRequired(injector.getBeansOfType(%L%L), %L) as %T",
                classLiteral(firstGeneric(type), boxed = true), qualifierArgument, classLiteral(type, boxed = true),
                type.toTypeName()
            )

            else -> CodeBlock.of("injector.getBean(%L%L)", classLiteral(type, boxed = false), qualifierArgument)
        }
    }

    /**
     * Generates the class literal of the erased [type]: the primitive class for a non-nullable primitive type, unless
     * [boxed] is set.
     */
    private fun classLiteral(type: KSType, boxed: Boolean): CodeBlock {
        val className = erasedClassName(type)
        return if (boxed || type.isMarkedNullable) {
            CodeBlock.of("%T::class.javaObjectType", className)
        } else {
            CodeBlock.of("%T::class.java", className)
        }
    }

    private fun erasedClassName(type: KSType): ClassName =
        (type.declaration as? KSClassDeclaration)?.toClassName() ?: ANY

    fun isSecret(type: KSType) = qualifiedName(type) == SECRET.canonicalName

    fun isOptional(type: KSType) = type.arguments.size == 1 && qualifiedName(type) == OPTIONAL

    private fun isIterable(type: KSType) =
        type.arguments.size == 1 && iterableType.isAssignableFrom(type.starProjection().makeNotNullable())

    /**
     * Whether the argument reads the value of the parameter set for the running campaign, each time it is used.
     */
    fun isCampaignValue(type: KSType) = type.arguments.size == 1 && qualifiedName(type) == SUPPLIER.canonicalName

    /**
     * Type of the value of the parameter: the argument of the campaign value, or the type of the argument.
     */
    fun valueType(type: KSType): KSType = if (isCampaignValue(type)) firstGeneric(type) else type

    /**
     * Type of the first generic argument of [type], [Any] for a star projection.
     */
    fun firstGeneric(type: KSType): KSType = type.arguments.first().type?.resolve()?.expanded() ?: anyType

    /**
     * Returns the type of the parameter as declared to the head: `integer`, `decimal`, `boolean`, `duration` or
     * `string`, depending on the type of the value of the argument.
     */
    fun parameterType(type: KSType): String {
        val argumentValueType = valueType(type)
        val valueType = if (isOptional(argumentValueType)) firstGeneric(argumentValueType) else argumentValueType
        return ScenarioMetadata.parameterType(qualifiedName(valueType).orEmpty())
    }

    private fun qualifiedName(type: KSType) = type.declaration.qualifiedName?.asString()

    private companion object {

        const val SCENARIO_PARAMETER_ANNOTATION = "io.qalipsis.api.annotations.ScenarioParameter"

        const val NAMED_ANNOTATION = "jakarta.inject.Named"

        const val OPTIONAL = "java.util.Optional"

        val SECRET = ClassName("io.qalipsis.api.scenario", "Secret")

        val SUPPLIER = ClassName("java.util.function", "Supplier")

        val QUALIFIERS = ClassName("io.micronaut.inject.qualifiers", "Qualifiers")

        val ANY = ClassName("kotlin", "Any")
    }
}

/**
 * Replaces a type alias by the type it stands for.
 */
internal fun KSType.expanded(): KSType {
    val alias = declaration as? KSTypeAlias ?: return this
    val aliased = alias.type.resolve().expanded()
    return if (isMarkedNullable) aliased.makeNullable() else aliased
}
