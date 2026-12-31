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

package io.qalipsis.api.messaging.deserializer

import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import kotlin.reflect.KClass

/**
 * Implementation of [MessageDeserializer] used to deserialize a JSON body to a desired type.
 *
 * The support of the Java time and optional types is built into Jackson; the Kotlin module is registered.
 *
 * @param targetClass desired class to deserialize the JSON body to.
 * @param mapperConfiguration configures the builder of the [JsonMapper] used in the deserialization with additional
 * properties or modules.
 */
class MessageJsonDeserializer<V : Any>(
    private val targetClass: KClass<V>,
    mapperConfiguration: (JsonMapper.Builder.() -> Unit)? = null
) : MessageDeserializer<V> {

    private val mapper = JsonMapper.builder()
        .addModule(KotlinModule.Builder().build())
        // Default of Jackson 2, kept for compatibility.
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .apply { mapperConfiguration?.invoke(this) }
        .build()

    /**
     * Deserializes the [body] using the jackson Json library to the specified class [V].
     */
    override fun deserialize(body: ByteArray): V = mapper.readValue(body, targetClass.java)
}
