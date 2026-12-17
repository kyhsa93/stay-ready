"""제품의 상태별 PNG·ARIA 쌍을 확인한다. 실제 비교는 Playwright에서 수행한다."""

from pathlib import Path
from struct import unpack

import pytest

BASE = Path(__file__).resolve().parents[2] / "frontend/ui/baselines"
SIZES = [(360, 800), (390, 844), (768, 1024), (1280, 720), (1440, 900), (1920, 1080)]
PRODUCT = {
    "arrivals": "일반 대기 준비 완료",
    "arrivals-loading": "조회 중",
    "arrivals-empty": "조건에 맞는 예약이 없습니다",
    "arrivals-error": "다시 조회",
    "arrivals-long": "오늘의 입실 예약",
    "arrivals-many": "오늘의 입실 예약",
    "approval-dialog": "dialog ",
    "arrivals-filtered": "긴급 미준비",
    "recovery-conflict": "이 제안은 더 이상 유효하지 않습니다",
    "change-empty": "대체 가능 객실 없음",
}


@pytest.mark.parametrize("name", PRODUCT)
@pytest.mark.parametrize("width,height", SIZES)
def test_product_snapshots(name, width, height):
    key = f"{name}-{width}x{height}"
    assert not key.startswith("fixture-")
    png = BASE / f"{key}.png"
    aria = BASE / f"{key}.aria.yml"
    assert png.is_file() and aria.is_file(), key
    with png.open("rb") as stream:
        header = stream.read(24)
    assert header.startswith(b"\x89PNG\r\n\x1a\n")
    w, h = unpack(">II", header[16:24])
    assert w == width and h >= height
    tree = aria.read_text(encoding="utf-8")
    assert "운영자 모드" in tree and PRODUCT[name] in tree
    if name == "arrivals-many":
        assert tree.count("- listitem:") == 200
    if name == "arrivals-long":
        assert any(len(line.strip()) >= 64 for line in tree.splitlines() if "예약 " in line)
