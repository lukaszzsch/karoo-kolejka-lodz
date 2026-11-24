"""Region „lodz": ŁKA + POLREGIO do Łodzi Kaliskiej, Fabrycznej i Widzewa, tylko kursy dowożące do celu."""
import datetime as dt
import gzip
import json
import shutil
import sqlite3
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import build_timetable as bt  # noqa: E402

FIXTURE = Path(__file__).parent / "fixtures" / "pdp_lodz.json"
TODAY = dt.date(2026, 10, 26)


@pytest.fixture
def schedules():
    return json.loads(FIXTURE.read_text(encoding="utf-8"))


def run(data: dict, tmp_path: Path) -> int:
    path = tmp_path / "schedules.json"
    path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
    return bt.main(["--schedules", str(path), "--out", str(tmp_path / "out"), "--today", TODAY.isoformat()])


@pytest.fixture
def con(schedules, tmp_path):
    assert run(schedules, tmp_path) == 0
    out = tmp_path / "out"
    manifest = json.loads((out / "manifest.json").read_text(encoding="utf-8"))
    db = tmp_path / "t.sqlite"
    with gzip.open(out / manifest["url"], "rb") as s, open(db, "wb") as d:
        shutil.copyfileobj(s, d)
    c = sqlite3.connect(db)
    yield c
    c.close()


def names(con):
    return {r[0] for r in con.execute("SELECT name FROM station")}


def test_default_region_is_lodz():
    assert bt.DEFAULT_REGION == "lodz"
    assert set(bt.REGIONS["lodz"].carriers) == {"ŁKA", "PR"}  # bez PKP Intercity


def test_only_lka_and_polregio(con):
    assert {r[0] for r in con.execute("SELECT DISTINCT agency FROM trip")} == {"LKA", "PR"}
    # Kaliska→Zgierz (rusza z celu), Kraków→Sieradz (bez celu), tylko-wsiadanie na Kaliskiej — odrzucone.
    assert con.execute("SELECT count(*) FROM trip").fetchone()[0] == 3
    assert "Kraków Główny" not in names(con)


def test_trimmed_after_last_target(con):
    tid = con.execute("SELECT id FROM trip WHERE agency='PR'").fetchone()[0]
    st = [r[0] for r in con.execute(
        "SELECT s.name FROM stop_time t JOIN station s ON s.id=t.station_id WHERE trip_id=? ORDER BY seq", (tid,))]
    assert st == ["Sieradz", "Pabianice", "Łódź Kaliska", "Łódź Widzew"]
    assert "Koluszki" not in names(con)


def test_pdp_ids_kept_for_delays(con):
    tid = con.execute("SELECT id FROM trip WHERE agency='PR'").fetchone()[0]
    assert con.execute("SELECT pdp_sid, pdp_oid FROM trip_date WHERE trip_id=? LIMIT 1", (tid,)).fetchone() == (2026, 3)


def test_three_default_targets(con):
    meta = dict(con.execute("SELECT key, value FROM meta").fetchall())
    assert json.loads(meta["default_targets"]) == [[1000], [1600], [1300]]
    assert "pdp-api.plk-sa.pl" in meta["source_attribution"]


def test_missing_polregio_fails(schedules, tmp_path):
    schedules["rt"] = [r for r in schedules["rt"] if r["cc"] != "PR"]
    assert run(schedules, tmp_path) == 1


def test_trim_to_targets():
    stations = {"1": {"nm": "A"}, "2": {"nm": "Łódź Kaliska"}, "3": {"nm": "B"}}
    t = lambda sid, flags=0: (None, sid, 0, 0, flags)  # noqa: E731
    assert bt.trim_to_targets([t(1), t(2), t(3)], stations) == [t(1), t(2)]
    assert bt.trim_to_targets([t(2), t(3)], stations) is None
    assert bt.trim_to_targets([t(1), t(2, bt.FLAG_NO_DROP_OFF)], stations) is None
