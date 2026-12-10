package ru.nto.team

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

data class ValidatedRequest(
    val fullName: String, val phone: String, val organization: String?, val purpose: String,
    val validFrom: LocalDateTime, val validTo: LocalDateTime,
)

object RequestValidation {
    private fun String.characterCount(): Int = codePointCount(0, length)

    private fun String.storageError(): String? = when {
        '\u0000' in this -> "Поле содержит недопустимый нулевой символ"
        codePoints().anyMatch { it in 0xD800..0xDFFF } -> "Поле содержит непарный суррогат Unicode"
        else -> null
    }

    fun decision(body: DecisionBody): Pair<RequestStatus, String?> {
        val errors = linkedMapOf<String, String>()
        val status = when (body.status?.trim()) {
            "APPROVED" -> RequestStatus.APPROVED
            "REJECTED" -> RequestStatus.REJECTED
            else -> null
        }
        val comment = body.comment?.trim()
        if (status == null) errors["status"] = "Допустимы APPROVED и REJECTED"
        if (status == RequestStatus.REJECTED && (comment == null || comment.characterCount() !in 1..500)) {
            errors["comment"] = "Для отклонения нужен комментарий от 1 до 500 символов"
        }
        if (status == RequestStatus.REJECTED) {
            comment?.storageError()?.let { errors["comment"] = it }
        }
        if (errors.isNotEmpty()) throw FieldValidationException(errors)
        return status!! to if (status == RequestStatus.REJECTED) comment else null
    }

    private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT)
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}")
    private val phonePattern = Regex("\\+7[0-9]{10}")

    fun create(body: CreateRequestBody, now: LocalDateTime): ValidatedRequest {
        val errors = linkedMapOf<String, String>()
        val name = body.fullName?.trim().orEmpty()
        val phone = body.phone?.trim().orEmpty()
        val organization = body.organization?.trim()?.takeIf { it.isNotEmpty() }
        val purpose = body.purpose?.trim().orEmpty()
        if (name.characterCount() !in 5..150) errors["fullName"] = "ФИО должно содержать от 5 до 150 символов"
        if (!phonePattern.matches(phone)) errors["phone"] = "Телефон должен содержать +7 и десять цифр"
        if (organization != null && organization.characterCount() > 150) errors["organization"] = "Не более 150 символов"
        if (purpose.characterCount() !in 5..200) errors["purpose"] = "Цель должна содержать от 5 до 200 символов"
        for ((field, value) in listOf("fullName" to name, "organization" to organization, "purpose" to purpose)) {
            value?.storageError()?.let { errors[field] = it }
        }

        fun parse(value: String?, field: String): LocalDateTime? {
            val text = value?.trim().orEmpty()
            val parsed = if (!datePattern.matches(text)) null else try {
                LocalDateTime.parse(text, format)
            } catch (_: DateTimeParseException) { null }
            if (parsed == null) errors[field] = "Ожидается существующая дата в формате yyyy-MM-dd'T'HH:mm:ss"
            return parsed
        }
        val from = parse(body.validFrom, "validFrom")
        val to = parse(body.validTo, "validTo")
        if (from != null && from.isBefore(now)) errors["validFrom"] = "Начало визита уже прошло"
        if (from != null && to != null && (to <= from || to.toLocalDate() != from.toLocalDate())) {
            errors["validTo"] = "Окончание должно быть позже начала в тот же день"
        }
        if (errors.isNotEmpty()) throw FieldValidationException(errors)
        return ValidatedRequest(name, phone, organization, purpose, from!!, to!!)
    }
}
