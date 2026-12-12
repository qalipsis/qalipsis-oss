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

/**
 * [EventsPublisher] limiting the events waiting for their export.
 *
 * The limit is not enforced by [publish], which never blocks nor rejects an event: the components generating events
 * have to call [awaitCapacity] before they generate more of them.
 *
 * @author Eric Jessé
 */
interface LimitedEventsPublisher : EventsPublisher {

    /**
     * Whether more events can be generated without exceeding the limit.
     */
    val hasCapacity: Boolean

    /**
     * Suspends the caller while too many events are waiting for their export.
     */
    suspend fun awaitCapacity()

    /**
     * Registers a listener to notify with the count of events, each time events could not be exported.
     */
    fun onEventsLost(listener: (count: Int) -> Unit)
}
