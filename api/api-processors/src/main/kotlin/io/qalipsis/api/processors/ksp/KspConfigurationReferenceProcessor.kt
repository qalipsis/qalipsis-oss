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

import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyAccessor
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance
import io.qalipsis.api.processors.configuration.ConfigurationProperty
import io.qalipsis.api.processors.configuration.ConfigurationReferenceAnnotationProcessor
import io.qalipsis.api.processors.configuration.ConfigurationReferenceAnnotationProcessor.Companion.CONFIGURATION_PROPERTIES
import io.qalipsis.api.processors.configuration.ConfigurationReferenceAnnotationProcessor.Companion.EACH_PROPERTY
import io.qalipsis.api.processors.configuration.ConfigurationReferenceAnnotationProcessor.Companion.PROPERTY
import io.qalipsis.api.processors.configuration.ConfigurationReferenceAnnotationProcessor.Companion.VALUE
import io.qalipsis.api.processors.configuration.ConfigurationReferenceSupport

/**
 * Symbol processor extracting the configuration properties from the Micronaut annotations
 * (`@ConfigurationProperties`, `@EachProperty`, `@Property` and `@Value`) and generating their reference as an
 * AsciiDoc table.
 *
 * Disabled when the option [ConfigurationReferenceAnnotationProcessor.OPTION_OUTPUT_DIR] is not provided.
 *
 * @author Eric Jessé
 */
