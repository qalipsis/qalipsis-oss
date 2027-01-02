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

import com.squareup.javapoet.JavaFile
import io.qalipsis.api.annotations.Scenario
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import javax.annotation.processing.AbstractProcessor
import javax.annotation.processing.ProcessingEnvironment
import javax.annotation.processing.RoundEnvironment
import javax.annotation.processing.SupportedAnnotationTypes
import javax.lang.model.SourceVersion
import javax.lang.model.element.ElementKind.METHOD
import javax.lang.model.element.ExecutableElement
import javax.lang.model.element.TypeElement
import javax.tools.Diagnostic.Kind.ERROR
import javax.tools.StandardLocation


/**
 * Processor to register the methods creating scenario specifications, in order to load them at startup.
 * This processor creates implementations of [io.qalipsis.api.injector.Injector] containing the declaration
 * of the scenario and metadata.
 *
 * The loaders are declared in the service file [ServiceFiles.SCENARIO_LOADERS], written at the end of the processing.
 *
 * If the enclosing class or the method itself expects parameters, they are injected from the Micronaut runtime.
 *
 * @author Eric Jessé
 */
@SupportedAnnotationTypes(ScenarioAnnotationProcessor.ANNOTATION_CLASS_NAME)
internal class ScenarioAnnotationProcessor : AbstractProcessor() {

    companion object {

        const val ANNOTATION_CLASS_NAME = "io.qalipsis.api.annotations.Scenario"
    }

    private lateinit var typeUtils: TypeUtils

    private lateinit var injectionResolutionUtils: InjectionResolutionUtils

    private val loaders = mutableSetOf<String>()

    private val processedNames = mutableSetOf<String>()

    override fun getSupportedSourceVersion(): SourceVersion? {
        return SourceVersion.latestSupported()
    }

    override fun init(processingEnv: ProcessingEnvironment) {
        super.init(processingEnv)
        typeUtils = TypeUtils(processingEnv.elementUtils, processingEnv.typeUtils)
        injectionResolutionUtils = InjectionResolutionUtils(typeUtils)
    }

    override fun process(annotations: MutableSet<out TypeElement>?, roundEnv: RoundEnvironment): Boolean {

        if (roundEnv.processingOver()) {
            writeServiceFile()
            return false
        }
        val annotatedElements = roundEnv.getElementsAnnotatedWith(Scenario::class.java)
        if (annotatedElements.isEmpty()) return false

        val filer = processingEnv.filer

        annotatedElements
            .asSequence()
            .filter { it.kind == METHOD }
            .map { method ->
                ExecutableScenarioMethod(method as ExecutableElement)
            }
            .forEach { executableMethod ->
                val scenarioLoaderClassGenerator = ScenarioLoaderClassGenerator(
                    executableMethod,
                    processingEnv.messager,
                    typeUtils,
                    injectionResolutionUtils
                )
                val loaderSpec = scenarioLoaderClassGenerator.generateClassLoader()

                if (!processedNames.add(scenarioLoaderClassGenerator.scenarioName)) {
                    processingEnv.messager.printMessage(
                        ERROR,
                        "The scenario with name ${scenarioLoaderClassGenerator.scenarioName} already exists in the source files"
                    )
                }

                val javaFile = JavaFile.builder("io.qalipsis.api.scenariosloader", loaderSpec).build()
                val loader = filer.createSourceFile("${executableMethod.loaderFullClassName}")
                OutputStreamWriter(loader.openOutputStream(), StandardCharsets.UTF_8).use { writer ->
                    javaFile.writeTo(writer)
                    writer.flush()
                }

                loaders += executableMethod.loaderFullClassName
            }

        return true
    }

    private fun writeServiceFile() {
        if (loaders.isNotEmpty()) {
            processingEnv.filer.createResource(StandardLocation.CLASS_OUTPUT, "", ServiceFiles.SCENARIO_LOADERS)
                .openWriter().use { it.write(ServiceFiles.content(loaders)) }
        }
    }
}
