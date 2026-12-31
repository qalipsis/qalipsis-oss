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

package io.qalipsis.core.head.configuration

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.JsonInclude
import io.micronaut.context.annotation.Requires
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.qalipsis.core.configuration.ExecutionEnvironments
import jakarta.inject.Singleton
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinFeature
import tools.jackson.module.kotlin.kotlinModule

/**
 * Configures the JSON mapper of the head. Since Jackson 3, the mappers are immutable and are configured
 * through their builder.
 */
@Singleton
@Requires(env = [ExecutionEnvironments.HEAD, ExecutionEnvironments.STANDALONE])
class JacksonObjectMapperCreationListener : BeanCreatedEventListener<JsonMapper.Builder> {

    override fun onCreated(event: BeanCreatedEvent<JsonMapper.Builder>): JsonMapper.Builder =
        event.bean.apply {
            addModule(
                kotlinModule {
                    configure(KotlinFeature.NullToEmptyCollection, true)
                    configure(KotlinFeature.NullToEmptyMap, true)
                    configure(KotlinFeature.NullIsSameAsDefault, true)
                }
            )
            enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
            enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES)
            enable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            enable(MapperFeature.SORT_CREATOR_PROPERTIES_FIRST)

            disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            disable(DateTimeFeature.WRITE_DURATIONS_AS_TIMESTAMPS)
            disable(DateTimeFeature.READ_DATE_TIMESTAMPS_AS_NANOSECONDS)

            enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            disable(DeserializationFeature.FAIL_ON_IGNORED_PROPERTIES)

            changeDefaultPropertyInclusion {
                JsonInclude.Value.construct(JsonInclude.Include.ALWAYS, JsonInclude.Include.ALWAYS)
            }
            changeDefaultVisibility {
                it.withFieldVisibility(JsonAutoDetect.Visibility.ANY)
                    .withGetterVisibility(JsonAutoDetect.Visibility.NONE)
                    .withSetterVisibility(JsonAutoDetect.Visibility.NONE)
                    .withCreatorVisibility(JsonAutoDetect.Visibility.PUBLIC_ONLY)
            }
        }
}
