package ru.nto.team

import java.time.LocalDateTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class RequestValidationTest {
    @Test
    fun `Unicode code point boundaries apply to every text field and rejection comment`() {
        val symbol = "\uD83D\uDE00"
        RequestValidation.create(valid.copy(fullName = symbol.repeat(5), purpose = symbol.repeat(5)), now)
        for (body in listOf(valid.copy(fullName = symbol.repeat(4)), valid.copy(purpose = symbol.repeat(4)),
            valid.copy(fullName = symbol.repeat(151)), valid.copy(organization = symbol.repeat(151)),
            valid.copy(purpose = symbol.repeat(201)))) {
            assertThrows(FieldValidationException::class.java) { RequestValidation.create(body, now) }
        }
        RequestValidation.decision(DecisionBody("REJECTED", symbol))
        RequestValidation.decision(DecisionBody("REJECTED", symbol.repeat(500)))
        assertThrows(FieldValidationException::class.java) {
            RequestValidation.decision(DecisionBody("REJECTED", symbol.repeat(501)))
        }
    }

    private val now = LocalDateTime.of(2030, 1, 15, 10, 0)
    private val valid = CreateRequestBody("Гость Теста", "+79990000000", null, "Встреча", "2030-01-15T10:00:00", "2030-01-15T11:00:00")

    @Test
    fun `time comparison keeps fractional precision and allows exact equality`() {
        assertThat(RequestValidation.create(valid, now).validFrom).isEqualTo(now)
        val error = assertThrows(FieldValidationException::class.java) { RequestValidation.create(valid, now.plusNanos(1)) }
        assertThat(error.errors).containsKey("validFrom")
        assertThat(RequestValidation.create(valid.copy(validFrom = "2030-01-15T10:00:01"), now.plusNanos(500000000)).validFrom)
            .isEqualTo(now.plusSeconds(1))
    }

    @Test
    fun `dates require exact format real calendar dates and same day positive interval`() {
        for (text in listOf("2030-02-29T10:00:00", "2030-01-15T24:00:00", "2030-1-15T10:00:00",
            "2030-01-15T10:00", "2030-01-15T10:00:00.000", "2030-01-15T10:00:00Z")) {
            assertThat(assertThrows(FieldValidationException::class.java) {
                RequestValidation.create(valid.copy(validFrom = text), now)
            }.errors).containsKey("validFrom")
        }
        for (text in listOf("2030-01-15T10:00:00", "2030-01-15T09:00:00", "2030-01-16T11:00:00")) {
            assertThat(assertThrows(FieldValidationException::class.java) {
                RequestValidation.create(valid.copy(validTo = text), now)
            }.errors).containsKey("validTo")
        }
    }

    @Test
    fun `normalization optional organization and field length boundaries`() {
        for (organization in listOf(null, "", "  ")) {
            assertThat(RequestValidation.create(valid.copy(organization = organization), now).organization).isNull()
        }
        RequestValidation.create(valid.copy(fullName = "x".repeat(150), purpose = "x".repeat(200), organization = "x".repeat(150)), now)
        for (body in listOf(valid.copy(fullName = "1234"), valid.copy(fullName = "x".repeat(151)),
            valid.copy(purpose = "1234"), valid.copy(purpose = "x".repeat(201)),
            valid.copy(phone = "+7 9990000000"), valid.copy(phone = "+7９９９０００００００"))) {
            assertThrows(FieldValidationException::class.java) { RequestValidation.create(body, now) }
        }
    }
}
