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

package io.qalipsis.core.scenario.descriptor.configuration

import io.micronaut.context.annotation.Value
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.descriptor.configuration.Secret
import io.qalipsis.api.scenario.descriptor.configuration.SecretResolver
import jakarta.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the secrets from the configuration of QALIPSIS, with the prefix `qalipsis.secrets`. This supports any source of
 * configuration: files, environment variables (`QALIPSIS_SECRETS_DB_PASSWORD`), and the vaults supported by Micronaut.
 * They are read with the [Injector] of the factory, which restricts the properties a scenario can read.
 */
@Singleton
internal class PropertySecretResolver(private val properties: Injector) : SecretResolver {

    override fun getOrder() = 0

    override fun resolve(key: String): Secret? =
        properties.getProperty("$PREFIX.$key", String::class.java).map(::Secret).orElse(null)

    private companion object {
        const val PREFIX = "qalipsis.secrets"
    }
}

/**
 * Reads the secrets from the files mounted by Docker or Kubernetes, one file by secret, named as its key.
 * The line break at the end of the file is ignored.
 */
@Singleton
internal class FileSecretResolver(
    @Value("\${$DIRECTORIES_PROPERTY:$DEFAULT_DIRECTORY}") private val directories: List<String>
) : SecretResolver {

    override fun getOrder() = 100

    override fun resolve(key: String): Secret? = directories.asSequence()
        .map { Path.of(it).resolve(key) }
        .firstOrNull { Files.isRegularFile(it) && Files.isReadable(it) }
        ?.let { Secret(Files.readString(it).removeSuffix("\n").removeSuffix("\r")) }

    companion object {

        /**
         * Directories where the secrets are mounted.
         */
        const val DIRECTORIES_PROPERTY = "scenarios.secrets.directories"

        const val DEFAULT_DIRECTORY = "/run/secrets"
    }
}
