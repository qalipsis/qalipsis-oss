package io.qalipsis.core.head.campaign.states

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isTrue
import com.hazelcast.core.HazelcastInstance
import io.micronaut.context.annotation.Property
import io.micronaut.test.annotation.MockBean
import io.micronaut.test.extensions.junit5.annotation.MicronautTest
import io.mockk.coEvery
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.mockk
import io.qalipsis.core.configuration.ExecutionEnvironments
import io.qalipsis.core.feedbacks.CampaignManagementFeedback
import io.qalipsis.core.feedbacks.Feedback
import io.qalipsis.core.head.communication.HeadChannel
import io.qalipsis.core.head.configuration.HeadConfiguration
import io.qalipsis.core.serialization.ControlPlaneSerializer
import io.qalipsis.test.mockk.WithMockk
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@WithMockk
@MicronautTest(environments = [ExecutionEnvironments.HEAD], startApplication = false)
@Property(name = "hazelcast.discovery-strategy", value = "NONE")
@Property(name = "hazelcast.scheduled-executor-service.capacity", value = "2")
internal class DistributedDelayedFeedbackManagerIntegrationTest {

    @MockK
    lateinit var headChannel: HeadChannel

    // Relaxed, since Micronaut binds the configuration properties to the replacing bean.
    @RelaxedMockK
    lateinit var configuration: HeadConfiguration

    @MockK
    lateinit var serializer: ControlPlaneSerializer

    @Inject
    lateinit var hazelcastInstance: HazelcastInstance

    @Inject
    lateinit var distributedDelayedFeedbackManager: DistributedDelayedFeedbackManager

    @MockBean(HeadChannel::class)
    fun headChannel() = headChannel

    @MockBean(HeadConfiguration::class)
    fun configuration() = configuration

    @MockBean(ControlPlaneSerializer::class)
    fun serializer() = serializer

    @Test
    fun `should publish the feedback after a delay`() {
        // given
        every { configuration.campaignCancellationStateGracePeriod } returns Duration.ofMillis(1200)
        val latch = CountDownLatch(1)
        coEvery { headChannel.publishFeedback(any(), any(), any()) } answers { latch.countDown() }
        val serializedFeedback = "My-feedback".encodeToByteArray()
        every { serializer.serialize(any<Feedback>()) } returns serializedFeedback
        val feedback = mockk<Feedback>(moreInterfaces = arrayOf(CampaignManagementFeedback::class)) {
            every { (this@mockk as CampaignManagementFeedback).campaignKey } returns "my-campaign"
        }

        // when
        val beforeCall = Instant.now()
        distributedDelayedFeedbackManager.scheduleCancellation("the-channel", feedback)

        // then
        latch.await()
        assertThat(Duration.between(beforeCall, Instant.now())).isGreaterThanOrEqualTo(Duration.ofSeconds(1))
        coVerifyOrder {
            serializer.serialize(refEq(feedback))
            headChannel.publishFeedback("the-channel", "my-campaign", eq(serializedFeedback))
        }
    }

    @Test
    fun `should publish more feedbacks over time than the capacity of the scheduled executor`() {
        // given
        val publishedCampaigns = mutableListOf<String>()
        var latch = CountDownLatch(1)
        coEvery { headChannel.publishFeedback(any(), any(), any()) } answers {
            publishedCampaigns += secondArg<String>()
            latch.countDown()
        }
        every { serializer.serialize(any<Feedback>()) } returns "My-feedback".encodeToByteArray()

        // when
        val campaignKeys = (1..FEEDBACKS_COUNT).map { "campaign-$it" }
        campaignKeys.forEach { campaignKey ->
            latch = CountDownLatch(1)
            val feedback = mockk<Feedback>(moreInterfaces = arrayOf(CampaignManagementFeedback::class)) {
                every { (this@mockk as CampaignManagementFeedback).campaignKey } returns campaignKey
            }
            distributedDelayedFeedbackManager.scheduleCancellation("the-channel", feedback, Duration.ZERO)
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue()
        }

        // then
        assertThat(publishedCampaigns).isEqualTo(campaignKeys)
    }

    private companion object {

        /**
         * Three times the capacity of the scheduled executor configured for the test.
         */
        const val FEEDBACKS_COUNT = 6
    }
}
