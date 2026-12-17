#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp"/{good,bad}/sample/{rooms,reservations}/{domain,application,interfaces,infrastructure}
mkdir -p "$tmp/docs/e2e"
cp docs/e2e/openapi.yaml "$tmp/docs/e2e/"
for sample in good bad; do
  mkdir -p "$tmp/$sample/stayready/shared/cqrs"
  cp -R backend/src/main/kotlin/stayready/shared/cqrs/application "$tmp/$sample/stayready/shared/cqrs/"
done
cd "$tmp"
echo 'package sample.rooms.domain
class Room private constructor(val ids: List<String> = emptyList()) {
    fun close() { amount = 0 }
    var amount = 0
        private set
    companion object {
        fun create() = Room()
    }
}' > good/sample/rooms/domain/Room.kt
echo 'package sample.rooms.application
class FindRoom(val room: sample.rooms.domain.Room)' > good/sample/rooms/application/FindRoom.kt
echo 'package sample.rooms.interfaces
class RoomController(val query: sample.rooms.application.FindRoom)' > good/sample/rooms/interfaces/RoomController.kt
echo 'package sample.rooms.infrastructure
class RoomStore' > bad/sample/rooms/infrastructure/RoomStore.kt
echo 'package sample.rooms.domain
class InvalidRoom(val store: sample.rooms.infrastructure.RoomStore, val booking: sample.reservations.domain.Booking)' > bad/sample/rooms/domain/InvalidRoom.kt
echo 'package sample.reservations.domain
class Booking(val room: sample.rooms.domain.Room)' > bad/sample/reservations/domain/Booking.kt
echo 'package sample.rooms.application
class FindRoom(val store: sample.rooms.infrastructure.RoomStore)' > bad/sample/rooms/application/FindRoom.kt
echo 'package sample.rooms.interfaces
class Controller(val store: sample.rooms.infrastructure.RoomStore)' > bad/sample/rooms/interfaces/Controller.kt
echo 'package sample.rooms.domain
annotation class Service
@Service class BadService' > bad/sample/rooms/domain/BadService.kt
rmdir good/sample/reservations/domain
mkdir -p good/sample/rooms/application/{command,query} good/test bad/src/main/resources
mkdir -p good/sample/rooms/infrastructure/persistence bad/sample/rooms/application/command
printf 'package org.springframework.stereotype\nannotation class Repository\n' > good/Repository.kt
cat > good/sample/rooms/domain/RoomRepository.kt <<'KT'
package sample.rooms.domain
interface RoomRepository {
    fun findRoom(id: String): Room
    fun saveRoom(room: Room)
}
KT
cat > good/sample/rooms/infrastructure/persistence/RoomRepositoryImpl.kt <<'KT'
package sample.rooms.infrastructure.persistence
import sample.rooms.domain.*
@org.springframework.stereotype.Repository
class RoomRepositoryImpl : RoomRepository {
    override fun findRoom(id: String): Room = error(id)
    override fun saveRoom(room: Room) = Unit
}
KT
cat > good/sample/rooms/application/command/CreateRoomCommandHandler.kt <<'KT'
package sample.rooms.application.command
import sample.rooms.domain.*
class CreateRoomCommandHandler(val repository: RoomRepository) : stayready.shared.cqrs.application.CommandHandler<CreateRoomCommand, Unit> {
    override fun execute(command: CreateRoomCommand) = repository.saveRoom(Room.create())
}
KT
printf 'package sample.rooms.application.command\ndata class CloseRoomCommand(val id: String) : stayready.shared.cqrs.application.Command<Unit>\n' > good/sample/rooms/application/command/CloseRoomCommand.kt
cat > good/sample/rooms/application/command/CloseRoomCommandHandler.kt <<'KT'
package sample.rooms.application.command
import sample.rooms.domain.*
class CloseRoomCommandHandler(val repository: RoomRepository) : stayready.shared.cqrs.application.CommandHandler<CloseRoomCommand, Unit> {
    override fun execute(command: CloseRoomCommand) {
        val room = repository.findRoom(command.id)
        room.close()
        repository.saveRoom(room)
    }
}
KT
printf 'package sample.rooms.application.command\ndata class ExecuteRoomCommand(val id: String) : stayready.shared.cqrs.application.Command<Unit>\n' > good/sample/rooms/application/command/ExecuteRoomCommand.kt
cat > good/sample/rooms/application/command/ExecuteRoomCommandHandler.kt <<'KT'
package sample.rooms.application.command
import stayready.shared.cqrs.application.*
class ExecuteRoomCommandHandler(private val bus: CommandBus) : CommandHandler<ExecuteRoomCommand, Unit> {
    override fun execute(command: ExecuteRoomCommand) {
        val close = CloseRoomCommand(command.id)
        bus.execute(close)
    }
}
KT
sed '/fun saveRoom/a\
    fun savePart(part: Part)
