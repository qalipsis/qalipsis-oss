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

package io.qalipsis.api.scenario.descriptor

import kotlin.reflect.KClass

/**
 * Family of objects that a declarative scenario refers to by name, because they cannot be described.
 * A plugin declares its own categories when it needs objects of its driver, such as serializers.
 *
 * @property name description of the objects, for the error messages
 */
data class AliasCategory<T : Any>(val name: String, val type: KClass<T>) {

    companion object {

        /**
         * Types into which data can be deserialized.
         */
        val TYPE = AliasCategory("type", KClass::class)
    }
}

/**
 * Provides the objects of a category by their aliases. Several providers can contribute to the same category.
 *
 * The implementations are declared with the annotation [io.qalipsis.api.annotations.PluginComponent].
 */
interface AliasProvider<T : Any> {

    val category: AliasCategory<T>

    val aliases: Map<String, T>
}
