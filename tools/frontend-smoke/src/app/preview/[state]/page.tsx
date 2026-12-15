import { Panel, states } from "../Panel";
import { notFound } from "next/navigation";
export default async function Preview({
  params,
}: {
  params: Promise<{ state: string }>;
}) {
  const { state } = await params;
  const selected = states.find((s) => s === state);
  if (!selected) notFound();
  return <Panel state={selected} />;
}
