import { ApprovalRecovery } from "@/app/ApprovalRecovery";
import { PropertyAccess } from "@/app/PropertyAccess";
export const metadata = { title: "예약 상세 | StayReady" };
export default async function Detail({
  params,
}: {
  params: Promise<{ propertyId: string; reservationId: string }>;
}) {
  const { propertyId, reservationId } = await params;
  return (
    <ApprovalRecovery key={JSON.stringify([propertyId, reservationId])}>
      <PropertyAccess
        key={propertyId}
        propertyId={propertyId}
        reservationId={reservationId}
      />
    </ApprovalRecovery>
  );
}
