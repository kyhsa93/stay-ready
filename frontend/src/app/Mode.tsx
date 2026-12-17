"use client";
import { usePathname } from "next/navigation";
export function Mode() {
  return (
    <span>
      {usePathname()?.startsWith("/evaluation-runs/")
        ? "효과 검증"
        : "운영자 모드"}
    </span>
  );
}
