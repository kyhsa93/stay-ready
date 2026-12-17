import { pathToFileURL } from "node:url";

const text = (value) => typeof value === "string" && value.length > 0;

export async function checkApi(request = fetch) {
  let response;
  try {
    response = await request("http://127.0.0.1:3000/api/v1/properties", {
      redirect: "manual",
      signal: AbortSignal.timeout(5000),
    });
  } catch {
    return "운영 화면에 연결할 수 없거나 응답 시간이 초과됐습니다.";
  }

  const { status } = response;
  if (status === 401) return "HTTP 401 운영자 인증이 거부됐습니다.";
  if (status === 403) return "HTTP 403 지점 조회 권한이 없습니다.";
  if (status === 502) return "HTTP 502 백엔드 연결 또는 응답을 확인하세요.";
  if (status !== 200) return `HTTP ${status} 지점 조회 실패`;

  const page = await response.json().catch(() => null);
  if (
    !Array.isArray(page?.items) ||
    !page.items.every(
      (item) => text(item?.id) && text(item.name) && text(item.timeZone),
    ) ||
    !(page.nextCursor === null || text(page.nextCursor))
  ) {
    return "HTTP 200 지점 목록 응답 형식 오류";
  }
  return null;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const failure = await checkApi();
  if (failure) {
    console.error(failure);
    process.exitCode = 1;
  } else {
    console.log("HTTP 200 운영 API 지점 조회 성공");
  }
}
