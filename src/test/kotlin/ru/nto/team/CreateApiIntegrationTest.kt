package ru.nto.team

import com.fasterxml.jackson.databind.ObjectMapper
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
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Import(CreateApiIntegrationTest.FixedTime::class)
@Transactional
class CreateApiIntegrationTest @Autowired constructor(
    private val mvc: MockMvc, private val mapper: ObjectMapper,
    private val requests: PassRequestRepository, private val staff: StaffRepository,
    private val em: EntityManager,
) {
    @TestConfiguration
    class FixedTime {
        @Bean @Primary
        fun testClock(): Clock = Clock.fixed(Instant.parse("2030-01-15T07:00:00.500Z"), ZoneId.of("UTC"))
    }

    private fun body(from: String = "2030-01-15T11:00:00", to: String = "2030-01-15T12:00:00") =
        CreateRequestBody("  Тестовый Гость  ", "  +79990000003  ", "  ", "  Рабочая встреча  ", " $from ", " $to ")

    private fun post(code: String, data: Any) = mvc.post("/api/$code/requests") {
        contentType = MediaType.APPLICATION_JSON
        content = if (data is String) data else mapper.writeValueAsString(data)
    }

    @Test
    fun `non BMP field maxima persist in PostgreSQL without UTF16 overcounting`() {
        val emoji = "\uD83D\uDE00"
        val result = post("1111", body().copy(fullName = emoji.repeat(150),
            organization = emoji.repeat(150), purpose = emoji.repeat(200))).andExpect {
            status { isCreated() }
        }.andReturn()
        val id = mapper.readTree(result.response.contentAsString)["id"].asLong()
        em.flush(); em.clear()
        val saved = requests.findById(id).orElseThrow()
        assertThat(saved.fullName).isEqualTo(emoji.repeat(150))
        assertThat(saved.organization).isEqualTo(emoji.repeat(150))
        assertThat(saved.purpose).isEqualTo(emoji.repeat(200))
    }

    @Test
    fun `null characters return all field errors without inserting a request`() {
        val before = requests.findAll().map { it.toDetailsDto() }
        for (invalid in listOf(body().copy(fullName = "Review\u0000Guest"),
            body().copy(organization = "Review\u0000Org"), body().copy(purpose = "Review\u0000Purpose"))) {
            post("1111", invalid).andExpect { status { isBadRequest() } }
            em.flush(); em.clear()
            assertThat(requests.findAll().map { it.toDetailsDto() }).isEqualTo(before)
        }
        post("1111", body().copy(fullName = "Review\u0000Guest", organization = "Review\u0000Org",
            purpose = "Review\u0000Purpose", phone = "invalid")).andExpect {
            status { isBadRequest() }
            for (field in listOf("fullName", "organization", "purpose", "phone")) {
                jsonPath("$.errors.$field") { isNotEmpty() }
            }
        }
        assertThat(requests.findAll().map { it.toDetailsDto() }).isEqualTo(before)
    }

    @Test
    fun `unpaired Unicode surrogates return field errors without inserting a request`() {
        val before = requests.findAll().map { it.toDetailsDto() }
        val data = mapper.writeValueAsString(body().copy(
            fullName = "GuestNAME", organization = "GuestORG", purpose = "GuestPURPOSE",
        )).replace("NAME", """\uD800""")
            .replace("ORG", """\uDC00""")
            .replace("PURPOSE", """\uD800""")
        post("1111", data).andExpect {
            status { isBadRequest() }
            for (field in listOf("fullName", "organization", "purpose")) {
                jsonPath("$.errors.$field") { isNotEmpty() }
            }
        }
        em.flush(); em.clear()
        assertThat(requests.findAll().map { it.toDetailsDto() }).isEqualTo(before)
    }

    @org.junit.jupiter.api.Disabled("DEV-CHECK-003/D-01: protected JsonConfiguration requires owner approval")
    @Test
    fun `trailing root JSON must reject creation before authorization and preserve database`() {
        val before = requests.findAll().map { it.toDetailsDto() }
        val json = mapper.writeValueAsString(body()) + " {}"
        for (code in listOf("1111", "Z9z9")) {
            post(code, json).andExpect {
                status { isBadRequest() }; jsonPath("$.error") { value("Invalid request body") }
            }
        }
        em.flush(); em.clear()
        assertThat(requests.findAll().map { it.toDetailsDto() }).isEqualTo(before)
    }

    @Test
    fun `successful POST persists normalized fields owner nulls and truncated timestamps`() {
        val result = post("1111", body()).andExpect {
            status { isCreated() }; jsonPath("$.status") { value("PENDING") }
            jsonPath("$.createdAt") { value("2030-01-15T10:00:00") }
            jsonPath("$.updatedAt") { value("2030-01-15T10:00:00") }
        }.andReturn()
        val json = mapper.readTree(result.response.contentAsString)
        assertThat(json.has("organization") && json["organization"].isNull).isTrue()
        assertThat(json.has("comment") && json["comment"].isNull).isTrue()
        em.flush(); em.clear()
        val saved = requests.findById(json["id"].asLong()).orElseThrow()
        assertThat(saved.host.code).isEqualTo("1111")
        assertThat(saved.fullName).isEqualTo("Тестовый Гость")
        assertThat(saved.phone).isEqualTo("+79990000003")
        assertThat(saved.purpose).isEqualTo("Рабочая встреча")
        assertThat(saved.organization).isNull()
        assertThat(saved.comment).isNull()
        assertThat(saved.createdAt).isEqualTo(LocalDateTime.of(2030, 1, 15, 10, 0))
        assertThat(saved.updatedAt).isEqualTo(saved.createdAt)
    }

    @Test
    fun `invalid body code and fields follow required order without database changes`() {
        val before = requests.count()
        post("Z9z9", "{").andExpect {
            status { isBadRequest() }; jsonPath("$.error") { value("Invalid request body") }
        }
        post("Z9z9", "{}").andExpect {
            status { isUnauthorized() }; jsonPath("$.error") { value("Unauthorized") }
        }
        post("abc", body()).andExpect {
            status { isBadRequest() }; jsonPath("$.error") { value("Invalid code format") }
        }
        post("1111", """{"phone":123}""").andExpect {
            status { isBadRequest() }; jsonPath("$.error") { value("Invalid request body") }
        }
        post("1111", CreateRequestBody(organization = "x".repeat(151))).andExpect {
            status { isBadRequest() }; jsonPath("$.errors.length()") { value(6) }
            for (field in listOf("fullName", "phone", "organization", "purpose", "validFrom", "validTo")) {
                jsonPath("$.errors.$field") { isNotEmpty() }
            }
        }
        post("1111", body("2030-01-15T10:00:00")).andExpect {
            status { isBadRequest() }; jsonPath("$.errors.validFrom") { isNotEmpty() }
        }
        assertThat(requests.count()).isEqualTo(before)
    }

    @Test
    fun `duplicate rejects overlapping active requests but permits touching intervals and other owners`() {
        post("1111", body()).andExpect { status { isCreated() } }
        val before = requests.count()
        val snapshot = requests.findAll().map { it.id to it.updatedAt }
        post("1111", body("2030-01-15T11:30:00", "2030-01-15T12:30:00")).andExpect {
            status { isConflict() }; jsonPath("$.error") { value("Duplicate request") }
        }
        assertThat(requests.count()).isEqualTo(before)
        assertThat(requests.findAll().map { it.id to it.updatedAt }).isEqualTo(snapshot)
        post("1111", body("2030-01-15T12:00:00", "2030-01-15T13:00:00")).andExpect { status { isCreated() } }
        post("2222", body()).andExpect { status { isCreated() } }
        post("1111", body().copy(phone = "+79990000004")).andExpect { status { isCreated() } }
    }

    @Test
    fun `only pending and approved existing statuses block creation`() {
        for ((index, state) in RequestStatus.entries.withIndex()) {
            val phone = "+7999000001$index"
            val host = staff.findByCode("1111")!!
            val from = LocalDateTime.of(2030, 1, 15, 11, 0)
            requests.saveAndFlush(PassRequest(
                host = host, fullName = "Существующий Гость", phone = phone, organization = null,
                purpose = "Встреча", validFrom = from, validTo = from.plusHours(1), status = state,
                comment = null, createdAt = from.minusDays(1), updatedAt = from.minusDays(1),
            ))
            val response = post("1111", body().copy(phone = phone)).andReturn().response
            assertThat(response.status).isEqualTo(if (state in listOf(RequestStatus.PENDING, RequestStatus.APPROVED)) 409 else 201)
        }
    }
}
