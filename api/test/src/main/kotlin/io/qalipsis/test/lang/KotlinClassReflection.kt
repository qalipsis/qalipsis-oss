/*
 * QALIPSIS
 * Copyright (C) 2026 AERIS IT Solutions GmbH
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

package io.qalipsis.test.lang

import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.reflect.full.callSuspend
import kotlin.reflect.full.declaredFunctions
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.jvm.isAccessible

/*
 * Catadioptre reads the members of the runtime class of an instance, which Kotlin reflection cannot do on the AOP
 * proxies that Micronaut generates in Java. The functions below only search the members in the Kotlin classes
 * of the hierarchy, and work on proxied beans as well as on plain instances.
 */

private val Any.kotlinClasses: Sequence<KClass<*>>
    get() = generateSequence<Class<*>>(javaClass) { it.superclass }
        .filter { it.isAnnotationPresent(Metadata::class.java) }
        .map { it.kotlin }

private fun KFunction<*>.accepts(args: Array<out Any?>) =
    parameters.size == args.size + 1 && parameters.drop(1).zip(args).all { (parameter, arg) ->
        arg == null || (parameter.type.classifier as? KClass<*>)?.isInstance(arg) != false
    }

private fun Any.findProperty(name: String): KProperty1<Any, *> {
    @Suppress("UNCHECKED_CAST")
    val property = kotlinClasses.flatMap { it.declaredMemberProperties }.first { it.name == name } as KProperty1<Any, *>
    property.isAccessible = true
    return property
}

/**
 * Calls the suspend function [name] of this instance that accepts [args], whatever its visibility.
 */
@Suppress("UNCHECKED_CAST")
suspend fun <T> Any.coInvokeOnKotlinClass(name: String, vararg args: Any?): T {
    val function = kotlinClasses.flatMap { it.declaredFunctions }.first { it.name == name && it.accepts(args) }
    function.isAccessible = true
    return function.callSuspend(this, *args) as T
}

/**
 * Returns the value of the property [name] of this instance, whatever its visibility.
 */
@Suppress("UNCHECKED_CAST")
fun <T> Any.getPropertyOnKotlinClass(name: String): T = findProperty(name).get(this) as T

/**
 * Sets [value] to the mutable property [name] of this instance, whatever its visibility.
 */
fun Any.setPropertyOnKotlinClass(name: String, value: Any?) {
    @Suppress("UNCHECKED_CAST")
    (findProperty(name) as KMutableProperty1<Any, Any?>).set(this, value)
}
