import { PropertyAccess } from "./PropertyAccess";
export default function Home() {
  return (
    <>
      <div className="date">
        지점 선택 <span>가상 데이터</span>
      </div>
      <h1>오늘의 입실 관리</h1>
      <p>지점을 선택해 입실 준비 상태를 확인하세요.</p>
      <PropertyAccess />
    </>
  );
}
