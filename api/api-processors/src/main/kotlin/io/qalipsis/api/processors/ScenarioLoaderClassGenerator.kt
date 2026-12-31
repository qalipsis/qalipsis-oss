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

import com.squareup.javapoet.ClassName
import com.squareup.javapoet.CodeBlock
import com.squareup.javapoet.MethodSpec
import com.squareup.javapoet.ParameterSpec
import com.squareup.javapoet.ParameterizedTypeName
import com.squareup.javapoet.TypeSpec
import io.qalipsis.api.annotations.Scenario
import io.qalipsis.api.annotations.ScenarioParameter
import jakarta.inject.Named
import java.time.Instant
import javax.annotation.processing.Messager
import javax.lang.model.element.ElementKind
import javax.lang.model.element.ExecutableElement
import javax.lang.model.element.Modifier.PUBLIC
import javax.lang.model.element.Modifier.STATIC
import javax.lang.model.element.TypeElement
import javax.lang.model.element.VariableElement
import javax.lang.model.type.DeclaredType
import javax.lang.model.type.TypeMirror
import javax.tools.Diagnostic.Kind.ERROR
import jakarta.validation.constraints.NotNull

/**
 * Facility class to generate a [TypeSpec] representing a class with the scenario metadata and supplier.
 *
 * @author Eric Jessé
 */
