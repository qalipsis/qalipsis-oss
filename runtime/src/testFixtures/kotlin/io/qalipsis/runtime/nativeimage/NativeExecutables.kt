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

package io.qalipsis.runtime.nativeimage

import org.testcontainers.containers.ContainerLaunchException
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.Network
import org.testcontainers.containers.startupcheck.OneShotStartupCheckStrategy
import org.testcontainers.containers.wait.strategy.Wait
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Runs the native executables of QALIPSIS in containers of their Docker image, as users do. All the editions verify
 * their executables with it.
 *
 * @property image Docker image containing the executables in the folder `/app`
 * @property network network to which the containers are attached
 */
class NativeExecutables(private val image: String, private val network: Network) {

    fun container(executable: String, vararg arguments: String): GenericContainer<*> =
        GenericContainer(image)
            .withNetwork(network)
            .withCreateContainerCmdModifier { it.withEntrypoint("/app/$executable") }
            .withCommand(*arguments)

    companion object {

        const val STANDALONE = "qalipsis"

        const val HEAD = "qalipsis-head"

        const val HTTP_PORT = 8400

        val EXECUTION_TIMEOUT: Duration = Duration.ofSeconds(60)

        val JSON: JsonMapper = JsonMapper.builder().build()

        private const val POLL_PERIOD_MS = 200L

        private val POLL_TIMEOUT: Duration = Duration.ofSeconds(60)

        private val HTTP_CLIENT: HttpClient = HttpClient.newHttpClient()

        /**
         * Waits until [action] provides a value.
         */
        fun <T : Any> poll(description: String, action: () -> T?): T {
            val deadline = System.nanoTime() + POLL_TIMEOUT.toNanos()
            var result = action()
            while (result == null) {
                check(System.nanoTime() < deadline) { "Timeout while waiting for $description" }
                Thread.sleep(POLL_PERIOD_MS)
                result = action()
            }
            return result
        }

        fun get(url: String, vararg headers: Pair<String, String>) = send("GET", url, null, *headers)

        fun post(url: String, body: String, vararg headers: Pair<String, String>) = send("POST", url, body, *headers)

        fun send(method: String, url: String, body: String?, vararg headers: Pair<String, String>): HttpResponse<String> {
            val request = HttpRequest.newBuilder(URI(url)).header("Content-Type", "application/json")
                .method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            headers.forEach { (name, value) -> request.setHeader(name, value) }
            return HTTP_CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString(Charsets.ISO_8859_1))
        }
    }
}

val GenericContainer<*>.exitCode: Int
    get() = dockerClient.inspectContainerCmd(containerId).exec().state.exitCodeLong!!.toInt()

fun GenericContainer<*>.runToCompletion(): GenericContainer<*> {
    // The containers exiting with an error are the subject of some tests: only the timeout is a failure to start.
    withStartupCheckStrategy(AnyExitCodeStartupCheckStrategy().withTimeout(NativeExecutables.EXECUTION_TIMEOUT))
    return startWithLogs()
}

/**
 * Starts the container, executes [block] once its HTTP server is ready, then stops it.
 */
fun GenericContainer<*>.serve(block: (baseUrl: String) -> Unit) {
    withExposedPorts(NativeExecutables.HTTP_PORT)
    waitingFor(Wait.forHttp("/health").forStatusCode(200).withStartupTimeout(NativeExecutables.EXECUTION_TIMEOUT))
    use {
        startWithLogs()
        try {
            block("http://$host:${getMappedPort(NativeExecutables.HTTP_PORT)}")
        } catch (e: Throwable) {
            throw AssertionError("${e.message}\nLogs of the process:\n$logs", e)
        }
    }
}

private fun GenericContainer<*>.startWithLogs(): GenericContainer<*> {
    // The logs are not available any longer once the startup failed.
    val output = StringBuffer()
    withLogConsumer { output.append(it.utf8String) }
    try {
        start()
    } catch (e: ContainerLaunchException) {
        throw AssertionError("${e.message}\nLogs of the process:\n$output", e)
    }
    return this
}

fun HttpResponse<String>.json(): JsonNode {
    check(statusCode() < 300) { "${uri()} replied ${statusCode()}: ${body()}" }
    return NativeExecutables.JSON.readTree(body())
}

/**
 * Runs a head then a factory until the campaign that the head starts is completed.
 */
fun runCluster(head: GenericContainer<*>, factory: GenericContainer<*>, verification: (head: GenericContainer<*>) -> Unit) {
    head.waitingFor(
        Wait.forLogMessage(".*Starting the head services.*", 1).withStartupTimeout(NativeExecutables.EXECUTION_TIMEOUT)
    )
    head.use {
        factory.use {
            // The handshake of a factory is only received by a head that is already listening.
            head.start()
            factory.start()
            try {
                NativeExecutables.poll("the end of the head") { head.takeUnless { it.isRunning } }
            } catch (e: IllegalStateException) {
                throw AssertionError("${e.message}\nHead:\n${head.logs}\nFactory:\n${factory.logs}", e)
            }
            verification(head)
        }
    }
}

/**
 * Considers the container as started once it exited, whatever its code is.
 */
private class AnyExitCodeStartupCheckStrategy : OneShotStartupCheckStrategy() {

    override fun checkStartupState(
        dockerClient: com.github.dockerjava.api.DockerClient,
        containerId: String
    ): StartupStatus = when (super.checkStartupState(dockerClient, containerId)) {
        StartupStatus.NOT_YET_KNOWN -> StartupStatus.NOT_YET_KNOWN
        else -> StartupStatus.SUCCESSFUL
    }
}