internal class KspConfigurationReferenceProcessor(
    private val outputDir: String,
    private val resourcesDir: String,
    private val logger: KSPLogger
) : SymbolProcessor {

    private val allProperties = mutableMapOf<String, ConfigurationProperty>()

    private var processed = false

    /**
     * Visits all the files of the module once: in incremental mode, [Resolver.getSymbolsWithAnnotation] only returns
     * the symbols of the modified files, while the reference documents all of them.
     */
    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (!processed) {
            processed = true
            resolver.getAllFiles().flatMap { it.declarations }.forEach(::visit)
        }
        return emptyList()
    }

    private fun visit(declaration: KSDeclaration) {
        extractAnnotatedProperty(declaration)
        when (declaration) {
            is KSClassDeclaration -> visitClass(declaration)
            is KSFunctionDeclaration -> declaration.parameters.forEach(::extractAnnotatedProperty)
            is KSPropertyDeclaration -> listOfNotNull(declaration.getter, declaration.setter)
                .forEach(::extractAnnotatedProperty)
            else -> Unit
        }
    }

    private fun visitClass(declaration: KSClassDeclaration) {
        when {
            declaration.hasAnnotation(CONFIGURATION_PROPERTIES) ->
                extractProperties(declaration, buildPrefixChain(declaration, wildcard = false))
            declaration.hasAnnotation(EACH_PROPERTY) ->
                extractProperties(declaration, buildPrefixChain(declaration, wildcard = true))
        }
        declaration.declarations.forEach(::visit)
    }

    private fun extractAnnotatedProperty(annotated: KSAnnotated) {
        extractPropertyAnnotation(annotated)
        extractValueAnnotation(annotated)
    }

    override fun finish() {
        if (allProperties.isEmpty()) return
        val generated = ConfigurationReferenceSupport.write(allProperties.values, outputDir, resourcesDir)
        if (generated > 0) {
            logger.info("Generated configuration reference with $generated properties in $outputDir")
        }
        allProperties.clear()
    }

    /**
     * Builds the full prefix chain by walking the enclosing classes annotated with `@ConfigurationProperties` or
     * `@EachProperty`.
     */
    private fun buildPrefixChain(declaration: KSClassDeclaration, wildcard: Boolean): String {
        val segments = mutableListOf<String>()
        prefixOf(declaration).takeIf(String::isNotEmpty)?.let {
            segments += it
            if (wildcard) segments += "*"
        }
        var enclosing = declaration.parentDeclaration as? KSClassDeclaration
        while (enclosing != null) {
            prefixOf(enclosing).takeIf(String::isNotEmpty)?.let {
                if (enclosing.hasAnnotation(EACH_PROPERTY)) segments.add(0, "*")
                segments.add(0, it)
            }
            enclosing = enclosing.parentDeclaration as? KSClassDeclaration
        }
        return segments.joinToString(".")
    }

    private fun prefixOf(declaration: KSClassDeclaration): String =
        (declaration.annotationNamed(CONFIGURATION_PROPERTIES) ?: declaration.annotationNamed(EACH_PROPERTY))
            ?.stringArgument("value").orEmpty()

    /**
     * Extracts the properties of a class annotated with `@ConfigurationProperties` or `@EachProperty`, skipping the
     * constants and the nested configuration classes.
     */
    private fun extractProperties(declaration: KSClassDeclaration, prefix: String) {
        declaration.getDeclaredProperties()
            .filterNot { Modifier.CONST in it.modifiers || Modifier.JAVA_STATIC in it.modifiers }
            .filterNot { isConfigurationClass(it.type.resolve()) }
            .forEach { property ->
                val kebabName = ConfigurationReferenceAnnotationProcessor.toKebabCase(property.simpleName.asString())
                val path = if (prefix.isEmpty()) kebabName else "$prefix.$kebabName"
                allProperties.putIfAbsent(
                    path,
                    ConfigurationProperty(
                        path = path,
                        type = typeName(property.type.resolve()),
                        defaultValue = bindableDefault(property),
                        description = ConfigurationReferenceSupport.cleanDocComment(property.docString)
                    )
                )
            }
    }

    private fun isConfigurationClass(type: KSType): Boolean {
        val declaration = type.declaration as? KSClassDeclaration ?: return false
        return declaration.classKind == ClassKind.CLASS &&
                (declaration.hasAnnotation(CONFIGURATION_PROPERTIES) || declaration.hasAnnotation(EACH_PROPERTY))
    }

    private fun bindableDefault(property: KSPropertyDeclaration): String? =
        (property.annotationNamed(BINDABLE) ?: property.getter?.annotationNamed(BINDABLE))
            ?.stringArgument("defaultValue")?.ifEmpty { null }

    /**
     * Extracts the property named by an `@Property` annotation.
     */
    private fun extractPropertyAnnotation(annotated: KSAnnotated) {
        val annotation = annotated.annotationNamed(PROPERTY) ?: return
        val name = annotation.stringArgument("name").ifEmpty { null } ?: return
        addAnnotatedProperty(annotated, name, annotation.stringArgument("defaultValue").ifEmpty { null })
    }

    /**
     * Extracts the property of an `@Value` annotation, parsing its expression `${path:default}`.
     */
    private fun extractValueAnnotation(annotated: KSAnnotated) {
        val expression = annotated.annotationNamed(VALUE)?.stringArgument("value") ?: return
        val (path, defaultValue) = ConfigurationReferenceSupport.parseValueExpression(expression)
        path?.let { addAnnotatedProperty(annotated, it, defaultValue) }
    }

    private fun addAnnotatedProperty(annotated: KSAnnotated, path: String, defaultValue: String?) {
        val type = when (annotated) {
            is KSValueParameter -> annotated.type.resolve()
            is KSPropertyDeclaration -> annotated.type.resolve()
            is KSPropertyAccessor -> annotated.receiver.type.resolve()
            else -> null
        }
        allProperties.putIfAbsent(
            path,
            ConfigurationProperty(
                path = path,
                type = type?.let(::typeName).orEmpty(),
                defaultValue = defaultValue,
                description = ConfigurationReferenceSupport.cleanDocComment((annotated as? KSDeclaration)?.docString)
            )
        )
    }

    /**
     * Renders the type as in Java, as the processor of KAPT does: primitive types for the non-nullable Kotlin numbers
     * and booleans, simple names and generic arguments.
     */
    private fun typeName(type: KSType, boxed: Boolean = false): String {
        val expanded = type.expanded()
        val qualifiedName = expanded.declaration.qualifiedName?.asString().orEmpty()
        val simpleName = expanded.declaration.simpleName.asString()
        val primitive = PRIMITIVES[qualifiedName]
        return when {
            primitive != null && !boxed && !expanded.isMarkedNullable -> primitive.first
            primitive != null -> primitive.second
            expanded.arguments.isEmpty() -> simpleName
            else -> expanded.arguments.joinToString(",", prefix = "$simpleName<", postfix = ">") { argument ->
                val argumentType = argument.type?.resolve()
                when {
                    argument.variance == Variance.STAR || argumentType == null -> "?"
                    else -> typeName(argumentType, boxed = true)
                }
            }
        }
    }

    private companion object {

        const val BINDABLE = "io.micronaut.core.bind.annotation.Bindable"

        /**
         * Java names of the Kotlin primitive types, as primitive and boxed types.
         */
        val PRIMITIVES = mapOf(
            "kotlin.Int" to ("int" to "Integer"),
            "kotlin.Long" to ("long" to "Long"),
            "kotlin.Short" to ("short" to "Short"),
            "kotlin.Byte" to ("byte" to "Byte"),
            "kotlin.Double" to ("double" to "Double"),
            "kotlin.Float" to ("float" to "Float"),
            "kotlin.Boolean" to ("boolean" to "Boolean"),
            "kotlin.Char" to ("char" to "Character"),
        )
    }
}

/**
 * Provider of [KspConfigurationReferenceProcessor], which does nothing unless the option
 * [ConfigurationReferenceAnnotationProcessor.OPTION_OUTPUT_DIR] is provided.
 */
class KspConfigurationReferenceProcessorProvider : SymbolProcessorProvider {

    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor {
        val outputDir = environment.options[ConfigurationReferenceAnnotationProcessor.OPTION_OUTPUT_DIR]
        return if (outputDir.isNullOrBlank()) {
            NoOpProcessor
        } else {
            KspConfigurationReferenceProcessor(
                outputDir,
                environment.options[ConfigurationReferenceAnnotationProcessor.OPTION_RESOURCES_DIR].orEmpty(),
                environment.logger
            )
        }
    }

    private object NoOpProcessor : SymbolProcessor {
        override fun process(resolver: Resolver): List<KSAnnotated> = emptyList()
    }
}
