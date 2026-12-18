"use client";
import { Notifications } from "./Notifications";
import { ReadinessSummary } from "./ReadinessSummary";
import Link from "next/link";
import { useOperatorQuery, type StayReady } from "@/shared/api";
import { Button, QueryState } from "@/shared/ui";
import { ArrivalList, DetailEntry } from "./ArrivalList";
import { PropertyCards } from "./PropertyCards";

type Property = StayReady.components["schemas"]["Property"];
const session = "operator";
function Forbidden() {
  return (
    <section role="alert">
      <h2>접근 불가</h2>
      <p>이 지점에 접근할 권한이 없습니다.</p>
      <Link href="/" prefetch={false}>
        지점 선택으로 돌아가기
      </Link>
    </section>
  );
}

export function PropertyAccess({
  propertyId,
  changeId,
  reservationId,
  previous = [],
  cursors = [],
}: {
  propertyId?: string;
  changeId?: string;
  reservationId?: string;
  previous?: Property[];
  cursors?: string[];
}) {
  const cursor = cursors.at(-1);
  const { state, refresh } = useOperatorQuery({
    session,
    operation: "U01",
    accessScope: propertyId === undefined ? "home" : "property",
    params: cursor ? { query: { cursor } } : {},
  });
  if (state.status === "loading") return <QueryState state="loading" />;
  if (state.status === "error" && state.httpStatus === 403)
    return <Forbidden />;
  if (state.status !== "success")
    return <QueryState state="failed" onRetry={refresh} />;
  const properties = previous.concat(state.data.items);
  const next = state.data.nextCursor;
  if (next !== null) {
    if (!next || cursors.includes(next))
      return <QueryState state="failed" onRetry={refresh} />;
    return (
      <PropertyAccess
        key={next}
        propertyId={propertyId}
        reservationId={reservationId}
        changeId={changeId}
        previous={properties}
        cursors={[...cursors, next]}
      />
    );
  }
  if (propertyId === undefined) {
    if (!properties.length)
      return (
        <section>
          <h2>허용 지점 없음</h2>
          <p>운영할 수 있는 지점이 없습니다.</p>
          <Button onClick={refresh}>다시 조회</Button>
        </section>
      );
    return <PropertyCards properties={properties} />;
  }
  const property = properties.find((item) => item.id === propertyId);
  if (!property) return <Forbidden />;
  if (reservationId)
    return (
      <DetailEntry
        property={property}
        propertyId={propertyId}
        reservationId={reservationId}
        changeId={changeId}
      />
    );
  return (
    <>
      <Notifications
        key={propertyId}
        propertyId={propertyId}
        timeZone={property.timeZone}
      />
      <Link href="/" prefetch={false}>
        ← 지점 선택
      </Link>
      <h1>지점 {property.name} · 입실 예정</h1>
      <ReadinessSummary
        propertyId={propertyId}
        timeZone={property.timeZone}
        session={session}
      />
      <section aria-label="오늘의 입실 예약">
        <ArrivalList
          key={propertyId}
          propertyId={propertyId}
          forbidden={<Forbidden />}
        />
      </section>
    </>
  );
}
