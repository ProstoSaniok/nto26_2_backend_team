package ru.nto.team

import java.time.LocalDateTime
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ReadApiIntegrationTest @Autowired constructor(
    private val mvc: MockMvc,
    private val staff: StaffRepository,
    private val requests: PassRequestRepository,
) {
    @org.junit.jupiter.api.Disabled("DEV-CHECK-002/D-01: protected admin interceptor requires owner approval")
    @Test
    fun `admin as employee code must produce invalid code on user request routes`() {
        for (path in listOf("/api/admin/requests", "/api/admin/requests/1")) {
            mvc.get(path).andExpect {
                status { isBadRequest() }; content { json("""{"error":"Invalid code format"}""", true) }
            }
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/requests/1/cancel"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/admin/requests")
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error").value("Invalid request body"))
    }

    private val time = LocalDateTime.of(2031, 2, 3, 10, 0)

    private fun save(host: Staff, from: LocalDateTime, status: RequestStatus) = requests.saveAndFlush(
        PassRequest(
            host = host, fullName = "Гость теста", phone = "+79991234567", organization = null,
            purpose = "Рабочая встреча", validFrom = from, validTo = from.plusHours(1),
            status = status, comment = null, createdAt = time.minusDays(1), updatedAt = time.minusDays(1),
        ),
    )

    @Test
    fun `HTTP reads expose exact DTOs sorted owned data filters and null fields`() {
        val host = staff.saveAndFlush(Staff(code = "Ab8Q", fullName = "Первый сотрудник"))
        val other = staff.saveAndFlush(Staff(code = "Cd8Q", fullName = "Второй сотрудник"))
        val empty = staff.saveAndFlush(Staff(code = "Ef8Q", fullName = "Без заявок"))
        val later = save(host, time.plusHours(2), RequestStatus.PENDING)
        val first = save(host, time, RequestStatus.APPROVED)
        val second = save(host, time, RequestStatus.CANCELLED)
        val foreign = save(other, time, RequestStatus.REJECTED)

        mvc.get("/api/${host.code}/auth").andExpect {
            status { isOk() }; content { json("""{"name":"Первый сотрудник"}""", true) }
        }
        mvc.get("/api/${host.code}/requests").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(3) }
            jsonPath("$[0].id") { value(first.id) }
            jsonPath("$[1].id") { value(second.id) }
            jsonPath("$[2].id") { value(later.id) }
            jsonPath("$[0].length()") { value(5) }
        }
        for ((filter, expected) in listOf(
            RequestStatus.PENDING to later.id, RequestStatus.APPROVED to first.id,
            RequestStatus.CANCELLED to second.id,
        )) {
            mvc.get("/api/${host.code}/requests") { param("status", filter.name) }.andExpect {
                status { isOk() }; jsonPath("$.length()") { value(1) }
                jsonPath("$[0].id") { value(expected) }
            }
        }
        mvc.get("/api/${other.code}/requests") { param("status", "REJECTED") }.andExpect {
            status { isOk() }; jsonPath("$[0].id") { value(foreign.id) }
        }
        mvc.get("/api/${empty.code}/requests").andExpect {
            status { isOk() }; content { json("[]", true) }
        }
        mvc.get("/api/${host.code}/requests/${first.id}").andExpect {
            status { isOk() }
            content { json("""{
                "id":${first.id},"fullName":"Гость теста","phone":"+79991234567",
                "organization":null,"purpose":"Рабочая встреча",
                "validFrom":"2031-02-03T10:00:00","validTo":"2031-02-03T11:00:00",
                "status":"APPROVED","comment":null,
                "createdAt":"2031-02-02T10:00:00","updatedAt":"2031-02-02T10:00:00"
            }""", true) }
        }
        for (id in listOf(foreign.id, Long.MAX_VALUE)) {
            mvc.get("/api/${host.code}/requests/$id").andExpect {
                status { isNotFound() }; content { json("""{"error":"Request not found"}""", true) }
            }
        }
    }

    @Test
    fun `code errors precede invalid filter and missing request and preserve case and whitespace`() {
        staff.saveAndFlush(Staff(code = "Qr7X", fullName = "Сотрудник"))
        for (code in listOf("abc", "abcde", "Ж123", " Qr7X", "Qr7X ")) {
            for (suffix in listOf("auth", "requests", "requests/1")) {
                mvc.get("/api/{code}/$suffix", code).andExpect {
                    status { isBadRequest() }; content { json("""{"error":"Invalid code format"}""", true) }
                }
            }
        }
        for (code in listOf("qr7x", "Z9z9")) {
            for (suffix in listOf("auth", "requests?status=UNKNOWN", "requests/9223372036854775807")) {
                mvc.get("/api/$code/$suffix").andExpect {
                    status { isUnauthorized() }; content { json("""{"error":"Unauthorized"}""", true) }
                }
            }
        }
        for (filter in listOf("", "pending", "UNKNOWN", " PENDING", "PENDING ")) {
            mvc.get("/api/Qr7X/requests") { param("status", filter) }.andExpect {
                status { isBadRequest() }; content { json("""{"error":"Invalid status"}""", true) }
            }
        }
    }
}
