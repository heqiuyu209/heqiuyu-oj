"""Validate a complete pasted HOJ standings response and calculate an explicitly assumed-rating preview."""
import argparse
import csv
import json
import math
from collections import Counter, defaultdict
from dataclasses import asdict
from pathlib import Path

from rating_model import Parameters, Player, contest_delta, digest, timestamp, write_json


def inspect_contest_info(path: Path | None, cid: str) -> dict:
    if path is None:
        return {"lifecycle": "UNVERIFIED", "completed_by_snapshot": False, "eligible_for_training": False}
    response = json.loads(path.read_text(encoding="utf-8-sig"))
    if response.get("status") != 200 or str(response["data"].get("id")) != str(cid):
        raise ValueError("contest-info must be a successful response for the same contest")
    info = response["data"]
    start, end, now = (timestamp(info[key]) for key in ("startTime", "endTime", "now"))
    if end <= start:
        raise ValueError("contest end must follow start")
    lifecycle = "SCHEDULED" if now < start else "RUNNING" if now < end else "ENDED"
    actual_duration = int((end - start).total_seconds())
    return {"title": info.get("title"), "lifecycle": lifecycle, "reported_status": info.get("status"),
            "snapshot_at": now.isoformat(), "start": start.isoformat(), "end": end.isoformat(),
            "duration_seconds": actual_duration, "duration_matches_config": info.get("duration") == actual_duration,
            "registered_count": info.get("count"), "rule_type": info.get("type"),
            "seal_rank": info.get("sealRank"), "seal_rank_time": info.get("sealRankTime"), "auto_real_rank": info.get("autoRealRank"),
            "completed_by_snapshot": now >= end, "rated_flag": info.get("rated"),
            "eligible_for_training": False,
            "reason": "contest is still open" if now < end else "final standings, judging completion and rating eligibility still require verification",
            "source_sha256": digest(path)}


def read_standings(path: Path) -> tuple[list[dict], dict]:
    response = json.loads(path.read_text(encoding="utf-8-sig"))
    if isinstance(response, str):
        response = json.loads(response)
    if response.get("status") != 200:
        raise ValueError("standings business status must be 200")
    data = response["data"]
    records = data["records"]
    if not isinstance(records, list) or data.get("pages") != 1 or data.get("current") != 1 or len(records) != data.get("total"):
        raise ValueError("need a complete single-page standings response; increase page size or merge pages first")
    if len({r.get("uid") for r in records}) != len(records) or any(not r.get("uid") for r in records):
        raise ValueError("empty or duplicate user; disable concerned-user duplicates before exporting")
    participants = []
    stars = 0
    for row in records:
        rank = float(row["rank"])
        if not math.isfinite(rank) or rank != int(rank) or rank == 0:
            raise ValueError("rank must be an integer competition rank or -1 for a starred participant")
        if rank < 0:
            if rank != -1:
                raise ValueError("unknown negative rank")
            stars += 1
            continue
        if not isinstance(row.get("submissionInfo", {}), dict):
            raise ValueError("invalid per-problem submission information")
        if any("tryNum" in info for info in row.get("submissionInfo", {}).values()):
            raise ValueError("sealed scoreboard contains hidden results; export an unsealed standings response")
        participants.append(row)
    participants.sort(key=lambda x: x["rank"])
    # HOJ uses competition ranks (1,1,3); convert ties to average occupied positions.
    places = {}
    grouped = defaultdict(list)
    for row in participants:
        grouped[row["rank"]].append(row)
    occupied = 0
    for rank, group in sorted(grouped.items()):
        if rank != occupied + 1:
            raise ValueError("nonconsecutive competition ranks; filtered standings cannot represent a complete rating population")
        place = (occupied + 1 + occupied + len(group)) / 2
        for row in group:
            places[row["uid"]] = place
        occupied += len(group)
    return participants, {"provided_records": len(records), "participants": len(participants),
                          "starred_excluded": stars, "places": places}


def preview(args) -> dict:
    contest_info = inspect_contest_info(getattr(args, "contest_info", None), args.cid)
    rows, population = read_standings(args.rank)
    if len(rows) < 2:
        raise ValueError("at least two rated participants required")
    parameters = Parameters(initial_rating=args.assumed_rating)
    players = [Player(row["uid"], args.assumed_rating, population["places"][row["uid"]]) for row in rows]
    deltas = contest_delta(players, parameters)
    problem_stats = defaultdict(lambda: {"attempted_users": 0, "solved_users": 0})
    results = []
    for row in rows:
        for display, info in row.get("submissionInfo", {}).items():
            problem_stats[display]["attempted_users"] += 1
            if info.get("isAC") is True:
                problem_stats[display]["solved_users"] += 1
        results.append({"uid": row["uid"], "username": row.get("username", ""), "rank": row["rank"],
                        "place": population["places"][row["uid"]], "ac": row.get("ac"), "total_time": row.get("totalTime"),
                        "old_rating_assumed": args.assumed_rating, "delta": deltas[row["uid"]],
                        "new_rating_preview": args.assumed_rating + deltas[row["uid"]]})
    report = {"schema_version": 1, "contest_id_supplied": args.cid, "data_origin": "user-provided-standings-response",
              "source_sha256": digest(args.rank), "complete_response": True,
              "participants": population["participants"], "starred_excluded": population["starred_excluded"],
              "rank_ties": {str(rank): count for rank, count in Counter(r["rank"] for r in rows).items() if count > 1},
              "scope": "provided scoreboard; official eligibility, end-time inclusion and prior ratings not verified",
              "rating_assumed": True, "historical_ability_verified": False, "publishable": False,
              "parameters": asdict(parameters), "total_submissions_in_rank": sum(r.get("total", 0) for r in rows),
              "contest_info": contest_info, "training_ready": False,
              "total_solved_pairs": sum(r.get("ac", 0) for r in rows),
              "problem_stats": {display: {**stats, "unsolved_attempted_users": stats["attempted_users"] - stats["solved_users"]}
                                for display, stats in sorted(problem_stats.items())},
              "results": results, "evaluation": {"status": "NOT_EVALUATED", "reason": "one observed contest, no future holdout"}}
    args.out.mkdir(parents=True, exist_ok=True)
    write_json(args.out / "contest-preview.json", report)
    with (args.out / "contest-rating-preview.csv").open("w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(results[0]))
        writer.writeheader()
        writer.writerows(results)
    with (args.out / "problem-stats.csv").open("w", encoding="utf-8-sig", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["display_id", "attempted_users", "solved_users", "unsolved_attempted_users"])
        writer.writeheader()
        writer.writerows({"display_id": display, **stats} for display, stats in report["problem_stats"].items())
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rank", type=Path, required=True)
    parser.add_argument("--cid", required=True, help="contest ID supplied separately; rank JSON itself may lack it")
    parser.add_argument("--contest-info", type=Path, help="get-contest-info response for lifecycle checks")
    parser.add_argument("--assumed-rating", type=int, required=True, help="explicit common starting assumption, not a measured rating")
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = preview(args)
        print(json.dumps({"participants": result["participants"], "assumed_rating": args.assumed_rating,
                          "contest_info": result["contest_info"],
                          "first": result["results"][0], "last": result["results"][-1],
                          "problem_stats": result["problem_stats"], "report": str(args.out / "contest-preview.json")},
                         ensure_ascii=False, indent=2))
    except (ValueError, OSError, KeyError, TypeError) as error:
        parser.exit(2, f"rank import: {error}\n")