' good/sample/rooms/domain/RoomRepository.kt > bad/sample/rooms/domain/RoomRepository.kt
printf 'package sample.rooms.domain\nclass Part\n' > bad/sample/rooms/domain/Part.kt
printf 'package sample.rooms.domain\nclass Orphan private constructor() { fun close() {} }\n' > bad/sample/rooms/domain/Orphan.kt
printf 'package sample.rooms.domain\nclass Idle\nclass LockKey\nclass Owned\nclass Holder(val item: Owned)\n' > good/sample/rooms/domain/Owned.kt
printf 'package sample.rooms.infrastructure\nclass Lock(val key: sample.rooms.domain.LockKey, val item: sample.rooms.domain.Owned)\n' > good/sample/rooms/infrastructure/Lock.kt
cp good/sample/rooms/domain/Room.kt bad/sample/rooms/domain/
cp good/sample/rooms/application/command/CloseRoomCommand.kt bad/sample/rooms/application/command/
cat > bad/sample/rooms/application/command/CloseRoomCommandHandler.kt <<'KT'
package sample.rooms.application.command
import sample.rooms.domain.*
class CloseRoomCommandHandler(val repository: RoomRepository) : stayready.shared.cqrs.application.CommandHandler<CloseRoomCommand, Unit> {
    override fun execute(command: CloseRoomCommand) {
        val room = repository.findRoom(command.id)
        repository.saveRoom(room)
        room.close()
    }
    private fun unused(room: Room) = repository.saveRoom(room)
}
KT
printf 'package sample.rooms.application\nimport sample.rooms.domain.*\nclass Writer { fun write(repo: RoomRepository, room: Room) = repo.saveRoom(room) }\n' > bad/sample/rooms/application/Writer.kt
printf 'package sample.rooms.application.query\nclass GetRoomQueryHandler : stayready.shared.cqrs.application.QueryHandler<GetRoomQuery, String> { override fun execute(query: GetRoomQuery) = query.id }\n' > good/sample/rooms/application/query/GetRoomQueryHandler.kt
printf 'package sample.rooms.infrastructure\nclass RoomStore\n' > good/sample/rooms/infrastructure/RoomStore.kt
printf 'package sample.rooms.interfaces\nclass NotificationE2ETest\n' > good/test/NotificationE2ETest.kt
printf 'spring.jpa.hibernate.ddl-auto=validate\nspring.jpa.hibernate.ddl-auto=update\n' > bad/src/main/resources/application.properties
printf 'package sample.bypass\nclass Bypass\n' > bad/Bypass.kt
mkdir -p bad/src/main/kotlin/stayready/one/domain bad/src/main/kotlin/stayready/two/domain
printf 'package stayready.one.domain\nimport stayready.two.domain.Other\nclass One\n' > bad/src/main/kotlin/stayready/one/domain/One.kt
printf 'package stayready.two.domain\nclass Other\n' > bad/src/main/kotlin/stayready/two/domain/Other.kt
printf 'package sample.rooms.domain\nclass First private constructor(val next: Second)\n' > bad/sample/rooms/domain/First.kt
printf 'package sample.rooms.domain\nclass Second private constructor(val ids: List<String> = emptyList()) {\nvar amount = 0\n}\n' > bad/sample/rooms/domain/Second.kt
printf 'package sample.rooms.domain\ninterface LostRepository\n' > bad/sample/rooms/domain/LostRepository.kt
printf 'package sample.rooms.application\nclass BadSql(val connection: java.sql.Connection)\n' > bad/sample/rooms/application/BadSql.kt
mkdir -p {good,bad}/sample/rooms/application/{command,query,event,adapter}
printf 'package sample.rooms.application.event\nclass RoomCreatedEventHandler : stayready.shared.cqrs.application.EventHandler<RoomCreatedEvent> { override fun handle(event: RoomCreatedEvent) = Unit }\n' > good/sample/rooms/application/event/RoomCreatedEventHandler.kt
printf 'package sample.rooms.application.command\ndata class CreateRoomCommand(val id: String) : stayready.shared.cqrs.application.Command<Unit>\n' > good/sample/rooms/application/command/CreateRoomCommand.kt
printf 'package sample.rooms.application.query\ninterface RoomReadPort\n' > good/sample/rooms/application/query/RoomReadPort.kt
printf 'package sample.rooms.application.command\nclass ApproveRoom\ndata class ApprovalRequest(val id: String)\n' > bad/sample/rooms/application/command/ApproveRoom.kt
printf 'package sample.rooms.application.query\nclass CandidateLookup\ninterface PropertyListing\n' > bad/sample/rooms/application/query/Other.kt
printf 'package sample.rooms.application.event\nclass CancelRoomChanges\ndata class RoomCancelled(val id: String)\n' > bad/sample/rooms/application/event/CancelRoomChanges.kt
printf 'package sample.rooms.application.command\nsealed interface CheckResult\n' > bad/sample/rooms/application/command/CheckResult.kt
printf 'package sample.rooms.application.adapter\ninterface BookingAdapter\n' > good/sample/rooms/application/adapter/BookingAdapter.kt
printf 'package sample.rooms.application.adapter\ninterface BookingSource\n' > bad/sample/rooms/application/adapter/BookingSource.kt
mkdir -p bad/sample/rooms/application/{query/view,command/write} bad/sample/reservations/application/query
printf 'package sample.rooms.application.command.write\nimport sample.rooms.application.query.view.GetRoomQueryHandler as View\nclass CreateRoomCommandHandler(val view: View)\n' > bad/sample/rooms/application/command/write/CreateRoomCommandHandler.kt
printf 'package sample.rooms.application.query.view\nimport sample.rooms.application.command.write.*\nclass GetRoomQueryHandler(val write: CreateRoomCommandHandler)\n' > bad/sample/rooms/application/query/view/GetRoomQueryHandler.kt
printf 'package sample.reservations.application.query\nclass GetBookingService(val write: sample.rooms.application.command.write.CreateRoomCommandHandler)\n' > bad/sample/reservations/application/query/GetBookingService.kt
printf 'package sample.rooms.domain\nimport sample.rooms.application.query.view.GetRoomQueryHandler as Reader\nclass RoomPolicy(val reader: Reader)\n' > bad/sample/rooms/domain/RoomPolicy.kt
printf 'package sample.rooms.application.query.view\nimport sample.rooms.domain.RoomPolicy\nclass GetPolicyService(val policy: RoomPolicy)\n' > bad/sample/rooms/application/query/view/GetPolicyService.kt
printf 'package sample.rooms.application.command.write\ntypealias Forbidden = sample.rooms.application.query.view.GetRoomQueryHandler\n' > bad/sample/rooms/application/command/write/Forbidden.kt
printf 'package sample.rooms.domain\nclass Stay private constructor() { fun begin() {}\n fun end() {}\n fun abandon() {} }\n' > bad/sample/rooms/domain/Stay.kt
printf 'package sample.rooms.application.command\ndata class ChangeStayCommand(val stay: sample.rooms.domain.Stay)\n' > bad/sample/rooms/application/command/ChangeStayCommand.kt
printf 'package sample.rooms.application.command\nclass ChangeStayCommandHandler { fun execute(command: ChangeStayCommand) { command.stay.begin(); command.stay.end() } }\n' > bad/sample/rooms/application/command/ChangeStayCommandHandler.kt
printf 'package sample.rooms.application.command\nclass BypassStayCommandHandler { fun bypass(stay: sample.rooms.domain.Stay) { stay.abandon() } }\n' > bad/sample/rooms/application/command/BypassStayCommandHandler.kt
printf 'package sample.rooms.application.query\ndata class GetRoomQuery(val id: String) : stayready.shared.cqrs.application.Query<String>\n' > good/sample/rooms/application/query/GetRoomQuery.kt
printf 'package sample.rooms.application.event\ndata class RoomCreatedEvent(val id: String) : stayready.shared.cqrs.application.Event\n' > good/sample/rooms/application/event/RoomCreatedEvent.kt
printf 'package sample.rooms.application.event\ndata class RoomClosedEvent(val id: String)\n' > bad/sample/rooms/application/event/RoomClosedEvent.kt
printf 'package sample.rooms.application.event\nclass RoomClosedEventHandler { fun execute(event: RoomClosedEvent) = event.id }\n' > bad/sample/rooms/application/event/RoomClosedEventHandler.kt
printf 'package sample.rooms.application.command\ndata class OpenRoomCommand(var id: String)\n' > bad/sample/rooms/application/command/OpenRoomCommand.kt
printf 'package sample.rooms.application.command\nclass OpenRoomCommandHandler { private fun execute(command: OpenRoomCommand) = command.id }\n' > bad/sample/rooms/application/command/OpenRoomCommandHandler.kt
printf 'package sample.rooms.application.query\ndata class ListRoomsQuery(val limit: Int)\n' > bad/sample/rooms/application/query/ListRoomsQuery.kt
printf 'package sample.rooms.application.query\nclass ListRoomsQueryHandler { fun execute(limit: Int) = limit }\n' > bad/sample/rooms/application/query/ListRoomsQueryHandler.kt
printf 'package sample.rooms.application.query\ninterface StayReadPort\n' > bad/sample/rooms/application/query/StayReadPort.kt
cat > good/sample/rooms/infrastructure/RoomRows.kt <<'KT'
package sample.rooms.infrastructure
class RoomRows : sample.rooms.application.query.RoomReadPort {
    fun map(id: String) = sample.rooms.application.query.RoomRow(id.trim())
}
KT
printf 'package sample.rooms.application.query\ndata class RoomRow(val id: String)\n' > good/sample/rooms/application/query/RoomRow.kt
cat > bad/sample/rooms/domain/Status.kt <<'KT'
package sample.rooms.domain
class Status {
    companion object {
        fun from() = "ready"
    }
}
KT
cat > bad/sample/rooms/infrastructure/StayRows.kt <<'KT'
package sample.rooms.infrastructure
import sample.rooms.domain.Status
interface ExtendedPort : sample.rooms.application.query.StayReadPort
class StayRows : ExtendedPort {
    fun find() = Status.from()
    class Nested {
        fun map() = Status.from()
    }
}
KT
printf 'package sample.rooms.interfaces\nclass ReadController(val port: sample.rooms.application.query.StayReadPort)\n' > bad/sample/rooms/interfaces/ReadController.kt
printf 'package sample.rooms.application.event\nannotation class EventListener\nclass LegacyEventHandler { @EventListener fun execute(event: RoomClosedEvent) = event.id }\n' > bad/sample/rooms/application/event/LegacyEventHandler.kt
mkdir -p bad/sample/rooms/domain/nested
printf 'package sample.rooms.domain.nested\ndata class FindRoomQuery(val id: String)\ninterface BookingQuery\nobject Sample { object InnerQuery }\ntypealias AliasQuery = String\n' > bad/sample/rooms/domain/nested/Lookups.kt
cat > good/sample/rooms/interfaces/LocalController.kt <<'KT'
package sample.rooms.interfaces
annotation class PostMapping(val path: String)
class LocalController {
    @PostMapping("/__control")
    fun control() = true
}
KT
cp good/sample/rooms/interfaces/LocalController.kt bad/sample/rooms/interfaces/
printf 'package sample.rooms.application.event\nimport stayready.shared.cqrs.application.Event\ndata class RoomVacatedEvent(val id: String) : Event\n' > good/sample/rooms/application/event/RoomVacatedEvent.kt
printf 'package sample.rooms.application.event\nimport stayready.shared.cqrs.application.EventHandler\nclass NotifyRoomEventHandler : EventHandler<RoomCreatedEvent> { override fun handle(event: RoomCreatedEvent) = Unit }\n' > good/sample/rooms/application/event/NotifyRoomEventHandler.kt
cat > bad/sample/rooms/application/command/Cycle.kt <<'KT'
package sample.rooms.application.command
import stayready.shared.cqrs.application.*
data class BeginRoomCommand(val id: String) : Command<Unit>
data class EndRoomCommand(val id: String) : Command<Unit>
class BeginRoomCommandHandler(val bus: CommandBus, val read: QueryBus) : CommandHandler<BeginRoomCommand, Unit> {
    override fun execute(command: BeginRoomCommand) = bus.execute(EndRoomCommand(command.id))
}
class EndRoomCommandHandler(val bus: CommandBus) : CommandHandler<EndRoomCommand, Unit> {
    override fun execute(command: EndRoomCommand) = bus.execute(BeginRoomCommand(command.id))
}
class DuplicateRoomCommandHandler : CommandHandler<EndRoomCommand, Unit> {
    override fun execute(command: EndRoomCommand) = Unit
}
KT
printf 'package sample.rooms.application\nclass InvalidMessage : stayready.shared.cqrs.application.Command<String>\n' > bad/sample/rooms/application/InvalidMessage.kt
printf 'package sample.rooms.application.query\nimport stayready.shared.cqrs.application.Query\ndata class FindSiteQuery(val id: String) : Query<String>\n' > bad/sample/rooms/application/query/FindSiteQuery.kt
cat > bad/sample/rooms/interfaces/DirectController.kt <<'KT'
package sample.rooms.interfaces
import sample.rooms.application.command.*
import stayready.shared.cqrs.application.CommandHandler
class DirectController(val direct: EndRoomCommandHandler, val generic: CommandHandler<EndRoomCommand, Unit>) {
    fun run() = generic.execute(EndRoomCommand("test"))
}
KT
printf 'package sample.rooms.domain\nclass BadBus(val bus: stayready.shared.cqrs.application.EventBus)\n' > bad/sample/rooms/domain/BadBus.kt
printf 'package sample.rooms.application.query\ninterface BadReadPort { fun bus(): stayready.shared.cqrs.application.CommandBus }\n' > bad/sample/rooms/application/query/BadReadPort.kt
cat > bad/sample/rooms/infrastructure/DirectWriter.kt <<'KT'
package sample.rooms.infrastructure
class DirectWriter {
    fun retry(statement: java.sql.Statement) = statement.executeUpdate("DELETE FROM subscriber_retry")
    fun write(statement: java.sql.Statement) = statement.executeUpdate("UPDATE booking SET state = 1")
}
KT
mkdir -p bad/stayready/{shared/{clock/application,security/interfaces,unknown/application,arrival/domain},platform/application}
printf 'package stayready.shared.clock.application\nclass WrongClock(val room: sample.rooms.application.FindRoom)\n' > bad/stayready/shared/clock/application/WrongClock.kt
printf 'package stayready.shared.security.interfaces\nclass InternalAccess\n' > bad/stayready/shared/security/interfaces/InternalAccess.kt
printf 'package sample.rooms.interfaces\nclass WrongAccess(val access: stayready.shared.security.interfaces.InternalAccess)\n' > bad/sample/rooms/interfaces/WrongAccess.kt
printf 'package stayready.shared.unknown.application\nclass Misc\n' > bad/stayready/shared/unknown/application/Misc.kt
printf 'package stayready.shared.arrival.domain\nclass HiddenAggregate\n' > bad/stayready/shared/arrival/domain/HiddenAggregate.kt
printf 'package stayready.platform.application\nclass Legacy\n' > bad/stayready/platform/application/Legacy.kt
for sample in good bad; do
  mkdir -p "$sample"/stayready/shared/{arrival,transaction}/application
  printf 'package stayready.shared.arrival.application\ninterface ArrivalLock { fun withArrivalLock() }\n' > "$sample"/stayready/shared/arrival/application/ArrivalLock.kt
