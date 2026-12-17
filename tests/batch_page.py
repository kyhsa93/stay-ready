import re
from pathlib import Path


def test_batch_page():
    root = Path(__file__).resolve().parents[1]
    code = next(root.glob("backend/src/main/**/JdbcBatchQueue.kt")).read_text()
    query = code.split("fun pending(", 1)[1].split("override fun", 1)[0]
    assert "scheduled_property_check" in query and "ORDER BY" in query
    assert re.search(r"\bLIMIT\s+", query, re.I), "대기 작업 전체 조회 금지"
