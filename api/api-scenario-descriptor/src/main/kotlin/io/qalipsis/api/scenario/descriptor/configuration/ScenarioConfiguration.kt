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

package io.qalipsis.api.scenario.descriptor.configuration

import io.qalipsis.api.scenario.Secret

/**
 * Values that a declarative scenario reads from its environment. They are fixed when the scenario is loaded.
 *
 * The functions throw an [IllegalArgumentException] when the value exists but cannot be used, for example a text
 * for a property declared as an integer.
 */
interface ScenarioConfiguration {

    /**
     * Returns the value of the configuration property, or `null` when it is not set.
     *
     * The value is a [String], unless the scenario declares another type for the property.
     */
    fun property(key: String): Any?

    /**
     * Returns the secret, or `null` when it is unknown.
     */
    fun secret(key: String): Secret?

    /**
     * Returns the value of the environment variable, or `null` when it is not set.
     */
    fun environmentVariable(name: String): String?

    companion object {

        /**
         * Configuration without any value.
         */
        val EMPTY: ScenarioConfiguration = object : ScenarioConfiguration {
            override fun property(key: String): Any? = null
            override fun secret(key: String): Secret? = null
            override fun environmentVariable(name: String): String? = null
        }
    }
}
