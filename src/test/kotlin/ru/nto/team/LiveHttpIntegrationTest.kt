package ru.nto.team

import com.fasterxml.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.http.*
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["ADMIN_KEY=final-test-key"])
class LiveHttpIntegrationTest @Autowired constructor(
    private val http: TestRestTemplate, private val jdbc: JdbcTemplate,
) {
    @Test
    fun `committed HTTP lifecycle and direct PostgreSQL changes are visible across requests`() {
        http.restTemplate.requestFactory = org.springframework.http.client.JdkClientHttpRequestFactory()
        val code = "F5qX"
        val hostId = jdbc.queryForObject(
            "insert into staff(code,full_name) values (?,?) returning id", Long::class.java, code, "Итоговый сотрудник",
        )!!
        val from = LocalDateTime.now(ZoneId.of("Europe/Moscow")).plusDays(2)
            .withHour(10).withMinute(0).withSecond(0).truncatedTo(ChronoUnit.SECONDS)
        fun createBody(phone: String) = mapOf(
            "fullName" to "Итоговый Гость", "phone" to phone, "purpose" to "Рабочая встреча",
            "validFrom" to from.format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")),
            "validTo" to from.plusHours(1).format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")),
        )
        fun snapshot() = jdbc.queryForList("select * from pass_request where host_id=? order by id", hostId)
        try {
            val profile = http.getForEntity("/api/$code/auth", JsonNode::class.java)
            assertThat(profile.statusCode.value()).isEqualTo(200)
            assertThat(profile.body!!["name"].asText()).isEqualTo("Итоговый сотрудник")
            val created = http.postForEntity("/api/$code/requests", createBody("+79990000006"), JsonNode::class.java)
            assertThat(created.statusCode.value()).isEqualTo(201)
            val id = created.body!!["id"].asLong()
            assertThat(created.body!!.size()).isEqualTo(11)
            assertThat(created.body!!["organization"].isNull).isTrue()
            assertThat(snapshot()).hasSize(1)
            assertThat(snapshot()[0]["status"]).isEqualTo("PENDING")
            val beforeError = snapshot()
            val duplicate = http.postForEntity("/api/$code/requests", createBody("+79990000006"), JsonNode::class.java)
            assertThat(duplicate.statusCode.value()).isEqualTo(409)
            assertThat(snapshot()).isEqualTo(beforeError)

            val headers = HttpHeaders().apply { set("X-Admin-Key", "final-test-key") }
            val decision = http.exchange("/api/admin/requests/$id", HttpMethod.PATCH,
                HttpEntity(mapOf("status" to "REJECTED", "comment" to "  Причина  "), headers), JsonNode::class.java)
            assertThat(decision.statusCode.value()).isEqualTo(200)
            assertThat(snapshot()[0]["comment"]).isEqualTo("Причина")
            assertThat(snapshot()[0]["created_at"]).isEqualTo(beforeError[0]["created_at"])
            val rejected = snapshot()
            assertThat(http.postForEntity("/api/$code/requests/$id/cancel", null, JsonNode::class.java).statusCode.value()).isEqualTo(409)
            assertThat(snapshot()).isEqualTo(rejected)

            jdbc.update("update pass_request set status='APPROVED',comment=null where id=?", id)
            assertThat(http.getForObject("/api/$code/requests/$id", JsonNode::class.java)!!["status"].asText()).isEqualTo("APPROVED")
            assertThat(http.getForObject("/api/$code/requests?status=APPROVED", JsonNode::class.java)!!.size()).isEqualTo(1)
            assertThat(http.getForObject("/api/$code/requests?status=PENDING", JsonNode::class.java)!!.size()).isZero()

            val second = http.postForEntity("/api/$code/requests", createBody("+79990000007"), JsonNode::class.java)
            assertThat(second.statusCode.value()).isEqualTo(201)
            val secondId = second.body!!["id"].asLong()
            assertThat(http.postForEntity("/api/$code/requests/$secondId/cancel", null, JsonNode::class.java).statusCode.value()).isEqualTo(200)
            assertThat(snapshot().first { (it["id"] as Number).toLong() == secondId }["status"]).isEqualTo("CANCELLED")
            val beforeUnauthorized = snapshot()
            assertThat(http.postForEntity("/api/Z9z9/requests", createBody("+79990000008"), JsonNode::class.java).statusCode.value()).isEqualTo(401)
            assertThat(http.postForEntity("/api/Z9z9/requests/$id/cancel", null, JsonNode::class.java).statusCode.value()).isEqualTo(401)
            assertThat(snapshot()).isEqualTo(beforeUnauthorized)
        } finally {
            jdbc.update("delete from pass_request where host_id=?", hostId)
            jdbc.update("delete from staff where id=?", hostId)
        }
    }
}
