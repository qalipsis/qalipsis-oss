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

package io.qalipsis.core.factory.context

import io.aerisconsulting.catadioptre.KTestable
import io.qalipsis.api.context.CampaignKey
import io.qalipsis.api.context.CompletionContext
import io.qalipsis.api.context.DefaultCompletionContext
import io.qalipsis.api.context.MinionId
import io.qalipsis.api.context.ScenarioName
import io.qalipsis.api.context.StepContext
import io.qalipsis.api.context.StepError
import io.qalipsis.api.context.StepName
import io.qalipsis.api.sync.Latch
import io.qalipsis.api.sync.SuspendedCountLatch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel

/**
 * Container for all the required information to execute a step on a minion and monitor the execution.
 *
 * @property input Channel providing the value to use for the execution
 * @property output Channel to push the result
 * @property internalErrors List of the generated errors so far
 *
 * @author Eric Jessé
 */
class StepContextImpl<IN, OUT>(
    private val input: ReceiveChannel<IN> = Channel(1),
    val output: SendChannel<StepContext.StepOutputRecord<OUT>> = Channel(Channel.UNLIMITED),
    private val internalErrors: MutableCollection<StepError> = LinkedHashSet(),
    override val campaignKey: CampaignKey = "",
    override val minionId: MinionId,
    override val scenarioName: ScenarioName,
    override val previousStepName: StepName? = null,
    override var stepName: StepName,
    override var stepType: String? = null,
    override var stepFamily: String? = null,
    override var stepIterationIndex: Long = 0,
    override var isExhausted: Boolean = false,
    override var isTail: Boolean = true,
    override val startedAt: Long = System.currentTimeMillis()
) : StepContext<IN, OUT> {

    /**
     * Latch belonging to the step context, used to synchronize it.
     */
    private var latch: Latch? = null
    private var immutableEventTags: Map<String, String>? = null
    private var immutableMetersTags: Map<String, String>? = null

    /**
     * Count of the records sent to the output and not yet consumed, created at the first sent record since most
     * contexts never generate any output.
     */
    @KTestable
    @Volatile
    private var bufferedOutputRecords: SuspendedCountLatch? = null

    /**
     * Returns the latch counting the buffered output records, creating it at the first call.
     */
    private fun bufferedOutputRecords(): SuspendedCountLatch =
        bufferedOutputRecords ?: synchronized(this) {
            bufferedOutputRecords ?: SuspendedCountLatch().also { bufferedOutputRecords = it }
        }

    /**
     * Awaits that the output is totally consumed.
     */
    suspend fun awaitEmptyOutput() {
        if (generatedOutput) {
            bufferedOutputRecords().await()
        }
    }

    /**
     * Count of records generated in the output and not consumed yet.
     */
    val pendingOutputRecordsCount: Long
        get() = bufferedOutputRecords?.get() ?: 0L

    suspend fun consume(block: suspend (StepContext.StepOutputRecord<OUT>) -> Unit) {
        for (outputRecord in output as Channel<StepContext.StepOutputRecord<OUT>>) {
            try {
                block(outputRecord)
            } finally {
                bufferedOutputRecords().decrement()
            }
        }
    }

    override var generatedOutput: Boolean = false

    override val errors: List<StepError>
        get() = internalErrors.toList()

    override val hasInput: Boolean
        get() = !input.isEmpty


    override val equivalentCompletionContext: CompletionContext
        get() = DefaultCompletionContext(
            campaignKey = campaignKey,
            scenarioName = scenarioName,
            minionId = minionId,
            minionStart = startedAt,
            lastExecutedStepName = stepName,
            errors = errors
        )

    override fun addError(error: StepError) {
        if (error.stepName.isEmpty()) {
            error.stepName = stepName
        }
        internalErrors.add(error)
    }

    /**
     * Receives a record from the previous step.
     */
    override suspend fun receive() = input.receive()

    /**
     * Send a record to the next steps.
     */
    override suspend fun send(element: OUT) {
        bufferedOutputRecords().increment()
        output.send(StepContext.StepOutputRecord(element, isTail, isExhausted, if (internalErrors.isEmpty()) emptyList() else errors))
        generatedOutput = true
    }

    /**
     * Locks the internal latch of the context.
     */
    override suspend fun lock() {
        latch = latch ?: Latch(name = "step-context-${this}")
        latch!!.lock()
    }

    /**
     * Waits for the internal latch of the context to be released.
     */
    override suspend fun await() {
        latch?.await()
    }

    /**
     * Releases the internal latch of the context.
     */
    override suspend fun release() {
        latch?.release()
    }

    override fun <T : Any?> next(input: OUT, stepName: StepName): StepContext<OUT, T> {
        return (this.next<T>(stepName) as StepContextImpl<OUT, T>).also {
            (it.input as Channel<OUT>).trySend(input)
        }
    }

    override fun <T : Any?> next(stepName: StepName): StepContext<OUT, T> =
        next(stepName, internalErrors, isExhausted, isTail)

    /**
     * Creates the context of the step [stepName] to execute [record], with the state this context had when
     * the record was sent, and not its current one.
     */
    fun <T : Any?> next(record: StepContext.StepOutputRecord<OUT>, stepName: StepName): StepContext<OUT, T> =
        next<T>(stepName, record.errors, record.isExhausted, record.isTail).also {
            (it.input as Channel<OUT>).trySend(record.value)
        }

    private fun <T : Any?> next(
        stepName: StepName,
        errors: Collection<StepError>,
        isExhausted: Boolean,
        isTail: Boolean
    ) = StepContextImpl<OUT, T>(
        internalErrors = LinkedHashSet(errors),
        campaignKey = campaignKey,
        minionId = minionId,
        scenarioName = scenarioName,
        previousStepName = this.stepName,
        stepName = stepName,
        isExhausted = isExhausted,
        isTail = isTail,
        startedAt = startedAt
    )

    override fun duplicate(
        inputChannel: ReceiveChannel<IN>?,
        outputChannel: SendChannel<StepContext.StepOutputRecord<OUT>>?,
        stepIterationIndex: Long
    ): StepContext<IN, OUT> {
        val sourceInput = this.input
        return StepContextImpl(
            input = inputChannel ?: sourceInput,
            output = outputChannel ?: this.output,
            campaignKey = campaignKey,
            minionId = minionId,
            scenarioName = scenarioName,
            previousStepName = this.previousStepName,
            stepName = stepName,
            stepIterationIndex = stepIterationIndex,
            isExhausted = isExhausted,
            isTail = isTail,
            startedAt = startedAt
        ).also {
            it.internalErrors.addAll(this.internalErrors)

            if (input !== sourceInput && !sourceInput.isEmpty) {
                // The input value is copied in the new input, and also remains in the source one.
                val inputValue = input.tryReceive().getOrThrow()
                (inputChannel as Channel<IN>).trySend(inputValue)
                (input as Channel<IN>).trySend(inputValue)
            }
        }
    }

    override fun toEventTags(): Map<String, String> {
        if (immutableEventTags == null) {
            val tags = mutableMapOf(
                "campaign" to campaignKey,
                "minion" to minionId,
                "scenario" to scenarioName,
                "step" to stepName,
                "iteration" to "$stepIterationIndex"
            )
            previousStepName?.let { tags["previous-step"] = it }
            stepType?.let { tags["step-type"] = it }
            stepFamily?.let { tags["step-family"] = it }
            immutableEventTags = tags
        }
        return immutableEventTags!! + mapOf(
            "isExhausted" to "$isExhausted",
            "isTail" to "$isTail"
        )
    }

    override fun toMetersTags(): Map<String, String> {
        if (immutableMetersTags == null) {
            val tags = mutableMapOf(
                "campaign" to campaignKey,
                "scenario" to scenarioName,
                "step" to stepName
            )
            previousStepName?.let { tags["previous-step"] = it }
            immutableMetersTags = tags
        }
        return immutableMetersTags!!
    }

    override suspend fun close() {
        input.cancel()
        output.close()
        super.close()
    }

    override fun toString(): String {
        return "StepContextImpl(campaignKey='$campaignKey', minionId='$minionId', scenarioName='$scenarioName', parentStepName=$previousStepName, stepName='$stepName', isTail='$isTail', iteration='$stepIterationIndex', generatedOutput='$generatedOutput')"
    }

}
