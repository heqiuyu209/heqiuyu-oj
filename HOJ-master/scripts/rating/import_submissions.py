"""Merge complete HOJ submission pages, rebuild ACM standings at a confirmed cutoff, and export IRT trials."""
import argparse
import csv
import json
from collections import Counter, defaultdict
from datetime import timedelta
from pathlib import Path

from import_rank import inspect_contest_info, read_standings
from rating_model import Parameters, Player, contest_delta, digest, timestamp, write_json


PENALTY = {-3, -1, 1, 2, 3}
VALID_TRIAL = PENALTY | {0, 8}
# SiteRatingManager.ready blocks NULL and 4, 5, 6, 7, 9, 10, 15.
SETTLED = VALID_TRIAL | {-2, -4}
# These failed submissions can appear in the extended scoreboard without a penalty,
# but the backend will not settle a contest if they occurred during the rated window.
EXTENDED_REPLAYABLE = SETTLED | {4, 10}


def read_pages(paths: list[Path], cid: str) -> tuple[list[dict], dict]:
    if not paths:
        raise ValueError("at least one submission page is required")
    pages, expected, records, ids, sources = {}, None, [], set(), []
    for path in paths:
        response = json.loads(path.read_text(encoding="utf-8-sig"))
        if isinstance(response, str):
            response = json.loads(response)
        if response.get("status") != 200:
            raise ValueError(f"{path.name}: submission business status must be 200")
        data = response["data"]
        signature = data["total"], data["size"], data["pages"]
        total, size, page_count = signature
        current = data["current"]
        if any(type(x) is not int for x in (*signature, current)) or total < 0 or size < 1 or page_count < 1:
            raise ValueError("invalid pagination metadata")
        if page_count != max(1, (total + size - 1) // size) or not 1 <= current <= page_count:
            raise ValueError("pagination metadata is inconsistent")
        if expected is not None and signature != expected:
            raise ValueError("page totals or sizes changed; capture a consistent set of pages")
        expected = signature
        if current in pages:
            raise ValueError("duplicate page number")
        rows = data["records"]
        if not isinstance(rows, list) or len(rows) != min(size, total - (current - 1) * size):
            raise ValueError("page record count does not match metadata")
        for row in rows:
            if str(row.get("cid")) != str(cid):
                raise ValueError("submission belongs to another contest")
            if not row.get("uid") or not row.get("cpid") or not row.get("displayId") or type(row.get("submitId")) is not int:
                raise ValueError("submission identity or contest problem identity is missing")
            if row["submitId"] in ids:
                raise ValueError("duplicate submission across pages; capture pages again")
            timestamp(row["submitTime"])
            ids.add(row["submitId"])
        pages[current] = len(rows)
        records.extend(rows)
        sources.append({"page":current,"sha256":digest(path),"records":len(rows)})
    if set(pages) != set(range(1, expected[2] + 1)) or len(records) != expected[0]:
        raise ValueError("missing pages; a partial response cannot reconstruct final standings")
    records.sort(key=lambda row: (timestamp(row["submitTime"]), row["submitId"]))
    # A contest problem must have exactly one display letter and vice versa.
    by_cpid, by_display = {}, {}
    for row in records:
        cpid, display = str(row["cpid"]), row["displayId"]
        if (cpid in by_cpid and by_cpid[cpid] != display) or (display in by_display and by_display[display] != cpid):
            raise ValueError("contest problem IDs and display IDs disagree")
        by_cpid[cpid], by_display[display] = display, cpid
    return records, {"complete":True,"total":len(records),"pages":len(pages),"sources":sorted(sources,key=lambda x:x["page"])}


def require_settled_outcome(row: dict, allowed_statuses=SETTLED) -> None:
    status = row.get("status")
    if type(status) is not int or status not in allowed_statuses:
        raise ValueError(f"submission {row['submitId']} has a pending, unsettled or unknown outcome (status={status!r})")


def rebuild(records: list[dict], eligible: set[str], start, cutoff, exact_ac_elapsed: dict | None = None,
            *, extended: bool = False) -> tuple[list[dict], dict]:
    users = {}
    for row in records:
        when = timestamp(row["submitTime"])
        if row["uid"] not in eligible or not start <= when < cutoff:
            continue
        require_settled_outcome(row, EXTENDED_REPLAYABLE if extended else SETTLED)
        user = users.setdefault(row["uid"], {"uid":row["uid"],"username":row.get("username", ""),
                                           "submissions":0,"ac":0,"penalty_seconds":0,"problems":{}})
        user["submissions"] += 1
        state = user["problems"].setdefault(str(row["cpid"]), {"display_id":row["displayId"],
            "title":row.get("title", ""),"solved":False,"errors_before_ac":0,"valid_trial":False,
            "attempts":0,"first_ac_submit_id":None,"first_ac_time":None,"first_ac_elapsed_seconds":None})
        state["attempts"] += 1
        if row["status"] in VALID_TRIAL:
            state["valid_trial"] = True
        if state["solved"]:
            continue
        if row["status"] == 0:
            elapsed = (when - start).total_seconds()
            if elapsed != int(elapsed):
                raise ValueError("subsecond submit times require matching HOJ contest_record.time; export that field first")
            elapsed = (exact_ac_elapsed or {}).get(row["submitId"], int(elapsed))
            state.update(solved=True,first_ac_submit_id=row["submitId"],first_ac_time=row["submitTime"],
                         first_ac_elapsed_seconds=int(elapsed))
            user["ac"] += 1
            user["penalty_seconds"] += int(elapsed) + 1200 * state["errors_before_ac"]
        elif row["status"] in PENALTY:
            state["errors_before_ac"] += 1
    standings = sorted(users.values(), key=lambda user: (-user["ac"],user["penalty_seconds"],user["uid"]))
    begin = 0
    while begin < len(standings):
        end = begin + 1
        while end < len(standings) and (standings[end]["ac"],standings[end]["penalty_seconds"]) == (standings[begin]["ac"],standings[begin]["penalty_seconds"]):
            end += 1
        place = (begin + 1 + end) / 2
        for user in standings[begin:end]:
            user.update(rank=begin+1,place=place)
        begin = end
    trials = {f"{user['uid']}:{cpid}":state for user in standings for cpid,state in user["problems"].items() if state["valid_trial"]}
    return standings, {"participants":len(standings),"submissions":sum(user["submissions"] for user in standings),
                       "solved_pairs":sum(user["ac"] for user in standings),"valid_trials":len(trials)}


def align_ac_elapsed(standings: list[dict], rank_rows: list[dict]) -> tuple[dict, dict]:
    """Keep authoritative contest_record elapsed seconds after first-AC identity/count/error checks."""
    supplied={row["uid"]:row for row in rank_rows}
    matched, differences = {}, Counter()
    for user in standings:
        row=supplied[user["uid"]]
        if user["ac"]!=row.get("ac") or user["submissions"]!=row.get("total"):
            raise ValueError("submission counts/accepted counts do not match the extended scoreboard snapshot")
        for state in user["problems"].values():
            if not state["solved"]:
                continue
            given=row.get("submissionInfo", {}).get(state["display_id"], {})
            recorded=given.get("ACTime")
            if given.get("isAC") is not True or type(recorded) is not int or recorded<0 or given.get("errorNum",0)!=state["errors_before_ac"]:
                raise ValueError("first-AC outcome, elapsed or penalty errors do not match scoreboard")
            difference=state["first_ac_elapsed_seconds"]-recorded
            if difference not in (0,1):
                raise ValueError("scoreboard elapsed differs from first submission by more than second precision")
            matched[state["first_ac_submit_id"]]=recorded
            differences[difference]+=1
    return matched,{"matched_first_ac":len(matched),"submit_elapsed_minus_rank_elapsed":dict(differences),
                   "elapsed_source":"authoritative ACTime of matching first AC; submission timestamp is rounded to seconds by the API"}


def compare_extended(standings: list[dict], rank_rows: list[dict]) -> list[dict]:
    rebuilt = {user["uid"]:user for user in standings}
    differences = []
    for row in rank_rows:
        user = rebuilt.get(row["uid"])
        if user is None:
            differences.append({"uid":row["uid"],"field":"missing_user"})
            continue
        for field, supplied, actual in (("ac",row.get("ac"),user["ac"]),
                                         ("penalty_seconds",row.get("totalTime"),user["penalty_seconds"]),
                                         ("submissions",row.get("total"),user["submissions"])):
            if supplied != actual:
                differences.append({"uid":row["uid"],"field":field,"rank_value":supplied,"rebuilt_value":actual})
        for state in user["problems"].values():
            given = row.get("submissionInfo", {}).get(state["display_id"], {})
            if state["solved"] and (given.get("isAC") is not True or given.get("ACTime") != state["first_ac_elapsed_seconds"]
                                    or given.get("errorNum",0) != state["errors_before_ac"]):
                differences.append({"uid":row["uid"],"field":"first_ac","display_id":state["display_id"]})
    return differences


def write_csv(path: Path, fields: list[str], rows: list[dict]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w",encoding="utf-8-sig",newline="") as handle:
        writer=csv.DictWriter(handle,fieldnames=fields,extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def import_data(args) -> dict:
    info=inspect_contest_info(args.contest_info,args.cid)
    cutoff_info=json.loads(args.official_cutoff.read_text(encoding="utf-8-sig"))
    if str(cutoff_info.get("contest_id")) != str(args.cid):
        raise ValueError("official cutoff is for another contest")
    start,cutoff=timestamp(info["start"]),timestamp(cutoff_info["official_cutoff"])
    if timestamp(cutoff_info["start"]) != start or cutoff<=start or cutoff>timestamp(info["snapshot_at"]):
        raise ValueError("official interval does not match contest start or is unfinished")
    configured_end=timestamp(info["end"])
    if cutoff>configured_end:
        raise ValueError("official cutoff cannot follow the configured contest end")
    if (cutoff-start).total_seconds()!=cutoff_info["official_duration_seconds"]:
        raise ValueError("official cutoff duration disagrees with its timestamps")
    if info["rule_type"]!=0:
        raise ValueError("submission reconstruction supports individual ACM contests only")
    if info["seal_rank"] is True:
        seal_start=timestamp(info["seal_rank_time"]) if info["seal_rank_time"] else None
        auto_unsealed=info["auto_real_rank"] is True and timestamp(info["snapshot_at"])>configured_end
        if (seal_start is None or seal_start<cutoff) and not auto_unsealed:
            raise ValueError("sealed standings may hide official submissions; need a snapshot with verified complete visibility")
    rows,page_info=read_pages(args.pages,args.cid)
    # A user with only unfinished submissions may have no visible rank row yet.
    # Validate the official window before using the scoreboard population as a filter.
    for row in rows:
        when=timestamp(row["submitTime"])
        if start <= when < cutoff:
            require_settled_outcome(row)
        if abs((when-cutoff).total_seconds())<1:
            raise ValueError("submission at the exact cutoff may be rounded; export millisecond contest_record.submit_time to decide inclusion")
    rank_rows,population=read_standings(args.rank)
    eligible={row["uid"] for row in rank_rows}
    # Full extended replay must match the previously captured rank snapshot before trusting the cutoff replay.
    snapshot_end=timestamp(info["snapshot_at"])+timedelta(microseconds=1)
    extended,extended_summary=rebuild(rows,eligible,start,snapshot_end,extended=True)
    exact_ac_elapsed,time_alignment=align_ac_elapsed(extended,rank_rows)
    extended,extended_summary=rebuild(rows,eligible,start,snapshot_end,exact_ac_elapsed,extended=True)
    differences=compare_extended(extended,rank_rows)
    if differences:
        raise ValueError("full submission replay disagrees with supplied scoreboard: "+json.dumps(differences[:5]))
    official,summary=rebuild(rows,eligible,start,cutoff,exact_ac_elapsed)
    parameters=Parameters(initial_rating=args.assumed_rating)
    deltas=contest_delta([Player(user["uid"],args.assumed_rating,user["place"]) for user in official],parameters)
    for user in official:
        user.update(old_rating_assumed=args.assumed_rating,delta=deltas.get(user["uid"],0),
                    new_rating_preview=args.assumed_rating+deltas.get(user["uid"],0))
    excluded=Counter(row["uid"] for row in rows if row["uid"] not in eligible)
    late=[row for row in rows if row["uid"] in eligible and timestamp(row["submitTime"])>=cutoff]
    usernames={row["uid"]:row.get("username", "") for row in rows}
    data_origin="user-provided-complete-contest-submissions"
    events=[]
    catalog={str(row["cpid"]):{"display_id":row["displayId"],"title":row.get("title", ""),
                                "global_pid":row.get("pid")} for row in rows}
    for user in official:
        for cpid,state in user["problems"].items():
            if state["valid_trial"]:
                # The all-site pid is hidden by this API. Scope this task identity to the contest.
                events.append({"uid":user["uid"],"pid":f"contest:{args.cid}:cpid:{cpid}","session_id":f"contest:{args.cid}",
                    "started_at":start.isoformat(),"ended_at":cutoff.isoformat(),"rating_at_start":args.assumed_rating,
                    "solved":int(state["solved"]),"context":"contest"})
    catalog_rows=[]
    for cpid,item in sorted(catalog.items(),key=lambda pair:pair[1]["display_id"]):
        states=[user["problems"][cpid] for user in official if cpid in user["problems"] and user["problems"][cpid]["valid_trial"]]
        catalog_rows.append({"pid":f"contest:{args.cid}:cpid:{cpid}","cpid":cpid,**item,
            "attempted_users":len(states),"solved_users":sum(state["solved"] for state in states),
            "unsolved_users":sum(not state["solved"] for state in states)})
    args.data_out.mkdir(parents=True,exist_ok=True)
    args.out.mkdir(parents=True,exist_ok=True)
    write_csv(args.data_out/"events.csv",["uid","pid","session_id","started_at","ended_at","rating_at_start","solved","context"],events)
    write_csv(args.data_out/"contests.csv",["cid","uid","started_at","ended_at","place"],
              [{"cid":args.cid,"uid":user["uid"],"started_at":start.isoformat(),"ended_at":cutoff.isoformat(),"place":user["place"]} for user in official])
    write_csv(args.out/"cutoff-rating-preview.csv",["rank","uid","username","ac","penalty_seconds","submissions",
              "place","old_rating_assumed","delta","new_rating_preview"],official)
    write_csv(args.out/"problem-trials.csv",["pid","cpid","display_id","title","global_pid","attempted_users","solved_users","unsolved_users"],catalog_rows)
    write_csv(args.data_out/"all-submissions.csv",["submitId","uid","username","cid","cpid","displayId","title","submitTime","status"],rows)
    report={"schema_version":1,"contest_id":args.cid,"title":info["title"],"data_origin":data_origin,
            "start":start.isoformat(),"official_cutoff":cutoff.isoformat(),"cutoff_authority":cutoff_info["authority"],
            "page_integrity":page_info,"extended_rank_verified":True,"extended_summary":extended_summary,
            "first_ac_time_alignment":time_alignment,
            "official_summary":summary,"eligible_users_without_timely_submissions":
                [{"uid":uid,"username":usernames.get(uid,"")} for uid in sorted(eligible-{user["uid"] for user in official})],
            "excluded_not_in_rank":[{"uid":uid,"username":usernames.get(uid,""),"submissions":count} for uid,count in sorted(excluded.items())],
            "excluded_official_rows":sum(row["uid"] not in eligible and start<=timestamp(row["submitTime"])<cutoff for row in rows),
            "eligible_late_submissions":len(late),"status_counts":dict(Counter(str(row["status"]) for row in rows)),
            "eligibility_source":"provided complete unstarred scoreboard; active account eligibility is not requeried",
            "rating_assumed":True,"assumed_rating":args.assumed_rating,"historical_ability_verified":False,
            "official_population_complete_for_snapshot":True,"rating_preview_executed":True,"publishable":False,
            "parameter_training_executed":False,"accuracy_evaluation_executed":False,
            "problems":catalog_rows,"standings":official,
            "label_definition":"one attempted user/task trial; full AC by original cutoff; compile/system-only attempts excluded",
            "global_problem_identity_verified":all(item["global_pid"] is not None for item in catalog_rows)}
    write_json(args.out/"submission-review.json",report)
    write_json(args.data_out/"export-metadata.json",{key:report[key] for key in ("data_origin","rating_assumed","assumed_rating",
        "historical_ability_verified","start","official_cutoff","label_definition","global_problem_identity_verified")})
    return report


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pages",type=Path,nargs="+",required=True)
    parser.add_argument("--rank",type=Path,required=True)
    parser.add_argument("--contest-info",type=Path,required=True)
    parser.add_argument("--official-cutoff",type=Path,required=True)
    parser.add_argument("--cid",required=True)
    parser.add_argument("--assumed-rating",type=int,required=True)
    parser.add_argument("--data-out",type=Path,required=True)
    parser.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    try:
        report=import_data(args)
        print(json.dumps({key:report[key] for key in ("official_summary","eligible_late_submissions",
            "excluded_not_in_rank","eligible_users_without_timely_submissions","extended_rank_verified","problems")},ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f"submission import: {error}\n")
