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

import io.micronaut.core.order.Ordered

/**
 * Sensitive value, such as a password or a token. Its text representation is always masked, so that it cannot be
 * written by mistake: the value has to be read explicitly from [value].
 */
class Secret(val value: String) {

    override fun toString() = MASK

    override fun equals(other: Any?) = other is Secret && value == other.value

    override fun hashCode() = value.hashCode()

    companion object {

        /**
         * Text displayed instead of the sensitive values.
         */
        const val MASK = "******"
    }
}

/**
 * Source of the secrets used in the declarative scenarios with `secret("db.password")`.
 *
 * The resolvers are tried by ascending [order], until one of them knows the secret.
 * The implementations are declared with the annotation [io.qalipsis.api.annotations.PluginComponent].
 */
interface SecretResolver : Ordered {

    /**
     * Returns the secret, or `null` when this source does not know it.
     *
     * @param key key of the secret, only made of letters, digits, dots, dashes and underscores
     */
    fun resolve(key: String): Secret?
}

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
     * Returns the secret, or `null` when no [SecretResolver] knows it.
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
