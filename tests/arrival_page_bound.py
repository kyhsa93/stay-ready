"""SC-01·11 목록 경로에서 기존 전체 적재 호출을 금지한다."""

import re
from pathlib import Path


def test_page_does_not_materialize_daily_list():
    root = Path(__file__).resolve().parents[1]
    source = root / "backend/src/main/kotlin/stayready/readiness/application/query/ListArrivalsQueryHandler.kt"
    assert not re.search(r"arrivals\s*\.\s*findAll\s*\(", source.read_text()), (
        "페이지 조회에 당일 전체 예약 적재 경로가 남아 있다"
    )
