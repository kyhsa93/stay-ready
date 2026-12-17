"use client";
import { Button } from "../shared/ui";
export default function ErrorBoundary({ reset }: { reset: () => void }) {
  return (
    <section role="alert">
      <h1>화면을 불러오지 못했습니다</h1>
      <p>연결 상태를 확인한 뒤 다시 시도하세요.</p>
      <Button onClick={reset}>다시 시도</Button>
    </section>
  );
}
