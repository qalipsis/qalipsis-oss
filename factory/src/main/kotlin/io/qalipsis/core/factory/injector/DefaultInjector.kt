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

package io.qalipsis.core.factory.injector

import io.micronaut.context.ApplicationContext
import io.micronaut.context.Qualifier
import io.micronaut.context.annotation.Requires
import io.micronaut.context.annotation.Value
import io.micronaut.core.convert.ConversionService
import io.qalipsis.api.scenario.Injector
import io.qalipsis.api.scenario.Secret
import io.qalipsis.core.factory.campaign.CampaignConfigurationKeeper
import io.qalipsis.core.redaction.SecretRedactor
import jakarta.inject.Singleton
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional

/**
 * The default implementation of [Injector] uses the Micronaut [io.micronaut.context.ApplicationContext]
 * to perform the operations.
 *
 * The secrets are read from the configuration with the prefix `qalipsis.secrets` (any source of configuration:
 * files, environment variables such as `QALIPSIS_SECRETS_DB_PASSWORD`, vaults supported by Micronaut), then from the
 * files mounted by Docker or Kubernetes in [secretsDirectories], one file by secret named as its key.
 *
 * @author Svetlana Paliashchuk
 */
@Singleton
@Requires(missingBeans = [Injector::class])
class DefaultInjector(
    private val applicationContext: ApplicationContext,
    override val conversionService: ConversionService,
    @Value("\${$SECRETS_DIRECTORIES_PROPERTY:$DEFAULT_SECRETS_DIRECTORY}") private val secretsDirectories: List<String>,
    private val campaignConfiguration: CampaignConfigurationKeeper
) : Injector {

    override fun <T : Any> getProperty(name: String, requiredType: Class<T>): Optional<T> {
        return applicationContext.getProperty(name, requiredType)
    }

    override fun <T : Any> getProperty(name: String, requiredType: Class<T>, defaultValue: T): T {
        return applicationContext.getProperty(name, requiredType, defaultValue)!!
    }

    override fun <T : Any> getRequiredProperty(name: String, requiredType: Class<T>): T {
        return applicationContext.getRequiredProperty(name, requiredType)
    }

    override fun <T : Any> getBean(beanType: Class<T>, qualifier: Qualifier<T>): T {
        return applicationContext.getBean(beanType, qualifier)
    }

    override fun <T : Any> getBean(beanType: Class<T>): T {
        return applicationContext.getBean(beanType)
    }

    override fun <T : Any> findBean(beanType: Class<T>, qualifier: Qualifier<T>): Optional<T> {
        return applicationContext.findBean(beanType, qualifier)
    }

    override fun <T : Any> findBean(beanType: Class<T>): Optional<T> {
        return applicationContext.findBean(beanType)
    }

    override fun <T : Any> getBeansOfType(beanType: Class<T>): Collection<T> {
        return applicationContext.getBeansOfType(beanType)
    }

    override fun <T : Any> getBeansOfType(beanType: Class<T>, qualifier: Qualifier<T>): Collection<T> {
        return applicationContext.getBeansOfType(beanType, qualifier)
    }

    override fun <T : Any> getCampaignProperty(scenarioName: String, name: String, requiredType: Class<T>): Optional<T> =
        Optional.ofNullable(campaignConfiguration[scenarioName, name]).map { conversionService.convertRequired(it, requiredType) }

    override fun getEnvironmentVariable(name: String): String? = System.getenv(name)

    override fun getSecret(name: String): Secret? {
        // The name is used as a name of file.
        require(SECRET_NAME.matches(name)) {
            "The name '$name' of the secret is not valid, only letters, digits, '.', '-' and '_' are accepted"
        }
        val value = applicationContext.getProperty("$SECRETS_PREFIX.$name", String::class.java).orElse(null)
            ?: readSecretFile(name)
        return value?.let { SecretRedactor.register(it); Secret(it) }
    }

    // The line break at the end of the file is ignored.
    private fun readSecretFile(name: String): String? = secretsDirectories.asSequence()
        .map { Path.of(it).resolve(name) }
        .firstOrNull { Files.isRegularFile(it) && Files.isReadable(it) }
        ?.let { Files.readString(it).removeSuffix("\n").removeSuffix("\r") }

    companion object {

        /**
         * Directories where the secrets are mounted.
         */
        const val SECRETS_DIRECTORIES_PROPERTY = "scenarios.secrets.directories"

        const val DEFAULT_SECRETS_DIRECTORY = "/run/secrets"

        private const val SECRETS_PREFIX = "qalipsis.secrets"

        private val SECRET_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    }
}
