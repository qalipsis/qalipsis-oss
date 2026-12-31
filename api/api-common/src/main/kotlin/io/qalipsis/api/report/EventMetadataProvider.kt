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

package io.qalipsis.api.report

import io.micronaut.context.annotation.Requires
import io.micronaut.validation.Validated
import io.qalipsis.api.query.QueryDescription
import java.time.Instant
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Positive

/**
 * Interface of data provider for [io.qalipsis.api.events.Event]s.
 * The implementation should be located in each plugin supporting the persistence of events.
 *
 * @author Eric Jessé
 */
@Requires(env = ["standalone", "head"])
@Validated
interface EventMetadataProvider {

    /**
     * Searches names of events in the tenant, matching the filters if specified.
     *
     * @param tenant the reference of the tenant owning the data
     * @param filters the different filters (potentially with wildcard *) the names should match
     * @param size the maximum count of results to return
     */
    suspend fun searchNames(
        tenant: String,
        campaignKey: String?,
        filters: Collection<String>,
        @Positive @Max(100) size: Int
    ): Collection<String>

    /**
     * Searches names of events recorded by a campaign, matching the filters if specified.
     *
     * The data of the campaign is recorded between [start] and [end]: the implementations should restrict their search
     * to that period, to avoid scanning the data of all the other campaigns. The default implementation ignores it.
     *
     * @param tenant the reference of the tenant owning the data
     * @param campaignKey the key of the campaign that recorded the data
     * @param start the earliest instant of the data of the campaign
     * @param end the latest instant of the data of the campaign
     * @param filters the different filters (potentially with wildcard *) the names should match
     * @param size the maximum count of results to return
     */
    suspend fun searchNames(
        tenant: String,
        campaignKey: String,
        start: Instant,
        end: Instant,
        filters: Collection<String>,
        @Positive size: Int
    ): Collection<String> = searchNames(tenant, campaignKey, filters, size)

    /**
     * List all the fields that can be used for aggregation of data on events.
     *
     * @param tenant the reference of the tenant owning the data
     * @param eventName the name of the event for which the fields are to be listed, if known
     */
    suspend fun listFields(tenant: String, eventName: String?): Collection<DataField>

    /**
     * Searches tags matching the potential filters and provide also values.
     *
     * @param tenant the reference of the tenant owning the data
     * @param eventName the name of the event for which the tags and values are to be listed, if known
     * @param filters the different filters (potentially with wildcard *) the tags names should match
     * @param size the maximum count of results of tags names and values for each name
     */
    suspend fun searchTagsAndValues(
        tenant: String,
        eventName: String?,
        filters: Collection<String>,
        @Positive @Max(100) size: Int
    ): Map<String, Collection<String>>

    /**
     * Prepares the query on events and returns it wrapped into a JSON object containing potential additional metadata.
     */
    suspend fun createQuery(tenant: String?, query: QueryDescription): String

}