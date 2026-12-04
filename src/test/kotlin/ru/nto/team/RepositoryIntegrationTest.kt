package ru.nto.team

import jakarta.persistence.EntityManager
import java.time.LocalDateTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
class RepositoryIntegrationTest @Autowired constructor(
    private val staff: StaffRepository,
    private val requests: PassRequestRepository,
    private val entityManager: EntityManager,
) {
    @Test
    fun `JPA metadata maps each request property to exactly one schema column`() {
        val factory = entityManager.entityManagerFactory.unwrap(org.hibernate.engine.spi.SessionFactoryImplementor::class.java)
        val mapping = factory.runtimeMetamodels.mappingMetamodel.getEntityDescriptor(PassRequest::class.java)
            as org.hibernate.persister.entity.AbstractEntityPersister
        assertThat(mapping.identifierColumnNames.toList()).containsExactly("id")
        val columns = mapping.propertyNames.flatMap { property ->
            val names = mapping.getPropertyColumnNames(property)
            assertThat(names).hasSize(1)
            names.toList()
        }
        assertThat(columns).containsExactlyInAnyOrder(
            "host_id", "full_name", "phone", "organization", "purpose", "valid_from", "valid_to",
            "status", "comment", "created_at", "updated_at",
        )
        assertThat(entityManager.metamodel.entity(PassRequest::class.java).getSingularAttribute("host").isAssociation).isTrue()
    }

    private val start = LocalDateTime.of(2030, 1, 15, 10, 0)

    private fun request(host: Staff, from: LocalDateTime = start, status: RequestStatus = RequestStatus.PENDING) =
        PassRequest(
            host = host, fullName = "Тестовый Гость", phone = "+79990000001",
            organization = "Тестовая организация", purpose = "Рабочая встреча",
            validFrom = from, validTo = from.plusHours(1), status = status,
            comment = null, createdAt = start.minusDays(1), updatedAt = start.minusDays(1),
        )

    @Test
    fun `persists every field and staff association after clearing persistence context`() {
        val host = staff.findByCode("1111")!!
        val hostId = host.id
        val saved = requests.saveAndFlush(request(host))
        val id = saved.id
        assertThat(id).isPositive()
        entityManager.clear()

        val actual = requests.findById(id).orElseThrow()
        assertThat(actual.host.id).isEqualTo(hostId)
        assertThat(actual.host.fullName).isEqualTo("Иванов Иван Иванович")
        assertThat(actual.fullName).isEqualTo("Тестовый Гость")
        assertThat(actual.phone).isEqualTo("+79990000001")
        assertThat(actual.organization).isEqualTo("Тестовая организация")
        assertThat(actual.purpose).isEqualTo("Рабочая встреча")
        assertThat(actual.validFrom).isEqualTo(start)
        assertThat(actual.validTo).isEqualTo(start.plusHours(1))
        assertThat(actual.status).isEqualTo(RequestStatus.PENDING)
        assertThat(actual.comment).isNull()
        assertThat(actual.createdAt).isEqualTo(start.minusDays(1))
        assertThat(actual.updatedAt).isEqualTo(start.minusDays(1))
    }

    @Test
    fun `queries respect ownership status sorting and strict overlap boundaries`() {
        val host = staff.saveAndFlush(Staff(code = "T9s1", fullName = "Тестовый сотрудник"))
        val other = staff.saveAndFlush(Staff(code = "T9s2", fullName = "Другой сотрудник"))
        val later = requests.saveAndFlush(request(host, start.plusHours(2)))
        val first = requests.saveAndFlush(request(host))
        val second = requests.saveAndFlush(request(host, status = RequestStatus.APPROVED))
        requests.saveAndFlush(request(other))
        entityManager.clear()

        assertThat(requests.findAllByHostIdOrderByValidFromAscIdAsc(host.id).map { it.id })
            .containsExactly(first.id, second.id, later.id)
        assertThat(requests.findAllByHostIdAndStatusOrderByValidFromAscIdAsc(host.id, RequestStatus.APPROVED).map { it.id })
            .containsExactly(second.id)
        assertThat(requests.findByIdAndHostId(first.id, other.id)).isNull()
        assertThat(requests.findByIdAndHostId(first.id, host.id)?.id).isEqualTo(first.id)
        val active = listOf(RequestStatus.PENDING, RequestStatus.APPROVED)
        assertThat(requests.existsOverlapping(host.id, first.phone, active, start.plusMinutes(30), start.plusHours(1))).isTrue()
        assertThat(requests.existsOverlapping(host.id, first.phone, active, start.plusHours(1), start.plusHours(2))).isFalse()
        assertThat(requests.existsOverlapping(host.id, "+79990000002", active, start, start.plusHours(1))).isFalse()
        assertThat(requests.existsOverlapping(host.id, first.phone, listOf(RequestStatus.CANCELLED), start, start.plusHours(1))).isFalse()
    }
}
