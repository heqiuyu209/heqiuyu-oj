"""Offline pilot allocation and scoring, using pseudonymous participant IDs.

assign reads a pre-consented roster (uid, stratum, consent, eligible) and a frozen
seed. score takes one frozen JSON export containing assignments, two sealed HOJ
problem IDs, a 40-minute test window, attendance, final judgments, timing and
billing observations. Timestamps are Unix milliseconds; intervals are half open.
Missing participants stay in the denominator. See the isolated test for a sample.
"""
import argparse
import json
import math
import random
import statistics
from collections import defaultdict
from pathlib import Path


def allocate(roster, seed, experiment):
    arms = {"planning": ("RULE", "AGENT"), "preference": ("CONTROL", "MEMORY")}[experiment]
    if not seed:
        raise ValueError("Freeze a private randomization seed before allocation")
    groups = defaultdict(list)
    seen = set()
    for row in roster:
        uid = row["uid"]
        if not uid or uid in seen:
            raise ValueError("Each participant must occur once")
        seen.add(uid)
        if row["consent"] is True and row["eligible"] is True:
            groups[row["stratum"]].append(uid)
    output = []
    for level, members in sorted(groups.items()):
        rng = random.Random(f"{experiment}/{seed}/{level}")
        members.sort()
        rng.shuffle(members)
        offset = rng.randrange(2)
        for i, uid in enumerate(members):
            output.append({"uid": uid, "stratum": level, "arm": arms[(i + offset) % 2]})
    return sorted(output, key=lambda row: row["uid"])


def ratio(n, d):
    return {"numerator": n, "denominator": d, "value": n / d if d else None}


def quantile(values, fraction):
    return sorted(values)[max(0, math.ceil(len(values) * fraction) - 1)] if values else None


def groups(report, arms):
    result = {arm: [] for arm in arms}
    seen = set()
    for row in report["assignments"]:
        if row["uid"] in seen or row["arm"] not in arms:
            raise ValueError("Invalid frozen assignment")
        seen.add(row["uid"])
        result[row["arm"]].append(row)
    if not all(result.values()):
        raise ValueError("Both randomized arms must have participants")
    return result


def interval(rows, scores, rng):
    strata = defaultdict(list)
    for row in rows:
        strata[row["stratum"], row["arm"]].append(scores[row["uid"]] / 2)
    levels = {row["stratum"] for row in rows}
    if any(len(strata[level, arm]) < 2 for level in levels for arm in ("RULE", "AGENT")):
        return None
    draws = []
    for _ in range(5000):
        arm_draws = defaultdict(list)
        for (_, arm), values in strata.items():
            arm_draws[arm].extend(rng.choices(values, k=len(values)))
        draws.append(statistics.mean(arm_draws["AGENT"]) - statistics.mean(arm_draws["RULE"]))
    return [quantile(draws, .025), quantile(draws, .975)]


