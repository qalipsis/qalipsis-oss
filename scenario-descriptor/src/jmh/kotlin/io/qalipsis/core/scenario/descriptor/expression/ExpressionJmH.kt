/*
 * QALIPSIS
 * Copyright (C) 2022 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

package io.qalipsis.core.scenario.descriptor.expression

import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import io.qalipsis.api.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.core.scenario.descriptor.expression.cel.CelExpressionEngine
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.State

/**
 * Compares the evaluation of the expressions with the equivalent Kotlin lambdas.
 */
@State(Scope.Benchmark)
@Suppress("UNCHECKED_CAST", "FunctionName")
internal class ExpressionJmH {

    private val engine = CelExpressionEngine()
    private val mapper = jacksonObjectMapper().registerModule(JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)

    private val numbers = EvaluationScope(12)
    private val order = EvaluationScope(Samples.order)
    private val http = EvaluationScope(Samples.httpResult)
    private val list = EvaluationScope(List(100) { it })

    private val numericPredicateCel = engine.compile("input > 10")

    private val numericPredicateLambda: (Any?) -> Any? = { (it as Int) > 10 }

    @Benchmark
    fun numericPredicate_cel(): Any? = numericPredicateCel.evaluate(numbers)

    @Benchmark
    fun numericPredicate_kotlin(): Any? = numericPredicateLambda(numbers.input)

    private val nestedPropertyPredicateCel = engine.compile("input.response.status.code == 200")

    private val nestedPropertyPredicateLambda: (Any?) -> Any? = { (it as HttpResult<Order, Order>).response!!.status.code == 200 }

    @Benchmark
    fun nestedPropertyPredicate_cel(): Any? = nestedPropertyPredicateCel.evaluate(http)

    @Benchmark
    fun nestedPropertyPredicate_kotlin(): Any? = nestedPropertyPredicateLambda(http.input)

    private val combinedPredicateCel = engine.compile("input.response.status.code == 200 && input.response.body.quantity > 2")

    private val combinedPredicateLambda: (Any?) -> Any? = { (it as HttpResult<Order, Order>).response!!.let { r -> r.status.code == 200 && r.body!!.quantity > 2 } }

    @Benchmark
    fun combinedPredicate_cel(): Any? = combinedPredicateCel.evaluate(http)

    @Benchmark
    fun combinedPredicate_kotlin(): Any? = combinedPredicateLambda(http.input)

    private val mapLiteralCel = engine.compile("{'id': input.id, 'customer': input.customer, 'total': input.price}")

    private val mapLiteralLambda: (Any?) -> Any? = { (it as Order).let { o -> mapOf("id" to o.id, "customer" to o.customer, "total" to o.price) } }

    @Benchmark
    fun mapLiteral_cel(): Any? = mapLiteralCel.evaluate(order)

    @Benchmark
    fun mapLiteral_kotlin(): Any? = mapLiteralLambda(order.input)

    private val mapOver100ItemsCel = engine.compile("map(input, x, x * 2)")

    private val mapOver100ItemsLambda: (Any?) -> Any? = { (it as List<Int>).map { x -> x * 2L } }

    @Benchmark
    fun mapOver100Items_cel(): Any? = mapOver100ItemsCel.evaluate(list)

    @Benchmark
    fun mapOver100Items_kotlin(): Any? = mapOver100ItemsLambda(list.input)

    private val allOver100ItemsCel = engine.compile("all(input, x, x >= 0)")

    private val allOver100ItemsLambda: (Any?) -> Any? = { (it as List<Int>).all { x -> x >= 0 } }

    @Benchmark
    fun allOver100Items_cel(): Any? = allOver100ItemsCel.evaluate(list)

    @Benchmark
    fun allOver100Items_kotlin(): Any? = allOver100ItemsLambda(list.input)

    private val toJsonCel = engine.compile("toJson(input)")

    private val toJsonLambda: (Any?) -> Any? = { mapper.writeValueAsString(it) }

    @Benchmark
    fun toJson_cel(): Any? = toJsonCel.evaluate(order)

    @Benchmark
    fun toJson_kotlin(): Any? = toJsonLambda(order.input)

    private val largeList = EvaluationScope(List(10_000) { it })
    private val firstItemCel = engine.compile("input[0] == 0")

    @Benchmark
    fun firstItemOf100_cel(): Any? = firstItemCel.evaluate(list)

    @Benchmark
    fun firstItemOf10000_cel(): Any? = firstItemCel.evaluate(largeList)

    private val templateCel = TemplateCompiler(engine).compile("/orders/{{ input.id }}?sku={{ input.sku }}")

    private val templateLambda: (Any?) -> Any? = { (it as Order).let { o -> "/orders/${o.id}?sku=${o.sku}" } }

    @Benchmark
    fun template_cel(): Any? = templateCel.evaluate(order)

    @Benchmark
    fun template_kotlin(): Any? = templateLambda(order.input)
}
