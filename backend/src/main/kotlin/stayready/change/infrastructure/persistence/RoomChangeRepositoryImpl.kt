package stayready.change.infrastructure.persistence

import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import stayready.change.application.event.RoomChangeSavedEvent
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeRepository

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RoomChangeRepositoryImpl(
    private val em: EntityManager,
    private val events: ApplicationEventPublisher,
) : RoomChangeRepository {
    @Transactional
    override fun findRoomChanges(
        property: String,
        reservation: String,
    ): List<RoomChange> =
        em
            .createQuery(
                "select c from RoomChangeEntity c where c.property = :property and c.reservation = :reservation order by c.id",
                RoomChangeEntity::class.java,
            ).setParameter("property", property)
            .setParameter("reservation", reservation)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .resultList
            .map(RoomChangeMapper::toDomain)

    @Transactional
    override fun findRoomChangeById(
        property: String,
        reservation: String,
        changeId: String,
    ): RoomChange? =
        em
            .createQuery(
                "select c from RoomChangeEntity c where c.property = :property and c.reservation = :reservation and c.id = :changeId",
                RoomChangeEntity::class.java,
            ).setParameter("property", property)
            .setParameter("reservation", reservation)
            .setParameter("changeId", changeId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .resultList
            .singleOrNull()
            ?.let(RoomChangeMapper::toDomain)

    @Transactional
    override fun existsRoomChangeByProblemId(
        property: String,
        reservation: String,
        problemId: String,
    ): Boolean =
        em
            .createQuery(
                "select c from RoomChangeEntity c where c.property = :property and c.reservation = :reservation and c.problemId = :problemId",
                RoomChangeEntity::class.java,
            ).setParameter("property", property)
            .setParameter("reservation", reservation)
            .setParameter("problemId", problemId)
            .setLockMode(LockModeType.PESSIMISTIC_WRITE)
            .resultList
            .isNotEmpty()

    @Transactional
    override fun saveRoomChange(change: RoomChange): RoomChange {
        val entity = RoomChangeMapper.toEntity(change)
        val managed = if (entity.version == null) entity.also { em.persist(it) } else em.merge(entity)
        change.newApproval?.let { em.persist(RoomChangeMapper.toEntity(it)) }
        em.flush()
        if (change.version != null && managed.version == change.version) {
            em.lock(managed, LockModeType.PESSIMISTIC_FORCE_INCREMENT)
        }
        for (t in change.transitions) {
            events
                .publishEvent(
                    RoomChangeSavedEvent(change.property, change.reservation, change.id, t.at, t.kind, t.result, t.reason, t.operationKey),
                )
        }
        return RoomChangeMapper.toDomain(managed)
    }
}
