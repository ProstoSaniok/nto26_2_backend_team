package ru.nto.team

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

class ApiException(val status: Int, message: String) : RuntimeException(message)
class FieldValidationException(val errors: Map<String, String>) : RuntimeException("Invalid request fields")

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(ApiException::class)
    fun domainError(error: ApiException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(error.status).body(mapOf("error" to error.message!!))

    @ExceptionHandler(FieldValidationException::class)
    fun validationError(error: FieldValidationException): ResponseEntity<Map<String, Map<String, String>>> =
        ResponseEntity.badRequest().body(mapOf("errors" to error.errors))
}
