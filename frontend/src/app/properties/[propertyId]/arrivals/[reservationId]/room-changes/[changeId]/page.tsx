import { ApprovalRecovery } from "@/app/ApprovalRecovery";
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
    <ApprovalRecovery
      key={JSON.stringify([propertyId, reservationId, changeId])}
    >
      <PropertyAccess
        changeId={changeId}
        propertyId={propertyId}
        reservationId={reservationId}
      />
    </ApprovalRecovery>
  );
}
