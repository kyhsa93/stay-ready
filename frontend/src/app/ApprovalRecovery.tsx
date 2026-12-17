"use client";
import {
  createContext,
  useContext,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { operatorClient, type StayReady } from "@/shared/api";
type Schema = StayReady.components["schemas"];
type Proposal = Schema["Proposal"];
type Decision = {
  proposal: Proposal;
  state: "accepted" | "conflict" | "missing" | "unavailable" | "unknown";
};
const uri =
  "/api/v1/properties/{propertyId}/room-changes/{changeId}/proposals/{proposalId}/approval";
function useLedger() {
  const lock = useRef(false);
  const [pending, setPending] = useState(false);
  const [history, setHistory] = useState<Decision[]>([]);
  function acquire() {
    if (lock.current) return false;
    lock.current = true;
    return true;
  }
  function release() {
    lock.current = false;
  }
  return { acquire, release, pending, setPending, history, setHistory };
}
const Context = createContext<ReturnType<typeof useLedger> | null>(null);
export function ApprovalRecovery({ children }: { children: ReactNode }) {
  const ledger = useLedger();
  return <Context.Provider value={ledger}>{children}</Context.Provider>;
}
export function matchesApproval(
  data: Schema["Approval"],
  changeId: string,
  p: Proposal,
) {
  return (
    data.changeId === changeId &&
    data.proposalId === p.id &&
    data.roomId === p.roomId &&
    data.expectedReservationVersion === p.expectedReservationVersion
  );
}
async function decide(
  propertyId: string,
  changeId: string,
  proposal: Proposal,
  lookup: boolean,
): Promise<Decision["state"]> {
  const params = { path: { propertyId, changeId, proposalId: proposal.id } };
  if (!lookup) {
    try {
      const { data, response } = await operatorClient.PUT(uri, {
        params,
        body: {
          expectedReservationVersion: proposal.expectedReservationVersion,
        },
        signal: AbortSignal.timeout(15000),
      });
      if (response.status === 409) return "conflict";
      if (response.status === 503) return "unavailable";
      if (
        data &&
        [200, 201].includes(response.status) &&
        matchesApproval(data, changeId, proposal)
      )
        return "accepted";
    } catch {
      return decide(propertyId, changeId, proposal, true);
    }
  }
  try {
    const { data, response } = await operatorClient.GET(uri, {
      params,
      signal: AbortSignal.timeout(15000),
    });
    if (response.status === 404) return "missing";
    if (
      response.status === 200 &&
      data &&
      matchesApproval(data, changeId, proposal)
    )
      return "accepted";
  } catch {
    return "unknown";
  }
  return "unknown";
}
export function useApproval(
  propertyId: string,
  changeId: string,
  onRefresh: () => void,
) {
  const local = useLedger();
  const { acquire, release, pending, setPending, history, setHistory } =
    useContext(Context) ?? local;
  const last = history.at(-1);
  const retry =
    last && (last.state === "missing" || last.state === "unavailable")
      ? last.proposal
      : undefined;
  function eligible(p: Proposal) {
    if (last?.state === "unknown") return false;
    if (
      history.some(
        (d) =>
          d.proposal.id === p.id &&
          (d.state === "accepted" || d.state === "conflict"),
      )
    )
      return false;
    return (
      !retry ||
      retry.id !== p.id ||
      (retry.roomId === p.roomId &&
        retry.expectedReservationVersion === p.expectedReservationVersion)
    );
  }
  async function submit(proposal: Proposal, lookup = false) {
    if ((!lookup && !eligible(proposal)) || !acquire()) return;
    setPending(true);
    const state = await decide(propertyId, changeId, proposal, lookup);
    setHistory((old) => [...old, { proposal, state }]);
    setPending(false);
    release();
    if (state !== "unknown") onRefresh();
  }
  return {
    last,
    retry,
    pending,
    eligible,
    submit,
    refresh:
      last?.state === "unknown" ? () => submit(last.proposal, true) : onRefresh,
  };
}
