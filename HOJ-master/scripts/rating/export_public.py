"""Capture a named user's public judged submissions for a small, explicitly provisional fitting probe."""
import argparse
import csv
import json
import math
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen

from rating_model import timestamp, write_json


VALID = {-3, -1, 0, 1, 2, 3, 8}


def get_json(url):
    request = Request(url, headers={"Accept": "application/json", "User-Agent": "HOJ-Rating-ReadOnly/1"})
    with urlopen(request, timeout=25) as response:
        data = json.load(response)
    if data.get("status") != 200:
        raise ValueError(f"public API returned business status {data.get('status')}: {data.get('msg')}")
    return data["data"]


def export(args):
    parsed = urlsplit(args.base_url)
    if parsed.scheme != "https" or not parsed.netloc or parsed.query or parsed.fragment or parsed.username:
        raise ValueError("base-url must be a plain HTTPS website origin")
    if not math.isfinite(args.assumed_rating):
        raise ValueError("assumed-rating must be finite")
    root = args.base_url.rstrip("/")
    args.out.mkdir(parents=True, exist_ok=True)
    records, topics, sources = [], [], []
    for problem_id in args.problems:
        detail_url = root + "/api/get-problem-detail?" + urlencode({"problemId": problem_id})
        detail = get_json(detail_url)["problem"]
        page, submission_count = 1, 0
        while True:
            query = {"problemID": problem_id, "completeProblemID": "true", "username": args.username,
                     "onlyMine": "false", "limit": 50, "currentPage": page}
            url = root + "/api/get-submission-list?" + urlencode(query)
            result = get_json(url)
            sources.append(url)
            for row in result["records"]:
                if row.get("username") == args.username and row.get("pid") == detail["id"] and row.get("cid") == 0:
                    records.append({key: row.get(key) for key in ("submitId", "uid", "pid", "displayPid", "username", "title", "submitTime", "status", "cid")})
                    submission_count += 1
            if page >= result.get("pages", 1):
                break
            if page >= 20:
                raise ValueError("more than 1000 records; use a database export for complete history")
            page += 1
        topics.append({"pid": str(detail["id"]), "problemId": detail["problemId"], "title": detail["title"],
                       "createdAt": detail.get("gmtCreate"), "source": detail_url, "submission_count": submission_count})
    captured = datetime.now(timezone.utc)
    first = {}
    for row in sorted(records, key=lambda x: (timestamp(x["submitTime"]), x["submitId"])):
        if row["status"] in VALID:
            first.setdefault((row["uid"], row["pid"]), row)
    fields = ["uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"]
    with (args.out / "events.csv").open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        for row in first.values():
            if timestamp(row["submitTime"]) >= captured:
                raise ValueError("submission timestamp is no earlier than capture; check server clock")
            # These timestamps bound the snapshot, not the time spent solving the problem.
            writer.writerow({"uid": row["uid"], "pid": row["pid"], "session_id": f"public-first:{row['submitId']}",
                "started_at": row["submitTime"], "ended_at": captured.isoformat(), "rating_at_start": args.assumed_rating,
                "solved": int(row["status"] == 0), "context": "practice"})
    write_json(args.out / "public-submissions.json", {"captured_at": captured.isoformat(), "topics": topics, "records": records})
    metadata = {"data_origin": "public-api", "captured_at": captured.isoformat(), "rating_assumed": True,
                "assumed_rating": args.assumed_rating, "historical_ability_verified": False, "topics": topics,
                "sources": sources, "records": len(records), "first_judged_observations": len(first),
                "outcome_definition": "first valid judged submission, not eventual practice-session AC",
                "time_definition": "submission-to-snapshot bounds; not solving duration",
                "note": "Real verdicts with an explicitly assumed ability. Intended for fit-only pipeline checks; no accuracy evaluation or publishable ratings."}
    write_json(args.out / "export-metadata.json", metadata)
    return metadata


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--username", required=True)
    parser.add_argument("--problems", nargs="+", required=True)
    parser.add_argument("--assumed-rating", type=float, required=True, help="explicit unverified ability for a pipeline probe")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    try:
        print(json.dumps(export(args), ensure_ascii=False, indent=2))
    except (ValueError, OSError, KeyError) as error:
        parser.exit(2, f"public export: {error}\n")
