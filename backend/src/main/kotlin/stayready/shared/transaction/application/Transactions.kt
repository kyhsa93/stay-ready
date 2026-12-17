package stayready.shared.transaction.application

interface Transactions {
    fun <T : Any> write(block: () -> T): T

    fun <T : Any> snapshot(block: () -> T): T
}
