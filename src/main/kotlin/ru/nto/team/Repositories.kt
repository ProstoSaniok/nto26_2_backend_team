package ru.nto.team

import java.time.LocalDateTime
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface StaffRepository : JpaRepository<Staff, Long> {
    fun findByCode(code: String): Staff?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Staff s where s.id = :id")
    fun lockById(@Param("id") id: Long): Staff?
}

interface PassRequestRepository : JpaRepository<PassRequest, Long> {
    fun findAllByHostIdOrderByValidFromAscIdAsc(hostId: Long): List<PassRequest>
    fun findAllByHostIdAndStatusOrderByValidFromAscIdAsc(hostId: Long, status: RequestStatus): List<PassRequest>
    fun findByIdAndHostId(id: Long, hostId: Long): PassRequest?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PassRequest r where r.id = :id and r.host.id = :hostId")
    fun lockByIdAndHostId(@Param("id") id: Long, @Param("hostId") hostId: Long): PassRequest?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PassRequest r where r.id = :id")
    fun lockById(@Param("id") id: Long): PassRequest?

    @Query("""
        select (count(r) > 0) from PassRequest r
        where r.host.id = :hostId and r.phone = :phone and r.status in :statuses
          and r.validFrom < :validTo and r.validTo > :validFrom
    """)
    fun existsOverlapping(
        @Param("hostId") hostId: Long,
        @Param("phone") phone: String,
        @Param("statuses") statuses: Collection<RequestStatus>,
        @Param("validFrom") validFrom: LocalDateTime,
        @Param("validTo") validTo: LocalDateTime,
    ): Boolean
}
