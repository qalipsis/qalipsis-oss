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

import io.qalipsis.api.annotations.PluginComponent
import kotlin.reflect.KClass

/**
 * Aliases of the types that are always available.
 */
@PluginComponent
internal class TypeAliasProvider : AliasProvider<KClass<*>> {

    override val category = AliasCategory.TYPE

    override val aliases = mapOf<String, KClass<*>>(
        "string" to String::class,
        "int" to Int::class,
        "long" to Long::class,
        "double" to Double::class,
        "boolean" to Boolean::class,
        "bytes" to ByteArray::class,
        "map" to Map::class,
        "list" to List::class
    )
}
