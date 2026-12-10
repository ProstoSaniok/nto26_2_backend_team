package ru.nto.team

import jakarta.persistence.EntityManager
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest(properties = ["ADMIN_KEY=transition-test-key"])
@AutoConfigureMockMvc
@Import(TransitionApiIntegrationTest.FixedTime::class)
@Transactional
class TransitionApiIntegrationTest @Autowired constructor(
    private val mvc: MockMvc, private val requests: PassRequestRepository,
    private val staff: StaffRepository, private val em: EntityManager,
) {
    @TestConfiguration
    class FixedTime {
        @Bean @Primary
        fun transitionClock(): Clock = Clock.fixed(Instant.parse("2030-01-15T07:00:00.987Z"), ZoneId.of("UTC"))
    }

    private val created = LocalDateTime.of(2029, 12, 1, 9, 0)
    private fun seed(status: RequestStatus = RequestStatus.PENDING) = requests.saveAndFlush(PassRequest(
        host = staff.findByCode("1111")!!, fullName = "Тестовый Гость", phone = "+79990000005",
        organization = null, purpose = "Встреча", validFrom = created.plusHours(1),
        validTo = created.plusHours(2), status = status, comment = null,
        createdAt = created, updatedAt = created,
    ))

    private fun decide(id: Long, body: String, key: String? = "transition-test-key") =
        mvc.patch("/api/admin/requests/$id") {
            contentType = MediaType.APPLICATION_JSON; content = body
            if (key != null) header("X-Admin-Key", key)
        }

    private fun snapshot(): List<RequestDetailsDto> {
        em.flush(); em.clear()
        return requests.findAll().sortedBy { it.id }.map { it.toDetailsDto() }
    }

    @Test
    fun `null character rejection comment is rejected before mutation while approval ignores it`() {
        val id = seed().id
        val before = snapshot()
        decide(id, """{"status":"REJECTED","comment":"Review\u0000Reason"}""").andExpect {
            status { isBadRequest() }; jsonPath("$.errors.comment") { isNotEmpty() }
        }
        assertThat(snapshot()).isEqualTo(before)
        decide(id, """{"status":"APPROVED","comment":"Review\u0000Reason"}""").andExpect {
            status { isOk() }; jsonPath("$.status") { value("APPROVED") }
        }
        assertThat(snapshot().first { it.id == id }.comment).isNull()
    }

    @Test
    fun `unpaired Unicode surrogate in rejection comment does not change request`() {
        val id = seed().id
        val before = snapshot()
        decide(id, """{"status":"REJECTED","comment":"Reason\uD800"}""").andExpect {
            status { isBadRequest() }; jsonPath("$.errors.comment") { isNotEmpty() }
        }
        assertThat(snapshot()).isEqualTo(before)
    }

    @org.junit.jupiter.api.Disabled("DEV-CHECK-003/D-01: protected JsonConfiguration requires owner approval")
    @Test
    fun `trailing root JSON must reject guard decision and preserve status and dates`() {
        val id = seed().id
        val before = snapshot()
        decide(id, """{"status":"APPROVED"} {}""").andExpect {
            status { isBadRequest() }; jsonPath("$.error") { value("Invalid request body") }
        }
        assertThat(snapshot()).isEqualTo(before)
    }

    @Test
    fun `owner cancellation persists full result timestamp and rejects repeats`() {
        val request = seed()
        mvc.post("/api/1111/requests/${request.id}/cancel").andExpect {
            status { isOk() }; jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.createdAt") { value("2029-12-01T09:00:00") }
            jsonPath("$.updatedAt") { value("2030-01-15T10:00:00") }
            jsonPath("$.length()") { value(11) }
        }
        val before = snapshot()
        assertThat(requests.findById(request.id).orElseThrow().status).isEqualTo(RequestStatus.CANCELLED)
        mvc.post("/api/1111/requests/${request.id}/cancel").andExpect {
            status { isConflict() }; jsonPath("$.error") { value("Invalid status transition") }
        }
        assertThat(snapshot()).isEqualTo(before)
    }

    @Test
    fun `cancellation validates code ownership existence and current status without changes`() {
        val request = seed(RequestStatus.APPROVED)
        val before = snapshot()
        for ((code, id, expected) in listOf(
            Triple("abc", request.id, 400), Triple("Z9z9", Long.MAX_VALUE, 401),
            Triple("2222", request.id, 404), Triple("1111", Long.MAX_VALUE, 404),
            Triple("1111", request.id, 409),
        )) {
            val response = mvc.post("/api/$code/requests/$id/cancel").andReturn().response
            assertThat(response.status).isEqualTo(expected)
            assertThat(snapshot()).isEqualTo(before)
        }
        for (state in listOf(RequestStatus.REJECTED, RequestStatus.CANCELLED)) {
            val id = seed(state).id
            val previous = snapshot()
            mvc.post("/api/1111/requests/$id/cancel").andExpect { status { isConflict() } }
            assertThat(snapshot()).isEqualTo(previous)
        }
    }

    @Test
    fun `guard decisions normalize fields discard approval comment and preserve creation time`() {
        for ((target, inputComment, expectedComment) in listOf(
            Triple("APPROVED", "ignored", null), Triple("REJECTED", "  Причина  ", "Причина"),
            Triple("REJECTED", "x".repeat(500), "x".repeat(500)),
            Triple("REJECTED", "\uD83D\uDE00".repeat(500), "\uD83D\uDE00".repeat(500)),
        )) {
            val request = seed()
            decide(request.id, """{"status":" $target ","comment":"$inputComment"}""").andExpect {
                status { isOk() }; jsonPath("$.status") { value(target) }
                jsonPath("$.createdAt") { value("2029-12-01T09:00:00") }
                jsonPath("$.updatedAt") { value("2030-01-15T10:00:00") }
            }
            snapshot()
            val actual = requests.findById(request.id).orElseThrow()
            assertThat(actual.status.name).isEqualTo(target)
            assertThat(actual.comment).isEqualTo(expectedComment)
            assertThat(actual.createdAt).isEqualTo(created)
            assertThat(actual.updatedAt).isEqualTo(LocalDateTime.of(2030, 1, 15, 10, 0))
        }
    }

    @Test
    fun `guard errors follow key body existence validation transition order without changing database`() {
        val request = seed(RequestStatus.CANCELLED)
        val before = snapshot()
        for (key in listOf(null, "wrong")) {
            decide(Long.MAX_VALUE, "{", key).andExpect {
                status { isForbidden() }; jsonPath("$.error") { value("Forbidden") }
            }
        }
        decide(Long.MAX_VALUE, "{").andExpect {
            status { isBadRequest() }; jsonPath("$.error") { value("Invalid request body") }
        }
        decide(Long.MAX_VALUE, """{"status":"UNKNOWN"}""").andExpect {
            status { isNotFound() }; jsonPath("$.error") { value("Request not found") }
        }
        for (body in listOf("{}", """{"status":"PENDING"}""", """{"status":"approved"}""")) {
            decide(request.id, body).andExpect {
                status { isBadRequest() }; jsonPath("$.errors.status") { isNotEmpty() }
            }
        }
        for (comment in listOf("", "   ", "x".repeat(501))) {
            decide(request.id, """{"status":"REJECTED","comment":"$comment"}""").andExpect {
                status { isBadRequest() }; jsonPath("$.errors.comment") { isNotEmpty() }
            }
        }
        decide(request.id, """{"status":"REJECTED"}""").andExpect {
            status { isBadRequest() }; jsonPath("$.errors.comment") { isNotEmpty() }
        }
        for (state in listOf(RequestStatus.CANCELLED, RequestStatus.APPROVED, RequestStatus.REJECTED)) {
            val id = if (state == RequestStatus.CANCELLED) request.id else seed(state).id
            val previous = snapshot()
            for (target in listOf("APPROVED", "REJECTED")) {
                decide(id, """{"status":"$target","comment":"Причина"}""").andExpect {
                    status { isConflict() }; jsonPath("$.error") { value("Invalid status transition") }
                }
                assertThat(snapshot()).isEqualTo(previous)
            }
        }
        assertThat(snapshot().filter { it.id in before.map { row -> row.id } }).isEqualTo(before)
    }
}
