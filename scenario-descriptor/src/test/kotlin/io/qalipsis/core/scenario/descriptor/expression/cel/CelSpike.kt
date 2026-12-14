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

package io.qalipsis.core.scenario.descriptor.expression.cel

import io.qalipsis.core.scenario.descriptor.expression.EvaluationScope
import io.qalipsis.core.scenario.descriptor.expression.TemplateCompiler
import kotlin.system.exitProcess

/**
 * Checks the engine and measures its compilation, on the JVM and as a native image.
 */
fun main() {
    val start = System.nanoTime()
    val engine = CelExpressionEngine()
    println("engine created in ${elapsed(start)} ms")

    // 200 steps, each with a predicate, a template and an object.
    repeat(3) { round ->
        val compilation = System.nanoTime()
        val expressions = compile(engine, 200, round)
        println("200 steps (${expressions.size} expressions) compiled in ${elapsed(compilation)} ms")
    }
    val before = usedHeap()
    val retained = compile(engine, 4_000, 10)
    println("heap retained per expression: ${(usedHeap() - before) / retained.size} bytes (${retained.size} expressions)")

    var failures = 0
    CelExpressionEngineTest.expressions().forEach {
        val (source, input, expected) = it.get()
        val actual = runCatching { engine.compile(source as String).evaluate(EvaluationScope(input)) }
        if (actual.isFailure || actual.getOrNull() != expected) {
            failures++
            println("FAILED $source: $actual instead of $expected")
        }
    }
    println("${CelExpressionEngineTest.expressions().size} expressions checked, $failures failures")
    if (failures > 0) exitProcess(1)
}

private fun compile(engine: CelExpressionEngine, steps: Int, round: Int): List<Any> {
    val templates = TemplateCompiler(engine)
    return (1..steps).flatMap { step ->
        listOf(
            engine.compile("input.response.status.code == ${200 + step} && input.response.body.quantity > $round"),
            templates.compile("/orders/{{ input.id + $step }}?round=$round"),
            engine.compile("{'id': input.id, 'customer': input.customer, 'step': ${step * 10 + round}}")
        )
    }
}

private fun elapsed(start: Long) = (System.nanoTime() - start) / 1_000_000

private fun usedHeap(): Long {
    repeat(3) {
        System.gc()
        Thread.sleep(100)
    }
    return Runtime.getRuntime().run { totalMemory() - freeMemory() }
}
