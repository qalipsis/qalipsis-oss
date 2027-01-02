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

import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation

/**
 * Returns the annotations of the symbol having the qualified name [qualifiedName].
 */
internal fun KSAnnotated.annotationsNamed(qualifiedName: String): Sequence<KSAnnotation> {
    val shortName = qualifiedName.substringAfterLast('.')
    return annotations.filter {
        it.shortName.asString() == shortName &&
                it.annotationType.resolve().declaration.qualifiedName?.asString() == qualifiedName
    }
}

/**
 * Returns the first annotation of the symbol having the qualified name [qualifiedName], if any.
 */
internal fun KSAnnotated.annotationNamed(qualifiedName: String): KSAnnotation? =
    annotationsNamed(qualifiedName).firstOrNull()

/**
 * Whether the symbol has an annotation with the qualified name [qualifiedName].
 */
internal fun KSAnnotated.hasAnnotation(qualifiedName: String) = annotationNamed(qualifiedName) != null

/**
 * Returns the value of the argument [name] of the annotation, or its default value when not set.
 */
internal fun KSAnnotation.argument(name: String): Any? =
    (arguments.firstOrNull { it.name?.asString() == name } ?: defaultArguments.firstOrNull { it.name?.asString() == name })
        ?.value

/**
 * Returns the value of the argument [name] of the annotation as a text, or an empty text when not set.
 */
internal fun KSAnnotation.stringArgument(name: String): String = argument(name)?.toString().orEmpty()