def planning(report):
    by_arm = groups(report, ("RULE", "AGENT"))
    cohort = {row["uid"] for rows in by_arm.values() for row in rows}
    test = report["test"]
    problems = set(test["problemIds"])
    if len(problems) != 2 or len(test["problemIds"]) != 2 or test["endMs"] - test["startMs"] != 40 * 60_000:
        raise ValueError("Freeze two distinct problems and the common 40 minute window")
    if not all(test.get(key) is True for key in ("sealed", "hintsDisabled", "excludedFromTraining")):
        raise ValueError("Missing sealed test controls")
    if test["day"] != 7 or not report.get("snapshotVersion") or report["asOfMs"] < test["endMs"]:
        raise ValueError("Reports need a completed day-seven snapshot")
    attended = set(report["attended"])
    if not attended <= cohort:
        raise ValueError("Unknown attendee")
    accepted = defaultdict(set)
    seen = set()
    for submission in report["judgments"]:
        if submission["source"] != "HOJ" or submission["testId"] != test["id"]:
            continue
        uid = submission["uid"]
        if uid not in cohort or submission["pid"] not in problems:
            continue
        if submission["submitId"] in seen:
            raise ValueError("Export exactly one final judgment per submission ID")
        seen.add(submission["submitId"])
        if submission["observedMs"] > report["asOfMs"]:
            raise ValueError("Judgment after the frozen snapshot")
        if test["startMs"] <= submission["submittedMs"] < test["endMs"] and submission["verdict"] == "AC":
            if uid not in attended:
                raise ValueError("Sealed submission has no attendance record")
            accepted[uid].add(submission["pid"])
    scores = {uid: len(accepted[uid]) for uid in cohort}
    budget = report["planningLimitMs"]
    if budget <= 0:
        raise ValueError("Freeze a positive planning time limit")
    timing = report["timing"]
    arms = {}
    for arm, members in by_arm.items():
        ids = [r["uid"] for r in members]
        n = len(ids)
        arrivals = len(set(ids) & attended)
        solved = sum(scores[uid] for uid in ids)
        elapsed, successes, missing_timing = [], 0, 0
        waits, costs, incomplete_cost = [], [], []
        for uid in ids:
            observation = timing.get(uid, {})
            start, end = observation.get("enteredMs"), observation.get("displayedMs")
            if start is None:
                missing_timing += 1
            if start is not None and end is not None and end < start:
                raise ValueError("Negative time-to-draft")
            finished = start is not None and end is not None and end - start <= budget
            successes += int(finished)
            elapsed.append(end - start if finished else budget)
            waits.extend(observation.get("runWaitMs", []))
            cost = observation.get("sevenDayModelYuan")
            if cost is None:
                incomplete_cost.append(uid)
            elif not math.isfinite(cost) or cost < 0:
                raise ValueError("Invalid invoiced model cost")
            else:
                costs.append(cost)
        arms[arm] = {"students": n, "primary": ratio(solved, 2*n), "attendance": ratio(arrivals, n),
                     "attendees": ratio(solved, 2*arrivals), "missingCouldSolveAll": ratio(solved+2*(n-arrivals), 2*n),
                     "draftWithinLimit": ratio(successes, n), "missingStart": missing_timing,
                     "medianTimeMs": statistics.median(elapsed), "p95RunWaitMs": quantile(waits, .95),
                     "costCoverage": ratio(len(costs), n), "meanCostYuan": None if incomplete_cost else sum(costs)/n}
    rule, agent = arms["RULE"], arms["AGENT"]
    delta = agent["primary"]["value"] - rule["primary"]["value"]
    ci = interval(report["assignments"], scores, random.Random(report["analysisSeed"]))
    speed = 1 - agent["medianTimeMs"]/rule["medianTimeMs"] if rule["medianTimeMs"] else None
    extra = None if agent["meanCostYuan"] is None or rule["meanCostYuan"] is None else agent["meanCostYuan"]-rule["meanCostYuan"]
    return {"arms": arms, "snapshotVersion": report["snapshotVersion"], "asOfMs": report["asOfMs"],
            "difference": delta, "studentBootstrapCI95": ci, "relativeTimeReduction": speed,
            "missingSensitivityBounds": [agent["primary"]["value"]-rule["missingCouldSolveAll"]["value"],
                                         agent["missingCouldSolveAll"]["value"]-rule["primary"]["value"]],
            "incrementalYuanPerRandomizedStudent": extra,
            "learningGate": None if ci is None else delta >= .05 and ci[0] > 0,
            "planningGate": None if speed is None or extra is None or agent["p95RunWaitMs"] is None else
            speed >= .2 and extra <= .2 and agent["p95RunWaitMs"] <= 15_000}


def preferences(report):
    arms = {}
    complete = True
    for arm, members in groups(report, ("CONTROL", "MEMORY")).items():
        repeat = violations = active = misuse = seen = 0
        for member in members:
            opportunities = report["opportunities"].get(member["uid"], [])
            if len(opportunities) > 2 or len({o["session"] for o in opportunities}) != len(opportunities):
                raise ValueError("Each participant has two distinct planning opportunities")
            for o in opportunities:
                if o["session"] not in (1, 2):
                    raise ValueError("Invalid opportunity")
                if o["session"] == 2:
                    seen += 1
                    repeat += int(o["reentered"] is True)
                active += int(o["hadValidPreference"] is True)
                violations += int(o["hadValidPreference"] is True and o["violated"] is True)
                misuse += int(o["usedDeletedPreference"] is True)
            complete &= len(opportunities) == 2
        arms[arm] = {"secondSessionCoverage": ratio(seen, len(members)), "reentered":ratio(repeat,seen),
                     "violations":ratio(violations,active), "deletedPreferenceUses":misuse}
    a, b = arms["CONTROL"], arms["MEMORY"]
    baseline = a["reentered"]["value"]
    repeat = b["reentered"]["value"]
    change = 1-repeat/baseline if baseline and repeat is not None else None
    v0, v1 = a["violations"]["value"], b["violations"]["value"]
    return {"arms":arms, "relativeRepeatReduction":change, "retain":None if not complete or None in (change,v0,v1)
            else change >= .2 and v1 <= v0 and b["deletedPreferenceUses"] == 0}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("assign", "score"))
    parser.add_argument("experiment", choices=("planning", "preference"))
    parser.add_argument("input", type=Path)
    parser.add_argument("--seed", help="Previously frozen allocation seed")
    args = parser.parse_args()
    data = json.loads(args.input.read_text(encoding="utf-8"))
    if args.action == "assign":
        result = allocate(data, args.seed, args.experiment)
    else:
        result = planning(data) if args.experiment == "planning" else preferences(data)
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()

