import type { StayReady } from "@/shared/api";
type Item = StayReady.components["schemas"]["Notification"];
const events = {
  RoomConditionChanged: "정비 상태 변경",
  ReservationChanged: "예약 변경",
  ReservationCancelled: "예약 취소",
  AssignmentChanged: "객실 배정 변경",
  AccessGrantPrepared: "출입 권한 발급",
  AccessGrantRevoked: "출입 권한 회수",
  GuestNoticeDispatched: "고객 안내 발송",
};
export function eventTitle(item: Item) {
  if (item.eventType === "RoomConditionChanged") {
    if (item.outOfService) return "객실 사용 불가";
    if (item.cleaned === false) return "청소 필요";
    if (item.inspected === false) return "검수 필요";
    if (item.cleaned && item.inspected) return "청소·검수 완료";
  }
  return events[item.eventType];
}
export function eventRoom(item: Item) {
  if (item.eventType === "AssignmentChanged" && item.previousRoomId)
    return (
      item.previousRoomId +
      "호 → " +
      (item.roomId ? item.roomId + "호" : "미배정")
    );
  return item.roomId ? item.roomId + "호" : null;
}
