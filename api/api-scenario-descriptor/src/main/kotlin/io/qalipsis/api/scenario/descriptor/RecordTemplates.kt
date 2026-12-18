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

import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.api.scenario.descriptor.expression.Expression
import io.qalipsis.api.scenario.descriptor.steps.exactlyOneOf
import io.qalipsis.api.scenario.descriptor.steps.itemVariable
import io.qalipsis.api.scenario.descriptor.steps.items

/**
 * Format of the records created by a step, such as the messages to produce or the rows to save. The records are written
 * either as a literal list, or once for each item of a list:
 *
 * ```yaml
 * records:
 *   - { key: "{{ input.id }}", value: "{{ input.name }}" }
 * # or
 * forEach: input.orders
 * as: order
 * record: { key: "{{ order.id }}", value: "{{ order }}" }
 * ```
 *
 * The leaves of the records are templates. Declare the properties with [PropertiesBuilder.records] and read them with
 * [BindingContext.records].
 *
 * @property item properties of a single record
 */
class RecordsDeclaration(declaration: PropertiesBuilder.() -> Unit) {

    val item: PropertiesDeclaration = properties(declaration)

    companion object {

        const val RECORDS = "records"

        const val FOR_EACH = "forEach"

        const val AS = "as"

        const val RECORD = "record"

        /**
         * Name of the variable of the item of [FOR_EACH], when [AS] is absent.
         */
        const val DEFAULT_ITEM = "item"
    }
}

/**
 * Records of a step, evaluated for each execution, see [RecordsDeclaration].
 */
class RecordTemplates internal constructor(private val creation: (EvaluationScope) -> List<Map<String, Any?>>) {

    /**
     * Creates the records, as the values of their properties by name.
     */
    fun evaluate(scope: EvaluationScope): List<Map<String, Any?>> = creation(scope)
}

/**
 * Declares the properties `records`, `forEach`, `as` and `record`, see [RecordsDeclaration].
 */
fun PropertiesBuilder.records(declaration: RecordsDeclaration, description: String) {
    objects(RecordsDeclaration.RECORDS, description, declaration.item)
    expression(RecordsDeclaration.FOR_EACH, "Expression returning a list, a record being created for each item")
    value(
        RecordsDeclaration.AS, String::class,
        "Name of the variable containing the item of `forEach`, defaults to `${RecordsDeclaration.DEFAULT_ITEM}`"
    )
    obj(RecordsDeclaration.RECORD, "Record created for each item of `forEach`", declaration.item)
}

/**
 * Reads the records declared with [PropertiesBuilder.records], or returns `null` when there are none and they are not
 * [required].
 *
 * @param variables names of the variables that the templates of the records can use, the item of `forEach` being added
 */
fun BindingContext.records(
    node: ObjectNode, declaration: RecordsDeclaration, variables: Set<String>, required: Boolean = true
): RecordTemplates? {
    if (!required && RecordsDeclaration.RECORDS !in node.fields && RecordsDeclaration.FOR_EACH !in node.fields) {
        node.fields.keys.firstOrNull { it == RecordsDeclaration.AS || it == RecordsDeclaration.RECORD }
            ?.let { throw onlyWithForEach(node, it) }
        return null
    }
    return when (node.exactlyOneOf(RecordsDeclaration.RECORDS, RecordsDeclaration.FOR_EACH)) {
        RecordsDeclaration.RECORDS -> listedRecords(node, declaration, variables)
        else -> repeatedRecord(node, declaration, variables)
    }
}

private fun BindingContext.listedRecords(
    node: ObjectNode, declaration: RecordsDeclaration, variables: Set<String>
): RecordTemplates {
    node.fields.keys.firstOrNull { it == RecordsDeclaration.AS || it == RecordsDeclaration.RECORD }
        ?.let { throw onlyWithForEach(node, it) }
    val records = declaration.item.itemsOf(node.required(RecordsDeclaration.RECORDS)).map { template(it, variables) }
    return RecordTemplates { scope -> records.map { it.evaluateRecord(scope) } }
}

private fun BindingContext.repeatedRecord(
    node: ObjectNode, declaration: RecordsDeclaration, variables: Set<String>
): RecordTemplates {
    val item = itemVariable(node, RecordsDeclaration.AS, RecordsDeclaration.DEFAULT_ITEM, variables)
    val items = items(node.required(RecordsDeclaration.FOR_EACH), variables)
    val record = template(declaration.item.normalize(node.required(RecordsDeclaration.RECORD)), variables + item)
    return RecordTemplates { scope -> items.evaluate(scope).map { record.evaluateRecord(scope.with(item, it)) } }
}

@Suppress("UNCHECKED_CAST")
private fun Expression<Any?>.evaluateRecord(scope: EvaluationScope) = evaluate(scope) as Map<String, Any?>

private fun onlyWithForEach(node: ObjectNode, name: String) =
    node.errorOn(name, "The property '$name' is only used with '${RecordsDeclaration.FOR_EACH}'")