done
printf 'package stayready.shared.transaction.application\ninterface Transactions { fun write() }\n' > good/stayready/shared/transaction/application/Transactions.kt
printf 'package stayready.shared.arrival.application\nclass Arrival(val tx: stayready.shared.transaction.application.Transactions)\n' > good/stayready/shared/arrival/application/Arrival.kt
printf 'package stayready.shared.transaction.application\ninterface Transactions { fun withArrivalLock(); fun lock(): stayready.shared.arrival.application.ArrivalLock }\n' > bad/stayready/shared/transaction/application/Transactions.kt
for sample in good bad; do
  kotlinc "$sample" -d "$sample-classes"
done
unlink good-classes/org/springframework/stereotype/Repository.class
java -cp "$CHECK_CP" VerifyKt good good-classes | tee usage.log
grep -Fq '경고 domain-unused: sample.rooms.domain.Idle' usage.log
grep -Fq '경고 domain-infrastructure-only: sample.rooms.domain.LockKey' usage.log
if grep -Eq '경고 domain-.*: sample.rooms.domain.Owned( |$)' usage.log; then exit 1; fi
mv docs/e2e/openapi.yaml docs/e2e/disabled.yaml
if java -cp "$CHECK_CP" VerifyKt bad bad-classes > result 2>&1; then
  echo "위반 예시가 통과했습니다." >&2
  exit 1
