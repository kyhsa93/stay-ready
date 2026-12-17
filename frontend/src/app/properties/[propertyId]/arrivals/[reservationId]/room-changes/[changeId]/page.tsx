import { PropertyAccess } from "@/app/PropertyAccess";
export const metadata = { title: "객실 변경 | StayReady" };
export default async function Detail({
  params,
}: {
  params: Promise<{
    propertyId: string;
    reservationId: string;
    changeId: string;
  }>;
}) {
  const { propertyId, reservationId, changeId } = await params;
  return (
    <PropertyAccess
      key={JSON.stringify([propertyId, reservationId, changeId])}
      changeId={changeId}
      propertyId={propertyId}
      reservationId={reservationId}
    />
  );
}
