package stayready.shared.security.application

class ApiFailure(
    val status: Int,
    val code: String,
    override val message: String,
) : RuntimeException(message) {
    companion object {
        fun denied() = ApiFailure(403, "access-denied", "접근 권한이 없습니다.")

        fun missing() = ApiFailure(404, "resource-not-found", "해당 범위에서 대상을 찾을 수 없습니다.")
    }
}

data class AccessScope(
    val actor: String,
    val properties: Set<String>,
) {
    fun requireProperty(propertyId: String) {
        if (propertyId !in properties) throw ApiFailure.denied()
    }

    fun requireResource(matchesParent: Boolean) {
        if (!matchesParent) throw ApiFailure.missing()
    }

    fun requireRun(propertyIds: Collection<String>) {
        requireResource(propertyIds.isNotEmpty() && properties.containsAll(propertyIds))
    }
}
