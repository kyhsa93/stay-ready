import { Evaluation } from "../../Evaluation";
export const metadata = { title: "효과 검증 | StayReady" };
export default async function Page({
  params,
}: {
  params: Promise<{ runId: string }>;
}) {
  const { runId } = await params;
  return <Evaluation key={runId} runId={runId} />;
}
