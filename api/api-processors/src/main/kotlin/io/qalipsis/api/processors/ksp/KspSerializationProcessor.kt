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
import com.google.devtools.ksp.getKotlinClassByName
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.validate
import com.squareup.kotlinpoet.ARRAY
import com.squareup.kotlinpoet.BYTE_ARRAY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.writeTo
import io.qalipsis.api.processors.ServiceFiles
import kotlin.reflect.KClass

/**
 * Symbol processor generating the serialization wrappers of the classes annotated with
 * [kotlinx.serialization.Serializable], and of the types listed by [io.qalipsis.api.serialization.Serializable].
 *
 * The wrappers are declared in the service file [ServiceFiles.SERIALIZATION_WRAPPERS].
 *
 * @author Eric Jessé
 */
internal class KspSerializationProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger
) : SymbolProcessor {

    private val generatedWrappers = mutableSetOf<String>()

    private val wrappersSources = mutableSetOf<KSFile>()

    /**
     * Format used for [Format.AUTO]: Protobuf when it is in the classpath of the compiled sources, JSON otherwise.
     */
    private var autoFormat = Format.JSON

    @OptIn(KspExperimental::class)
    override fun process(resolver: Resolver): List<KSAnnotated> {
        autoFormat = if (resolver.getKotlinClassByName(PROTOBUF.canonicalName) != null) Format.PROTOBUF else Format.JSON
        val deferred = mutableListOf<KSAnnotated>()
        resolver.getSymbolsWithAnnotation(KOTLINX_SERIALIZABLE)
            .filterIsInstance<KSClassDeclaration>()
            .filter { it.classKind == ClassKind.CLASS || it.classKind == ClassKind.OBJECT || it.classKind == ClassKind.ENUM_CLASS }
            .forEach { declaration ->
                if (declaration.validate()) {
                    val format = declaration.annotationNamed(QALIPSIS_SERIALIZABLE)?.let(::formatOf) ?: Format.AUTO
                    createWrapper(declaration, format, declaration.containingFile)
                } else {
                    deferred += declaration
                }
            }

        resolver.getSymbolsWithAnnotation(QALIPSIS_SERIALIZABLE).forEach { annotated ->
            if (annotated.validate()) {
                val annotation = annotated.annotationNamed(QALIPSIS_SERIALIZABLE) ?: return@forEach
                @Suppress("UNCHECKED_CAST")
                (annotation.argument("types") as? List<KSType>).orEmpty()
                    .mapNotNull { it.declaration as? KSClassDeclaration }
                    .filter { declaration -> isSerializable(declaration) }
                    .forEach { createWrapper(it, formatOf(annotation), (annotated as? KSDeclaration)?.containingFile) }
            } else {
                deferred += annotated
            }
        }
        return deferred
    }

    private fun isSerializable(declaration: KSClassDeclaration): Boolean {
        val serializable = declaration.qualifiedName?.asString() in STRING_TYPES ||
                declaration.hasAnnotation(KOTLINX_SERIALIZABLE)
        if (!serializable) {
            logger.warn(
                "Cannot generate the SerialFormatWrapper for the class ${declaration.qualifiedName?.asString()}, because it does not have the @kotlinx.serialization.Serializable annotation",
                declaration
            )
        }
        return serializable
    }

    private fun formatOf(annotation: com.google.devtools.ksp.symbol.KSAnnotation): Format {
        val value = annotation.argument("format")
        val name = (value as? KSType)?.declaration?.simpleName?.asString()
            ?: (value as? KSClassDeclaration)?.simpleName?.asString()
            ?: value?.toString()?.substringAfterLast('.')
        return Format.entries.firstOrNull { it.name == name } ?: Format.AUTO
    }

    private fun createWrapper(declaration: KSClassDeclaration, format: Format, source: KSFile?) {
        val qualifiedName = declaration.qualifiedName?.asString() ?: return
        if (declaration.typeParameters.isNotEmpty()) {
            logger.warn(
                "Cannot generate the serialization wrapper for the class $qualifiedName, because it uses generics", declaration
            )
            return
        }
        val selectedFormat = if (format == Format.AUTO) autoFormat else format
        val packageName = declaration.packageName.asString()
        val wrapperName = "${declaration.simpleName.asString()}SerializationWrapper"
        val wrapperQualifiedName = if (packageName.isEmpty()) wrapperName else "$packageName.$wrapperName"
        if (!generatedWrappers.add(wrapperQualifiedName)) return

        logger.info("Generating the serialization wrapper for the class $qualifiedName using the format $selectedFormat")
        val dependencies = Dependencies(false, *listOfNotNull(source, declaration.containingFile).distinct().toTypedArray())
        wrapperFile(packageName, wrapperName, declaration.toClassName(), selectedFormat).writeTo(codeGenerator, dependencies)
        wrappersSources += dependencies.originatingFiles
    }

    override fun finish() {
        if (generatedWrappers.isNotEmpty()) {
            // The service file aggregates all the wrappers: any change of a source reprocesses all of them.
            codeGenerator.createNewFileByPath(
                Dependencies(true, *wrappersSources.toTypedArray()), ServiceFiles.SERIALIZATION_WRAPPERS, ""
            ).bufferedWriter(Charsets.UTF_8).use { it.write(ServiceFiles.content(generatedWrappers)) }
        }
    }

    private fun wrapperFile(packageName: String, wrapperName: String, entity: ClassName, format: Format): FileSpec {
        val (wrapperInterface, formatProperty, formatType) = when (format) {
            Format.PROTOBUF -> Triple(PROTOBUF_WRAPPER, "protobuf", PROTOBUF)
            else -> Triple(JSON_WRAPPER, "json", JSON)
        }
        // The default format gives the wrapper the constructor without argument required by the ServiceLoader.
        val defaultFormat = when (format) {
            Format.PROTOBUF -> CodeBlock.of("%T.protobuf", PROTOBUF_SERIALIZERS)
            else -> CodeBlock.of("%T.json", JSON_SERIALIZERS)
        }
        val (serialization, deserialization) = when (format) {
            Format.PROTOBUF -> "return protobuf.encodeToByteArray(entity)" to "return protobuf.decodeFromByteArray(source)"
            else -> "return json.encodeToString(entity).encodeToByteArray()" to "return json.decodeFromString(source.decodeToString())"
        }
        val wrapper = TypeSpec.classBuilder(wrapperName)
            .addAnnotation(EXPERIMENTAL_SERIALIZATION_API)
            .addSuperinterface(wrapperInterface.parameterizedBy(entity))
            .primaryConstructor(
                FunSpec.constructorBuilder()
                    .addParameter(ParameterSpec.builder(formatProperty, formatType).defaultValue(defaultFormat).build())
                    .build()
            )
            .addProperty(PropertySpec.builder(formatProperty, formatType).initializer(formatProperty).build())
            .addFunction(
                FunSpec.builder("serialize").addModifiers(KModifier.OVERRIDE)
                    .addParameter("entity", entity).returns(BYTE_ARRAY).addStatement(serialization).build()
            )
            .addFunction(
                FunSpec.builder("deserialize").addModifiers(KModifier.OVERRIDE)
                    .addParameter("source", BYTE_ARRAY).returns(entity).addStatement(deserialization).build()
            )
            .addProperty(
                PropertySpec.builder("types", ARRAY.parameterizedBy(KClass::class.asClassName().parameterizedBy(STAR)), KModifier.OVERRIDE)
                    .initializer(CodeBlock.of("arrayOf(%T::class)", entity))
                    .build()
            )
            .build()
        return FileSpec.builder(packageName, wrapperName)
            .apply {
                if (format == Format.PROTOBUF) {
                    addImport("kotlinx.serialization", "decodeFromByteArray", "encodeToByteArray")
                } else {
                    addImport("kotlinx.serialization", "encodeToString", "decodeFromString")
                }
            }
            .addType(wrapper)
            .build()
    }

    private fun KClass<*>.asClassName() = ClassName(java.`package`.name, java.simpleName)

    /**
     * Formats of serialization, mirroring [io.qalipsis.api.serialization.Serializable.Format].
     */
    private enum class Format { AUTO, JSON, PROTOBUF }

    private companion object {

        const val QALIPSIS_SERIALIZABLE = "io.qalipsis.api.serialization.Serializable"

        const val KOTLINX_SERIALIZABLE = "kotlinx.serialization.Serializable"


        val STRING_TYPES = setOf("kotlin.String", "java.lang.String")

        val JSON_WRAPPER = ClassName("io.qalipsis.api.serialization", "JsonSerialFormatWrapper")

        val PROTOBUF_WRAPPER = ClassName("io.qalipsis.api.serialization", "ProtobufSerialFormatWrapper")

        val JSON = ClassName("kotlinx.serialization.json", "Json")

        val JSON_SERIALIZERS = ClassName("io.qalipsis.api.serialization", "JsonSerializers")

        val PROTOBUF_SERIALIZERS = ClassName("io.qalipsis.api.serialization", "ProtobufSerializers")

        val PROTOBUF = ClassName("kotlinx.serialization.protobuf", "ProtoBuf")

        val EXPERIMENTAL_SERIALIZATION_API = ClassName("kotlinx.serialization", "ExperimentalSerializationApi")
    }
}

/**
 * Provider of [KspSerializationProcessor].
 */
class KspSerializationProcessorProvider : SymbolProcessorProvider {

    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        KspSerializationProcessor(environment.codeGenerator, environment.logger)
}
