package stayready.change.infrastructure.persistence

import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import stayready.change.domain.RoomChange
import stayready.change.domain.RoomChangeFindQuery
import stayready.change.domain.RoomChangeRepository

@Repository
@ConditionalOnProperty(name = ["MYSQL_HOST"])
class RoomChangeRepositoryImpl(
    private val em: EntityManager,
) : RoomChangeRepository {
    @Transactional
    override fun findRoomChanges(query: RoomChangeFindQuery): List<RoomChange> {
        val filters = mutableMapOf("property" to query.property, "reservation" to query.reservation)
        query.problemId?.let { filters["problemId"] = it }
        query.changeId?.let { filters["id"] = it }
        val where = filters.keys.joinToString(" and ") { "c.$it = :$it" }
        val selection = em.createQuery("select c from RoomChangeEntity c where $where order by c.id", RoomChangeEntity::class.java)
        filters.forEach { (key, value) -> selection.setParameter(key, value) }
        return selection.setLockMode(LockModeType.PESSIMISTIC_WRITE).resultList.map(RoomChangeMapper::toDomain)
    }

    @Transactional
    override fun saveRoomChange(change: RoomChange): RoomChange {
        val entity = RoomChangeMapper.toEntity(change)
        val managed = if (entity.version == null) entity.also { em.persist(it) } else em.merge(entity)
        change.newApproval?.let { em.persist(RoomChangeMapper.toEntity(it)) }
        em.flush()
        if (change.version != null && managed.version == change.version) {
            em.lock(managed, LockModeType.PESSIMISTIC_FORCE_INCREMENT)
        }
        return RoomChangeMapper.toDomain(managed)
    }
}
