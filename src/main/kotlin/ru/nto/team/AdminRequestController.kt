package ru.nto.team

import org.springframework.web.bind.annotation.*

// TODO: decision behavior. The admin-key check is already protected infrastructure.
@RestController
class AdminRequestController(private val service: RequestService, private val bodies: StrictRequestBody) {
    @PatchMapping("/api/admin/requests/{id}")
    fun decide(@PathVariable id: Long, @RequestBody body: String) =
        service.decide(id, bodies.parse(body, DecisionBody::class.java))
}