fi
grep -Fq 'command-save: sample.rooms.application.command.CloseRoomCommandHandler -> sample.rooms.domain.Room.close' result || { cat result; exit 1; }
grep -Fq 'unhandled-message: sample.rooms.application.query.FindSiteQuery' result || { cat result; exit 1; }
for owner in StayRows 'StayRows$Nested'; do
  grep -Fq "read-port-domain-call: sample.rooms.infrastructure.$owner -> sample.rooms.domain.Status\$Companion.from(" result || { cat result; exit 1; }
done
grep -Fq 'repository-missing: sample.rooms.domain.Orphan' result || { cat result; exit 1; }
grep -Fq 'repository-root: sample.rooms.domain.RoomRepository -> sample.rooms.domain.RoomRepository.savePart' result || { cat result; exit 1; }
grep -Fq 'shared-package: stayready.shared.arrival.domain.HiddenAggregate' result || { cat result; exit 1; }
grep -Fq 'shared-package: stayready.shared.unknown.application.Misc' result || { cat result; exit 1; }
grep -Fq 'direct-sql: sample.rooms.infrastructure.DirectWriter -> subscriber_retry' result || { cat result; exit 1; }
for expected in arrival-lock-owner shared-technical-dependency shared-internal shared-to-business legacy-platform repository-save-missing message-location message-contract handler-contract handler-result duplicate-handler command-cycle handler-reference handler-call handler-injection domain-bus command-query-bus query-command-bus direct-write direct-sql command-write-order repository-write command-load command-save command-domain openapi-operation-documented read-port-bypass event-listener handler-entry handler-input unhandled-message mutable-message aggregate-missing command-bypass aggregate-command shared-command command-to-query-qualified domain-to-query-import query-to-domain-import domain-to-query query-to-domain command-to-query-import query-to-command-import command-to-query query-to-command adapter-name service-name command-name query-name handler-name event-name result-name role-file domain-purity domain-layer application-layer interfaces-layer cross-context context-cycle repository-adapter persistence-boundary no-cross-aggregate-reference aggregate-no-public-setters domain-public-setter unclassified no-cross-bc-domain-import no-orm-autosync-in-prod-config package-structure notification-e2e-test; do
  grep -q "^$expected:" result || { cat result; echo "누락된 규칙 $expected"; exit 1; }
done
grep -Fq 'query-to-command: sample.reservations.application.query.GetBookingService -> sample.rooms.application.command.write.CreateRoomCommandHandler' result
grep -Fq 'handler-entry: sample.rooms.application.event.RoomClosedEventHandler.handle(Event)' result
grep -Fq 'handler-entry: sample.rooms.application.command.OpenRoomCommandHandler.execute(Command)' result
grep -Fq 'handler-input: sample.rooms.application.query.ListRoomsQueryHandler.execute(int)' result
for name in FindRoomQuery BookingQuery InnerQuery AliasQuery; do
  grep -Fq "domain-query: sample/rooms/domain/nested/Lookups.kt $name" result || { cat result; exit 1; }
done
grep -Fq 'domain-query-class: sample.rooms.domain.nested.FindRoomQuery' result
echo '정상 예시와 위반 예시 검증 완료'
