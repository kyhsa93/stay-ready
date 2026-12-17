import { forwardOperator } from "@/shared/api";

function handle(request: Request) {
  return forwardOperator(
    request,
    process.env.STAYREADY_API_ORIGIN ?? "",
    process.env.STAYREADY_OPERATOR_TOKEN ?? "",
  );
}
export { handle as GET, handle as POST, handle as PUT };
