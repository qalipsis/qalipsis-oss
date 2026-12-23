package io.qalipsis.core.head.configuration

import assertk.all
import assertk.assertThat
import assertk.assertions.any
import assertk.assertions.each
import assertk.assertions.hasSize
import assertk.assertions.isEqualTo
import assertk.assertions.isSameInstanceAs
import assertk.assertions.prop
import com.hazelcast.client.HazelcastClient
import com.hazelcast.client.config.ClientConfig
import com.hazelcast.cluster.Address
import com.hazelcast.cluster.Member
import com.hazelcast.config.ScheduledExecutorConfig
import com.hazelcast.core.Hazelcast
import com.hazelcast.core.HazelcastInstance
import com.hazelcast.nio.serialization.HazelcastSerializationException
import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Property
import io.micronaut.context.annotation.PropertySource
import io.micronaut.core.io.socket.SocketUtils
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.mockk.every
import io.mockk.mockk
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.redis.AbstractRedisIntegrationTest
import io.qalipsis.test.mockk.WithMockk
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.Serializable
import java.net.InetAddress
import java.time.Duration

@OptIn(ExperimentalLettuceCoroutinesApi::class)
@WithMockk
@PropertySource(
    Property(name = "hazelcast.properties.hazelcast.heartbeat.failuredetector.type", value = "deadline"),
    Property(name = "hazelcast.properties.hazelcast.heartbeat.interval.seconds", value = "2"),
    Property(name = "hazelcast.properties.hazelcast.max.no.heartbeat.seconds", value = "60"),
    Property(name = "hazelcast.properties.hazelcast.diagnostics.enabled", value = "true")
)
@MicronautTest(environments = [ExecutionEnvironments.REDIS, ExecutionEnvironments.HEAD], startApplication = false)
internal class HazelcastFactoryIntegrationTest : AbstractRedisIntegrationTest() {

    @Inject
    lateinit var hazelcastFactory: HazelcastFactory

    @Inject
    lateinit var applicationContext: ApplicationContext

    @AfterEach
    fun tearDown() {
        Hazelcast.shutdownAll()
        connection.sync().del(CLUSTER_REGISTRY)
    }

    @Test
    fun `should build a cluster with tcp configuration`() {
        // given
        val port1 = SocketUtils.findAvailableTcpPort()
        hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(port1))

        // when
        val port2 = SocketUtils.findAvailableTcpPort()
        val secondMember = hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(port2))

        // then
        val localAddress = InetAddress.getLocalHost().hostAddress
        assertThat(secondMember.cluster.members).all {
            hasSize(2)
            each { it.prop(Member::getAddress).prop(Address::getHost).isEqualTo(localAddress) }
            any {
                it.prop(Member::getAddress).prop(Address::getPort).isEqualTo(port1)
            }
            any {
                it.prop(Member::getAddress).prop(Address::getPort).isEqualTo(port2)
            }
        }
    }

    @Test
    fun `should refuse a member with another cluster name`() {
        // given
        val port1 = SocketUtils.findAvailableTcpPort()
        val firstMember = hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(port1))

        // when
        val port2 = SocketUtils.findAvailableTcpPort()
        val secondMember = hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(port2, "another-cluster"))

        // then
        assertThat(firstMember.cluster.members).all {
            hasSize(1)
            each { it.prop(Member::getAddress).prop(Address::getPort).isEqualTo(port1) }
        }
        assertThat(secondMember.cluster.members).all {
            hasSize(1)
            each { it.prop(Member::getAddress).prop(Address::getPort).isEqualTo(port2) }
        }
    }

    @Test
    fun `should refuse the Hazelcast clients`() {
        // given
        val port = SocketUtils.findAvailableTcpPort()
        hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(port))
        val clientConfig = ClientConfig().apply {
            clusterName = CLUSTER_NAME
            networkConfig.addAddress("${InetAddress.getLocalHost().hostAddress}:$port")
            connectionStrategyConfig.connectionRetryConfig.clusterConnectTimeoutMillis = 3000
        }

        // when + then
        assertThrows<IllegalStateException> {
            HazelcastClient.newHazelcastClient(clientConfig)
        }
    }

    @Test
    fun `should refuse to deserialize a class out of the allow list of the Java serialization`() {
        // given
        val member = hazelcastFactory.buildHazelcastInstance(tcpIpConfiguration(SocketUtils.findAvailableTcpPort()))
        val map = member.getMap<String, Any>("any-map")
        map["key"] = NotAllowedSerializable("any-value")

        // when + then
        assertThrows<HazelcastSerializationException> {
            map["key"]
        }
    }

    @Test
    fun `should start a single member for all the injection points`() {
        // when
        val instance = applicationContext.getBean(HazelcastInstance::class.java)

        // then
        assertThat(applicationContext.getBean(HazelcastInstance::class.java)).isSameInstanceAs(instance)
        assertThat(instance.cluster.members).hasSize(1)
    }

    private fun tcpIpConfiguration(port: Int, name: String = CLUSTER_NAME): HazelcastConfiguration = mockk {
        every { clusterName } returns name
        every { this@mockk.port } returns port
        every { interfaces } returns emptyList()
        every { scheduledExecutorService } returns mockk {
            every { statisticsEnabled } returns false
            every { poolSize } returns 2
            every { durability } returns 1
            every { capacity } returns 10
            every { capacityPolicy } returns ScheduledExecutorConfig.CapacityPolicy.PER_NODE
            every { mergePolicy } returns null
        }
        every { discoveryStrategy } returns HazelcastConfiguration.DiscoveryStrategy.TCP_IP_REDIS
        every { tcpIp } returns mockk {
            every { timeout } returns Duration.ofSeconds(10)
            every { connectionTimeout } returns Duration.ofSeconds(6)
        }
    }

    data class NotAllowedSerializable(val value: String) : Serializable

    private companion object {
        const val CLUSTER_REGISTRY = "hazelcast-cluster"

        const val CLUSTER_NAME = "qalipsis-test"
    }

}