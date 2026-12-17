import { PropertyAccess } from "@/app/PropertyAccess";
export const metadata = { title: "입실 예정 | StayReady" };
export default async function Arrivals({
  params,
}: {
  params: Promise<{ propertyId: string }>;
}) {
  const { propertyId } = await params;
  return <PropertyAccess key={propertyId} propertyId={propertyId} />;
}
