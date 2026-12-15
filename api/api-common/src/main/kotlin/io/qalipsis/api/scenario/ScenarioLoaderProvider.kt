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

package io.qalipsis.api.scenario

/**
 * Source of scenarios, in addition to the ones declared with the annotation `@Scenario`.
 *
 * The implementations require a public constructor without argument. Their class names have to be listed, one per line,
 * in the resource files `META-INF/services/qalipsis/scenarioLoaderProviders`.
 *
 * The name of a scenario has to be unique across all the sources. The function `toString()` of the loaders describes
 * where the scenario comes from, when a name is used several times.
 *
 * @author Eric Jessé
 */
fun interface ScenarioLoaderProvider {

    /**
     * Creates the loaders of all the scenarios known by the provider. The method is called each time the scenarios
     * are loaded.
     *
     * @param injector access to the configuration, for example to read the paths of the scenario files to load
     */
    fun loaders(injector: Injector): Collection<ScenarioLoader>
}
