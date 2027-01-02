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

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.joinToCode
import com.squareup.kotlinpoet.ksp.toClassName
import io.qalipsis.api.processors.ScenarioMetadata
import java.time.Instant

/**
 * Generates the Kotlin implementation of [io.qalipsis.api.scenario.ScenarioLoader] for a function annotated with
 * [io.qalipsis.api.annotations.Scenario].
 *
 * @author Eric Jessé
 */
internal class KspScenarioLoaderGenerator(
    private val resolver: Resolver,
    private val function: KSFunctionDeclaration,
    private val logger: KSPLogger
) {

    private val resolution = KspInjectionResolution(resolver)

    private val owner = function.parentDeclaration as? KSClassDeclaration

    private val qualifiedMethodName = function.qualifiedName?.asString() ?: function.simpleName.asString()

    /**
     * Whether the function is called without instance of its class.
     */
    private val isStatic = owner == null || owner.classKind == ClassKind.OBJECT || Modifier.JAVA_STATIC in function.modifiers

    /**
     * Generates the loader, or returns null when the function cannot declare a scenario.
     */
    fun generate(): GeneratedLoader? {
        val annotation = function.annotationNamed(KspScenarioProcessor.SCENARIO_ANNOTATION) ?: return null
        val ownerSimpleName = ownerSimpleName() ?: return null
        val loaderClassName = ScenarioMetadata.loaderClassName(ownerSimpleName, function.simpleName.asString())

        val scenarioName = annotation.stringArgument("name").trim()
        verifyName(scenarioName)
        val description = annotation.stringArgument("description").trim()
        val version = annotation.stringArgument("version").takeIf(String::isNotBlank) ?: ScenarioMetadata.createVersion()

        val loader = TypeSpec.classBuilder(loaderClassName)
            .addSuperinterface(SCENARIO_LOADER)
            .addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S, %S", "UNCHECKED_CAST", "RedundantVisibilityModifier").build())
            .addProperty(overriddenProperty("name", STRING, CodeBlock.of("%S", scenarioName)))
            .addProperty(
                overriddenProperty(
                    "description", STRING.copy(nullable = true),
                    description.takeIf(String::isNotBlank)?.let { CodeBlock.of("%S", it) } ?: CodeBlock.of("null")
                )
            )
            .addProperty(overriddenProperty("version", STRING, CodeBlock.of("%S", version)))
            .addProperty(overriddenProperty("builtAt", INSTANT, CodeBlock.of("%T.parse(%S)", INSTANT, Instant.now().toString())))
            .addProperty(overriddenProperty("parameters", LIST.parameterizedBy(SCENARIO_PARAMETER), parametersDeclaration()))
            .addFunction(
                FunSpec.builder("load")
                    .addModifiers(KModifier.OVERRIDE)
                    .addParameter("injector", INJECTOR)
                    .addStatement("%L", loadingStatement())
                    .build()
            )
            .build()
        return GeneratedLoader(
            file = FileSpec.builder(ScenarioMetadata.LOADER_PACKAGE, loaderClassName).addType(loader).build(),
            qualifiedClassName = "${ScenarioMetadata.LOADER_PACKAGE}.$loaderClassName",
            scenarioName = scenarioName,
            description = description,
            version = version
        )
    }

    /**
     * Simple name of the JVM class owning the function: its class, or the facade class of its file.
     */
    @OptIn(KspExperimental::class)
    private fun ownerSimpleName(): String? =
        owner?.simpleName?.asString() ?: resolver.getOwnerJvmClassName(function)?.substringAfterLast('.')
            ?: run {
                logger.error("The JVM class of the function $qualifiedMethodName cannot be determined", function)
                null
            }

    private fun verifyName(scenarioName: String) {
        if (scenarioName.isBlank()) {
            logger.error("The scenario name on the function $qualifiedMethodName is empty", function)
        }
        if (!scenarioName.matches(ScenarioMetadata.SCENARIO_NAME_VALIDATION_REGEX)) {
            logger.error(
                "The scenario name '$scenarioName' on the function $qualifiedMethodName is not a valid kebab-case string",
                function
            )
        }
    }

    private fun overriddenProperty(name: String, type: com.squareup.kotlinpoet.TypeName, value: CodeBlock) =
        PropertySpec.builder(name, type, KModifier.OVERRIDE)
            .getter(FunSpec.getterBuilder().addStatement("return %L", value).build())
            .build()

    /**
     * Generates the call to the function annotated with [io.qalipsis.api.annotations.Scenario], depending on how it
     * is enclosed (file, Kotlin object, Java static function or class).
     */
    private fun loadingStatement(): CodeBlock {
        val arguments = arguments(function.parameters)
        return when {
            owner == null -> CodeBlock.of(
                "%M(%L)", MemberName(function.packageName.asString(), function.simpleName.asString()), arguments
            )

            isStatic -> CodeBlock.of("%T.%N(%L)", owner.toClassName(), function.simpleName.asString(), arguments)
            else -> CodeBlock.of(
                "%T(%L).%N(%L)",
                owner.toClassName(), arguments(constructorParameters()), function.simpleName.asString(), arguments
            )
        }
    }

    private fun arguments(parameters: List<KSValueParameter>): CodeBlock =
        parameters.map { CodeBlock.of("\n%L", resolution.resolve(it)) }.joinToCode(",")

    private fun constructorParameters(): List<KSValueParameter> =
        (owner?.primaryConstructor ?: owner?.getConstructors()?.firstOrNull())?.parameters.orEmpty()

    /**
     * Generates the list of the parameters declared with [io.qalipsis.api.annotations.ScenarioParameter], refusing
     * blank keys, the keys declared differently by several arguments and the secrets that are optional or have a
     * default value.
     */
    private fun parametersDeclaration(): CodeBlock {
        val arguments = (if (isStatic) emptyList() else constructorParameters()) + function.parameters
        val declarations = arguments.mapNotNull { argument ->
            argument.annotationNamed(SCENARIO_PARAMETER_ANNOTATION)?.let { declaration(argument, it) }
        }
        val parameters = declarations.groupBy { it.key }.map { (key, sameKey) ->
            if (sameKey.distinctBy { it.copy(description = null) }.size > 1) {
                logger.error(
                    "The parameter '$key' is declared differently by several arguments of the scenario on the function $qualifiedMethodName",
                    function
                )
            }
            sameKey.first().copy(description = sameKey.firstNotNullOfOrNull { it.description }).toCode()
        }
        return CodeBlock.of("listOf(%L)", parameters.joinToCode(", "))
    }

    private fun declaration(
        argument: KSValueParameter,
        annotation: com.google.devtools.ksp.symbol.KSAnnotation
    ): ParameterDeclaration {
        val type = argument.type.resolve().expanded()
        val key = annotation.stringArgument("key").trim()
        val defaultValue = annotation.stringArgument("defaultValue")
        verifyParameter(argument, key, defaultValue, type)
        val isSecret = resolution.isSecret(type)
        val valueType = resolution.valueType(type)
        return ParameterDeclaration(
            key = key,
            type = resolution.parameterType(type),
            required = isSecret || (defaultValue.isEmpty() && !resolution.isOptional(valueType)),
            defaultValue = defaultValue.ifEmpty { null }?.takeUnless { isSecret },
            description = annotation.stringArgument("description").trim().ifEmpty { null },
            secret = isSecret
        )
    }

    private fun verifyParameter(
        argument: KSValueParameter,
        key: String,
        defaultValue: String,
        type: com.google.devtools.ksp.symbol.KSType
    ) {
        if (key.isBlank()) {
            logger.error("A parameter of the scenario on the function $qualifiedMethodName has no key", argument)
        }
        if (resolution.isOptional(type) && resolution.isSecret(resolution.firstGeneric(type))) {
            logger.error("The secret '$key' of the scenario on the function $qualifiedMethodName cannot be optional", argument)
        }
        if (resolution.isCampaignValue(type)) {
            val valueType = resolution.valueType(type)
            val secretValue = resolution.isSecret(valueType) ||
                    (resolution.isOptional(valueType) && resolution.isSecret(resolution.firstGeneric(valueType)))
            if (secretValue) {
                logger.error(
                    "The secret '$key' of the scenario on the function $qualifiedMethodName is already read from the running campaign, declare it as Secret",
                    argument
                )
            }
        }
        if (resolution.isSecret(type) && defaultValue.isNotEmpty()) {
            logger.error(
                "The secret '$key' of the scenario on the function $qualifiedMethodName cannot have a default value",
                argument
            )
        }
    }

    /**
     * Parameter of the scenario, as generated in the loader.
     */
    private data class ParameterDeclaration(
        val key: String,
        val type: String,
        val required: Boolean,
        val defaultValue: String?,
        val description: String?,
        val secret: Boolean
    ) {
        fun toCode(): CodeBlock = CodeBlock.of(
            "%T(%S, %S, %L, %S, %S, %L)", SCENARIO_PARAMETER, key, type, required, defaultValue, description, secret
        )
    }

    /**
     * Loader generated for a scenario.
     */
    data class GeneratedLoader(
        val file: FileSpec,
        val qualifiedClassName: String,
        val scenarioName: String,
        val description: String,
        val version: String
    )

    private companion object {

        const val SCENARIO_PARAMETER_ANNOTATION = "io.qalipsis.api.annotations.ScenarioParameter"

        val INJECTOR = ClassName("io.qalipsis.api.scenario", "Injector")

        val SCENARIO_LOADER = ClassName("io.qalipsis.api.scenario", "ScenarioLoader")

        val SCENARIO_PARAMETER = ClassName("io.qalipsis.api.scenario", "ScenarioParameter")

        val INSTANT = ClassName("java.time", "Instant")
    }
}
