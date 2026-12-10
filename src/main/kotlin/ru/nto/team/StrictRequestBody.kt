package ru.nto.team

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.stereotype.Component

@Component
class StrictRequestBody(private val mapper: ObjectMapper) {
    fun <T : Any> parse(json: String, type: Class<T>): T = try {
        mapper.readerFor(type)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .readValue<T>(json) ?: throw ApiException(400, "Invalid request body")
    } catch (error: JsonProcessingException) {
        throw ApiException(400, "Invalid request body")
    }
}