internal class ScenarioLoaderClassGenerator(
    private val executableMethod: ExecutableScenarioMethod,
    private val messager: Messager,
    private val typeUtils: TypeUtils,
    private val injectionResolutionUtils: InjectionResolutionUtils
) {

    lateinit var scenarioName: String

    lateinit var scenarioDescription: String

    lateinit var scenarioVersion: String

    /**
     * Generates the actual [TypeSpec] used to describe the scenario and load it.
     *
     * @param executableMethod [ExecutableScenarioMethod] describing the function annotated with [Scenario].
     */
    fun generateClassLoader(): TypeSpec {
        val scenarioLoadingStatement =
            buildScenarioLoadingStatement(executableMethod)

        val scenarioLoaderSupplier = MethodSpec.methodBuilder("load")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addParameter(ParameterSpec.builder(INJECTOR_TYPE, "injector").build())
            .addStatement(scenarioLoadingStatement)
            .build()

        val annotation = executableMethod.scenarioMethod.getAnnotation(Scenario::class.java)
        val qualifiedMethodName =
            "${executableMethod.loaderFullClassName}.${executableMethod.scenarioMethod.simpleName}"
        return TypeSpec.classBuilder(executableMethod.loaderClassName)
            .addSuperinterface(SCENARIO_LOADER_TYPE)
            .addModifiers(PUBLIC)
            .overrideMetadataFunctions(annotation, qualifiedMethodName)
            .addMethod(scenarioLoaderSupplier)
            .build()
    }

    /**
     * Generates the statement to execute the function annotated with [Scenario], depending on how
     * it is enclosed (class, Kotlin object or file).
     */
    private fun buildScenarioLoadingStatement(executableMethod: ExecutableScenarioMethod): String {
        return when {
            STATIC in executableMethod.scenarioMethod.modifiers -> {
                """
${executableMethod.scenarioClass.qualifiedName}
    .${executableMethod.scenarioMethod.simpleName}(${addParameters(executableMethod.scenarioMethod)})
                                    """.trimIndent()
            }

            typeUtils.isAKotlinObject(executableMethod.scenarioClass) -> {
                // Kotlin objects.
                """
${executableMethod.scenarioClass.qualifiedName}.INSTANCE
    .${executableMethod.scenarioMethod.simpleName}(${addParameters(executableMethod.scenarioMethod)})
                                    """.trimIndent()
            }

            else -> {
                // Normal class.
                """
new ${executableMethod.scenarioClass.qualifiedName}(${addConstructorParameters(executableMethod.scenarioClass)})
    .${executableMethod.scenarioMethod.simpleName}(${addParameters(executableMethod.scenarioMethod)})
                                    """.trimIndent()
            }
        }
    }

    /**
     * Extracts the parameters for the constructor and generates the injection of related bean.
     */
    private fun addConstructorParameters(type: TypeElement): String = constructorOf(type)?.let(::addParameters) ?: ""

    private fun constructorOf(type: TypeElement) =
        type.enclosedElements.firstOrNull { it.kind == ElementKind.CONSTRUCTOR } as ExecutableElement?

    /**
     * Extracts the parameters for a method and generates the injection of related bean.
     */
    private fun addParameters(method: ExecutableElement): String {
        return method.parameters.joinToString(",\n\t\t", prefix = "\n\t\t", postfix = "\n") { param ->
            val parameterAnnotations = param.getAnnotationsByType(ScenarioParameter::class.java)
            val namedAnnotations = param.getAnnotationsByType(Named::class.java)
            val paramType = param.asType()
            when {
                parameterAnnotations.isNotEmpty() -> {
                    injectionResolutionUtils.buildParameterResolution(parameterAnnotations.first(), paramType)
                }

                namedAnnotations.isNotEmpty() -> {
                    injectionResolutionUtils.buildNamedQualifierResolution(namedAnnotations.first(), paramType)
                }

                else -> injectionResolutionUtils.buildUnqualifiedResolution(paramType)
            }
        }
    }

    /**
     * Creates all the functions to provide metadata of the scenario.
     */
    private fun TypeSpec.Builder.overrideMetadataFunctions(
        scenario: Scenario,
        qualifiedMethodName: String
    ): TypeSpec.Builder {
        scenarioName = scenario.name.trim()
        if (scenarioName.isBlank()) {
            messager.printMessage(
                ERROR,
                "The scenario name on the function $qualifiedMethodName is empty"
            )
        }
        if (!scenarioName.matches(SCENARIO_NAME_VALIDATION_REGEX)) {
            messager.printMessage(
                ERROR,
                "The scenario name '$scenarioName' on the function $qualifiedMethodName is not a valid kebab-case string"
            )
        }
        val description = scenario.description.trim().takeIf(String::isNotBlank)
        scenarioDescription = description ?: ""
        scenarioVersion =
            scenario.version.takeIf(String::isNotBlank) ?: createVersion()

        return this.overrideNameProvider(scenarioName)
            .overrideDescriptionProvider(description)
            .overrideVersionProvider(scenarioVersion)
            .overrideBuildAtProvider()
            .overrideParametersProvider(declaredParameters(), qualifiedMethodName)
    }

    /**
     * Lists the arguments annotated with [ScenarioParameter], of the constructor of the class when it is instantiated
     * and of the function.
     */
    private fun declaredParameters(): List<VariableElement> {
        val method = executableMethod.scenarioMethod
        val scenarioClass = executableMethod.scenarioClass
        val constructorParameters = if (STATIC in method.modifiers || typeUtils.isAKotlinObject(scenarioClass)) {
            emptyList()
        } else {
            constructorOf(scenarioClass)?.parameters.orEmpty()
        }
        return (constructorParameters + method.parameters).filter { it.getAnnotation(ScenarioParameter::class.java) != null }
    }

    /**
     * Generates the list of the parameters declared with [ScenarioParameter], refusing blank keys, the keys declared
     * differently by several arguments and the secrets that are optional or have a default value. The function is
     * always generated, since the Java classes do not see the default of Kotlin.
     */
    private fun TypeSpec.Builder.overrideParametersProvider(
        arguments: List<VariableElement>,
        qualifiedMethodName: String
    ): TypeSpec.Builder {
        val declarations = arguments.map { argument ->
            val annotation = argument.getAnnotation(ScenarioParameter::class.java)
            val type = argument.asType()
            verifyParameter(annotation, type, qualifiedMethodName)
            val isSecret = injectionResolutionUtils.isSecret(type)
            val valueType = injectionResolutionUtils.valueType(type)
            ParameterDeclaration(
                key = annotation.key.trim(),
                type = injectionResolutionUtils.parameterType(type),
                required = isSecret || (annotation.defaultValue.isEmpty() && !typeUtils.isOptionalWithGeneric(valueType)),
                defaultValue = annotation.defaultValue.ifEmpty { null }?.takeUnless { isSecret },
                description = annotation.description.trim().ifEmpty { null },
                secret = isSecret
            )
        }
        val parameters = declarations.groupBy { it.key }.map { (key, sameKey) ->
            if (sameKey.distinctBy { it.copy(description = null) }.size > 1) {
                messager.printMessage(
                    ERROR, "The parameter '$key' is declared differently by several arguments of the scenario on the function $qualifiedMethodName"
                )
            }
            sameKey.first().copy(description = sameKey.firstNotNullOfOrNull { it.description }).toCode()
        }
        val method = MethodSpec.methodBuilder("getParameters")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addStatement(
                "return \$T.asList(${parameters.joinToString(", ") { "\$L" }})",
                ClassName.get(java.util.Arrays::class.java),
                *parameters.toTypedArray()
            )
            .returns(ParameterizedTypeName.get(ClassName.get(List::class.java), SCENARIO_PARAMETER_TYPE))
            .build()
        return this.addMethod(method)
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
            "new \$T(\$S, \$S, \$L, \$S, \$S, \$L)",
            SCENARIO_PARAMETER_TYPE, key, type, required, defaultValue, description, secret
        )
    }

    private fun verifyParameter(parameter: ScenarioParameter, type: TypeMirror, qualifiedMethodName: String) {
        val key = parameter.key.trim()
        if (key.isBlank()) {
            messager.printMessage(ERROR, "A parameter of the scenario on the function $qualifiedMethodName has no key")
        }
        val optionalSecret = typeUtils.isOptionalWithGeneric(type) &&
                injectionResolutionUtils.isSecret(typeUtils.getTypeOfFirstGeneric(type as DeclaredType))
        if (optionalSecret) {
            messager.printMessage(
                ERROR, "The secret '$key' of the scenario on the function $qualifiedMethodName cannot be optional"
            )
        }
        if (injectionResolutionUtils.isCampaignValue(type)) {
            val valueType = injectionResolutionUtils.valueType(type)
            val secretValue = injectionResolutionUtils.isSecret(valueType) || (typeUtils.isOptionalWithGeneric(valueType) &&
                    injectionResolutionUtils.isSecret(typeUtils.getTypeOfFirstGeneric(valueType as DeclaredType)))
            if (secretValue) {
                messager.printMessage(
                    ERROR, "The secret '$key' of the scenario on the function $qualifiedMethodName is already read from the running campaign, declare it as Secret"
                )
            }
        }
        if (injectionResolutionUtils.isSecret(type) && parameter.defaultValue.isNotEmpty()) {
            messager.printMessage(
                ERROR, "The secret '$key' of the scenario on the function $qualifiedMethodName cannot have a default value"
            )
        }
    }

    private fun createVersion() = "0.${(System.currentTimeMillis() / 1000) - QALIPSIS_EPOCH}"

    private fun TypeSpec.Builder.overrideNameProvider(scenarioName: String): TypeSpec.Builder {
        val method = MethodSpec.methodBuilder("getName")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addStatement("""return "$scenarioName"""")
            .returns(ClassName.get(String::class.java))
            .build()
        return this.addMethod(method)
    }

    private fun TypeSpec.Builder.overrideDescriptionProvider(description: String?): TypeSpec.Builder {
        val actualDescription = description?.let { """"$it"""" } ?: "null"
        val method = MethodSpec.methodBuilder("getDescription")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addStatement("""return $actualDescription""")
            .returns(ClassName.get(String::class.java))
            .build()
        return this.addMethod(method)
    }

    private fun TypeSpec.Builder.overrideVersionProvider(version: String): TypeSpec.Builder {
        val method = MethodSpec.methodBuilder("getVersion")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addStatement("""return "$version"""")
            .returns(ClassName.get(String::class.java))
            .build()
        return this.addMethod(method)
    }

    private fun TypeSpec.Builder.overrideBuildAtProvider(): TypeSpec.Builder {
        val buildTime = Instant.now()
        val method = MethodSpec.methodBuilder("getBuiltAt")
            .addAnnotation(Override::class.java)
            .addAnnotation(NotNull::class.java)
            .addModifiers(PUBLIC)
            .addStatement("""return Instant.parse("$buildTime")""")
            .returns(ClassName.get(Instant::class.java))
            .build()
        return this.addMethod(method)
    }

    private companion object {

        /**
         * EPOCH for QALIPSIS, to create new version.
         */
        const val QALIPSIS_EPOCH = 1704067200

        /**
         * Validation rule for kebab-case scenario names.
         */
        val SCENARIO_NAME_VALIDATION_REGEX = Regex("^[-a-z0-9-]+$")

        /**
         * Supertype of injector for properties and dependencies.
         */
        val INJECTOR_TYPE = ClassName.bestGuess("io.qalipsis.api.scenario.Injector")

        /**
         * Supertype of class to load a scenario.
         */
        val SCENARIO_LOADER_TYPE = ClassName.bestGuess("io.qalipsis.api.scenario.ScenarioLoader")

        val SCENARIO_PARAMETER_TYPE: ClassName = ClassName.bestGuess("io.qalipsis.api.scenario.ScenarioParameter")
    }
}