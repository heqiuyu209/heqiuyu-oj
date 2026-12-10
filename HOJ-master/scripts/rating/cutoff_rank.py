"""Recover known solved standings at a human-confirmed cutoff without inventing failed-attempt timestamps."""
import argparse
import csv
import math
from datetime import timedelta
from pathlib import Path

from import_rank import inspect_contest_info, read_standings
from rating_model import digest, timestamp, write_json


def truncate(args) -> dict:
    info = inspect_contest_info(args.contest_info, args.cid)
    if not math.isfinite(args.duration_seconds) or args.duration_seconds <= 0:
        raise ValueError("duration-seconds must be positive and finite")
    if info["rule_type"] != 0:
        raise ValueError("cutoff recovery currently supports individual ACM standings only")
    start = timestamp(info["start"])
    if args.duration_seconds > (timestamp(info["end"]) - start).total_seconds():
        raise ValueError("confirmed cutoff cannot follow the configured contest end")
    cutoff = start + timedelta(seconds=args.duration_seconds)
    if cutoff > timestamp(info["snapshot_at"]):
        raise ValueError("confirmed cutoff is after the provided snapshot; no final results available yet")
    rows, population = read_standings(args.rank)
    known_solvers, unknown = [], []
    total_original_ac, late_ac = 0, 0
    late_examples, matched_timely_ac = [], []
    for row in rows:
        solved, penalty, removed = 0, 0, 0
        all_ac = 0
        for display, problem in row.get("submissionInfo", {}).items():
            if problem.get("isAC") is not True:
                continue
            all_ac += 1
            if "ACTime" not in problem:
                raise ValueError("accepted result has no first-AC time")
            elapsed = float(problem["ACTime"])
            errors = float(problem.get("errorNum", 0))
            if not math.isfinite(elapsed) or elapsed < 0 or not math.isfinite(errors) or errors < 0 or errors != int(errors):
                raise ValueError("invalid elapsed time or pre-AC error count")
            if elapsed < args.duration_seconds:
                solved += 1
                penalty += elapsed + errors * 1200
                matched_timely_ac.append({"uid":row["uid"],"display_id":display,"first_ac_elapsed_seconds":elapsed})
            else:
                removed += 1
                late_examples.append({"uid":row["uid"],"display_id":display,"first_ac_elapsed_seconds":elapsed})
        if all_ac != row.get("ac"):
            raise ValueError("per-problem accepted count does not match row ac count")
        total_original_ac += all_ac
        late_ac += removed
        result = {"uid":row["uid"],"username":row.get("username", ""),"original_rank":row["rank"],
                  "original_ac":all_ac,"cutoff_ac":solved,"cutoff_penalty_seconds":penalty,"removed_late_ac":removed}
        if solved:
            known_solvers.append(result)
        else:
            result["reason"] = "no timely AC; pre-cutoff participation cannot be inferred from aggregate failed results"
            unknown.append(result)
    known_solvers.sort(key=lambda x: (-x["cutoff_ac"], x["cutoff_penalty_seconds"], x["uid"]))
    previous_score, competition_rank = None, 0
    for index, result in enumerate(known_solvers, 1):
        score = result["cutoff_ac"], result["cutoff_penalty_seconds"]
        if score != previous_score:
            competition_rank = index
            previous_score = score
        result["known_solver_rank"] = competition_rank
    report = {"schema_version":1,"contest_id":args.cid,"title":info["title"],
              "cutoff_authority":"user-confirmed original duration", "official_duration_seconds":args.duration_seconds,
              "start":start.isoformat(),"official_cutoff":cutoff.isoformat(),"configured_end":info["end"],
              "rank_sha256":digest(args.rank),"contest_info_sha256":digest(args.contest_info),
              "provided_participants":population["participants"],"known_timely_solvers":len(known_solvers),
              "participation_unknown_users":len(unknown),"original_solved_pairs":total_original_ac,
              "timely_solved_pairs":total_original_ac-late_ac,"removed_late_solved_pairs":late_ac,
              "known_solvers":known_solvers,"unknown_participants":unknown,
              "timely_first_ac_evidence":matched_timely_ac,"removed_first_ac_evidence":late_examples,
              "penalty_rule":"first timely AC elapsed seconds + 1200 * recorded errors before that first AC, matching HOJ",
              "reconstruction":"only solved-count and solved-task penalty recoverable; failed-only attempts lack timestamps",
              "official_population_complete":len(unknown)==0,"rating_calculation_executed":False,
              "training_ready":False,"publishable":False,
              "next_input":"complete judged submissions with timestamps, or a server-exported rank at the original cutoff"}
    args.out.mkdir(parents=True, exist_ok=True)
    write_json(args.out / "cutoff-review.json",report)
    fields=["known_solver_rank","uid","username","original_rank","original_ac","cutoff_ac","cutoff_penalty_seconds","removed_late_ac"]
    with (args.out / "cutoff-known-solvers.csv").open("w",encoding="utf-8-sig",newline="") as handle:
        writer=csv.DictWriter(handle,fieldnames=fields)
        writer.writeheader()
        writer.writerows(known_solvers)
    return report


if __name__ == "__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rank",type=Path,required=True)
    parser.add_argument("--contest-info",type=Path,required=True)
    parser.add_argument("--cid",required=True)
    parser.add_argument("--duration-seconds",type=float,required=True)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    try:
        report=truncate(args)
        print({key:report[key] for key in ("official_cutoff","provided_participants","known_timely_solvers",
              "participation_unknown_users","timely_solved_pairs","removed_late_solved_pairs","rating_calculation_executed")})
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f"cutoff review: {error}\n")
