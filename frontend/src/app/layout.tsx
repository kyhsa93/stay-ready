import { Mode } from "./Mode";
import "@fontsource/noto-sans-kr/400.css";
import "@fontsource/noto-sans-kr/700.css";
import "./style.css";
export const metadata = { title: "지점 선택 | StayReady" };
export default function Layout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="ko">
      <body>
        <header>
          <div>
            <strong>
              <svg
                width="32"
                height="32"
                viewBox="0 0 32 32"
                aria-hidden="true"
              >
                <rect width="32" height="32" rx="9" fill="#005cac" />
                <path
                  d="M8 23V9h13v5m-9 5 4 4 9-10"
                  fill="none"
                  stroke="white"
                  strokeWidth="3"
                />
              </svg>
              StayReady
            </strong>
            <Mode />
          </div>
        </header>
        <main>{children}</main>
      </body>
    </html>
  );
}
