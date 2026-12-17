"use client";
import { Badge } from "../shared/ui";
import { useState } from "react";

function Landscape({ coast }: { coast: boolean }) {
  return (
    <svg
      viewBox="0 0 480 154"
      preserveAspectRatio="xMidYMid slice"
      aria-hidden="true"
      className="landscape"
    >
      <rect width="480" height="154" fill={coast ? "#f9e6cc" : "#d9eaf9"} />
      <circle
        cx={coast ? 350 : 128}
        cy="60"
        r="30"
        fill={coast ? "#eb9668" : "#fff8dc"}
      />
      <path
        d="M0 105Q75 38 145 90T280 96Q376 10 480 87V154H0"
        fill={coast ? "#dbc1a7" : "#9fc7de"}
      />
      <path
        d="M0 110Q60 139 150 98T340 113Q430 85 480 112V154H0"
        fill={coast ? "#639ca1" : "#548eb2"}
      />
      {coast ? (
        <path
          d="M30 128h82m-60 12h100m185-10h110m-87 11h48"
          stroke="#c5e9df"
          strokeWidth="3"
        />
      ) : null}
      <g
        transform={
          coast ? "translate(385 32) scale(-.78 .86)" : "translate(70 0)"
        }
      >
        <path fill="#244863" d="M87 154V75h175v79z" />
        {[0, 1, 2].map((i) => (
          <g
            key={i}
            transform={
              "translate(" + (90 + i * 62) + " " + (i === 1 ? 32 : 66) + ")"
            }
          >
            <rect width="58" height="98" fill="#fffaf0" />
            <rect x="38" width="20" height="98" fill="#e7d9c5" />
            <rect x="-3" y="-4" width="64" height="6" fill="#274564" />
            {[14, 34, 54, 74].map((y) => (
              <path
                key={y}
                d={"M9 " + y + "h8v11h-8z m15 0h8v11h-8z m20 0h6v11h-6z"}
                fill="#346485"
              />
            ))}
          </g>
        ))}
      </g>
      <path d="M0 140Q100 109 221 137T480 126V154H0" fill="#254e55" />
      {[54, 87, 121, 365, 392, 435].map((x, i) => (
        <path
          key={x}
          transform={"translate(" + x + " " + (i % 2 ? 78 : 99) + ")"}
          d="M0 0l-16 52H16Z"
          fill={i % 2 ? "#306865" : "#1c4b4d"}
        />
      ))}
    </svg>
  );
}
const properties = [
  { name: "지점 가", rooms: ["1203호", "1207호"] },
  { name: "지점 나", rooms: ["1207호"] },
];
export default function Home() {
  const [selected, setSelected] = useState<number | null>(null);
  return (
    <>
      <div className="date">
        2026년 12월 16일 · 수요일 <span>가상 데이터</span>
      </div>
      <h1>오늘의 입실 관리</h1>
      <p>지점을 선택해 입실 준비 상태를 확인하세요.</p>
      <div className="grid">
        {properties.map(({ name, rooms }, i) => (
          <button
            key={name}
            className="branch"
            aria-pressed={selected === i}
            onClick={() => setSelected(i)}
          >
            <Landscape coast={i === 1} />
            <span className="info">
              <strong>{name}</strong>
              <span>입실 예정 {rooms.length}건</span>
              <Badge tone="urgent">긴급 1건</Badge>
              <span aria-hidden="true">→</span>
            </span>
          </button>
        ))}
      </div>
      <div aria-live="polite">
        {selected !== null && (
          <section>
            <h2>{properties[selected].name} · 입실 예정</h2>
            <ul>
              {properties[selected].rooms.map((room) => (
                <li key={room}>
                  <strong>{room}</strong>
                  <span>16:00 입실</span>
                  {room === "1203호" ? (
                    <em>준비 완료</em>
                  ) : (
                    <>
                      <span>미준비</span>
                      <Badge tone="urgent">긴급</Badge>
                    </>
                  )}
                </li>
              ))}
            </ul>
          </section>
        )}
      </div>
    </>
  );
}
