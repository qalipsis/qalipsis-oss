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

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.validate
import com.squareup.kotlinpoet.ksp.writeTo
import io.qalipsis.api.processors.ServiceFiles

/**
 * Symbol processor registering the functions creating scenarios, in order to load them at startup.
 *
 * For each function annotated with [io.qalipsis.api.annotations.Scenario], it generates an implementation of
 * [io.qalipsis.api.scenario.ScenarioLoader], declared in the service file [ServiceFiles.SCENARIO_LOADERS]. The
 * arguments of the function, and of the constructor of its class, are injected from the Micronaut runtime.
 *
 * @author Eric Jessé
 */
internal class KspScenarioProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger
) : SymbolProcessor {

    private val processedNames = mutableSetOf<String>()

    private val loaders = mutableSetOf<String>()

    private val loadersSources = mutableSetOf<KSFile>()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        val (valid, deferred) = resolver.getSymbolsWithAnnotation(SCENARIO_ANNOTATION).partition { it.validate() }
        valid.filterIsInstance<KSFunctionDeclaration>().forEach { generate(resolver, it) }
        return deferred
    }

    private fun generate(resolver: Resolver, function: KSFunctionDeclaration) {
        val generator = KspScenarioLoaderGenerator(resolver, function, logger)
        val loader = generator.generate() ?: return
        if (!processedNames.add(loader.scenarioName)) {
            logger.error("The scenario with name ${loader.scenarioName} already exists in the source files", function)
        }
        val sources = listOfNotNull(function.containingFile).toTypedArray()
        loader.file.writeTo(codeGenerator, Dependencies(false, *sources))
        loaders += loader.qualifiedClassName
        loadersSources += sources
    }

    override fun finish() {
        if (loaders.isNotEmpty()) {
            // The service file aggregates all the scenarios: any change of a source reprocesses all of them.
            codeGenerator.createNewFileByPath(
                Dependencies(true, *loadersSources.toTypedArray()), ServiceFiles.SCENARIO_LOADERS, ""
            ).bufferedWriter(Charsets.UTF_8).use { it.write(ServiceFiles.content(loaders)) }
        }
    }

    companion object {

        const val SCENARIO_ANNOTATION = "io.qalipsis.api.annotations.Scenario"
    }
}

/**
 * Provider of [KspScenarioProcessor].
 */
class KspScenarioProcessorProvider : SymbolProcessorProvider {

    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        KspScenarioProcessor(environment.codeGenerator, environment.logger)
}
