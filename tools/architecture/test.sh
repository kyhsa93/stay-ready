#!/usr/bin/env bash
set -euo pipefail
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp"/{good,bad}/sample/{rooms,reservations}/{domain,application,interfaces,infrastructure}
cd "$tmp"
echo 'package sample.rooms.domain
class Room' > good/sample/rooms/domain/Room.kt
echo 'package sample.rooms.application
class FindRoom(val room: sample.rooms.domain.Room)' > good/sample/rooms/application/FindRoom.kt
echo 'package sample.rooms.interfaces
class RoomController(val query: sample.rooms.application.FindRoom)' > good/sample/rooms/interfaces/RoomController.kt
echo 'package sample.rooms.infrastructure
class RoomStore' > bad/sample/rooms/infrastructure/RoomStore.kt
echo 'package sample.rooms.domain
class Room(val store: sample.rooms.infrastructure.RoomStore, val booking: sample.reservations.domain.Booking)' > bad/sample/rooms/domain/Room.kt
echo 'package sample.reservations.domain
class Booking(val room: sample.rooms.domain.Room)' > bad/sample/reservations/domain/Booking.kt
echo 'package sample.rooms.application
class FindRoom(val store: sample.rooms.infrastructure.RoomStore)' > bad/sample/rooms/application/FindRoom.kt
echo 'package sample.rooms.interfaces
class Controller(val store: sample.rooms.infrastructure.RoomStore)' > bad/sample/rooms/interfaces/Controller.kt
echo 'package sample.rooms.domain
annotation class Service
@Service class BadService' > bad/sample/rooms/domain/BadService.kt
for sample in good bad; do
  kotlinc "$sample" -d "$sample-classes"
done
java -cp "$CHECK_CP" VerifyKt good good-classes
if java -cp "$CHECK_CP" VerifyKt bad bad-classes > result 2>&1; then
  echo "위반 예시가 통과했습니다." >&2
  exit 1
fi
for expected in domain-purity domain-layer application-layer interfaces-layer cross-context context-cycle; do
  grep -Fq "$expected" result || { cat result; echo "누락된 규칙 $expected"; exit 1; }
done
echo '정상 예시와 위반 예시 검증 완료'

mkdir bootstrap
printf 'package stayready\nclass StayReadyApplication\nfun main() {}\n' > bootstrap/StayReadyApplication.kt
kotlinc bootstrap -d bootstrap-classes
java -cp "$CHECK_CP" VerifyKt bootstrap bootstrap-classes
echo 'package stayready.rooms.application
class FindRoom' > bootstrap/FindRoom.kt
kotlinc bootstrap -d bootstrap-classes
if java -cp "$CHECK_CP" VerifyKt bootstrap bootstrap-classes > result 2>&1; then
  echo "도메인 없이 추가한 클래스가 통과했습니다." >&2
  exit 1
fi
grep -Fq 'package-structure:' result
