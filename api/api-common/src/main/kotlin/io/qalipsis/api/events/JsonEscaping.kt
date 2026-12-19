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

package io.qalipsis.api.events

import org.apache.commons.text.StringEscapeUtils

/**
 * Escapes the string for a JSON string literal, exactly as [StringEscapeUtils.escapeJson] does.
 *
 * Most strings (names and values of tags) contain nothing to escape: they are checked first and returned as they are,
 * since the escaping itself is costly on the hot path of the export of events.
 */
internal fun String.escapeJson(): String = if (any(::requiresJsonEscaping)) StringEscapeUtils.escapeJson(this) else this

private fun requiresJsonEscaping(char: Char) =
    char < FIRST_PRINTABLE_CHAR || char >= DELETE_CHAR || char in JSON_ESCAPED_CHARS

private const val FIRST_PRINTABLE_CHAR = ' '

private const val DELETE_CHAR = '\u007f'

/**
 * Printable ASCII characters escaped by [StringEscapeUtils.escapeJson].
 */
private const val JSON_ESCAPED_CHARS = "\"\\/"
