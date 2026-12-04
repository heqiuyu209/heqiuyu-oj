"""Small, reproducible rating models. Training/calibration use Python's standard library."""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import math
from collections import defaultdict
from dataclasses import asdict, dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable


VERSION = 1


def timestamp(value: str) -> datetime:
    parsed = datetime.fromisoformat(value.strip().replace("Z", "+00:00"))
    if parsed.tzinfo is None:
        raise ValueError("timestamps must include a timezone offset")
    return parsed.astimezone(timezone.utc)


def probability(rating: float, difficulty: float, scale: float = 400) -> float:
    if not all(math.isfinite(x) for x in (rating, difficulty, scale)) or scale <= 0:
        raise ValueError("probability requires finite values and a positive scale")
    exponent = math.log(10) * (difficulty - rating) / scale
    if exponent >= 0:
        small = math.exp(-exponent)
        return small / (1 + small)
    return 1 / (1 + math.exp(exponent))


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def write_json(path: Path, payload: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2, allow_nan=False) + "\n", encoding="utf-8")


def data_origin(path: Path) -> str:
    demo = path.parent / "demo-metadata.json"
    if demo.is_file() and json.loads(demo.read_text(encoding="utf-8")).get("synthetic") is True:
        return "synthetic"
    metadata = path.parent / "export-metadata.json"
    if metadata.is_file():
        source = json.loads(metadata.read_text(encoding="utf-8"))
        return "synthetic" if source.get("synthetic") is True else source.get("data_origin", "mysql-snapshot")
    return "user-csv"


def read_csv(path: Path, required: set[str], *, source_bytes: bytes | None = None) -> list[dict[str, str]]:
    stream = (path.open(encoding="utf-8-sig", newline="") if source_bytes is None
              else io.TextIOWrapper(io.BytesIO(source_bytes), encoding="utf-8-sig", newline=""))
    with stream as handle:
        reader = csv.DictReader(handle)
        if not required.issubset(reader.fieldnames or []):
            raise ValueError(f"{path.name}: required columns: {', '.join(sorted(required))}")
        return list(reader)


@dataclass(frozen=True)
class Observation:
    uid: str
    pid: str
    session_id: str
    started_at: datetime
    ended_at: datetime
    rating: float
    solved: int
    context: str


def load_observations(path: Path, context: str, *, source_bytes: bytes | None = None) -> tuple[list[Observation], dict]:
    fields = {"uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"}
    merged: dict[tuple[str, str, str], Observation] = {}
    raw = read_csv(path, fields, source_bytes=source_bytes)
    for number, row in enumerate(raw, 2):
        if row["context"] != context:
            continue
        if not all(row[k].strip() for k in ("uid", "pid", "session_id")):
            raise ValueError(f"{path.name}:{number}: empty identity")
        start, end = timestamp(row["started_at"]), timestamp(row["ended_at"])
        rating = float(row["rating_at_start"])
        if row["solved"] not in ("0", "1") or not math.isfinite(rating) or end <= start:
            raise ValueError(f"{path.name}:{number}: invalid outcome, interval or rating")
        item = Observation(row["uid"], row["pid"], row["session_id"], start, end, rating, int(row["solved"]), context)
        key = item.uid, item.pid, item.session_id
        previous = merged.get(key)
        if previous:
            if (previous.started_at, previous.ended_at, previous.rating) != (start, end, rating):
                raise ValueError(f"{path.name}:{number}: conflicting duplicate session")
            item = Observation(item.uid, item.pid, item.session_id, start, end, rating, max(previous.solved, item.solved), context)
        merged[key] = item
    # Only the first session per user/problem: repeat practice is not an independent trial.
    first: dict[tuple[str, str], Observation] = {}
    for item in sorted(merged.values(), key=lambda x: (x.started_at, x.session_id, x.uid, x.pid)):
        first.setdefault((item.uid, item.pid), item)
    return list(first.values()), {"raw_rows": len(raw), "unique_sessions": len(merged), "first_attempts": len(first)}


def metrics(pairs: Iterable[tuple[int | float, float]]) -> dict:
    values = list(pairs)
    if not values:
        return {"count": 0, "log_loss": None, "brier": None, "calibration": []}
    loss, brier = 0.0, 0.0
    bins: dict[int, list[tuple[float, float]]] = defaultdict(list)
    for actual, predicted in values:
        p = max(1e-12, min(1 - 1e-12, predicted))
        loss -= actual * math.log(p) + (1 - actual) * math.log1p(-p)
        brier += (actual - predicted) ** 2
        bins[min(9, int(predicted * 10))].append((actual, predicted))
    calibration = [{"bin": k, "count": len(v), "predicted": sum(p for _, p in v) / len(v),
                    "observed": sum(y for y, _ in v) / len(v)} for k, v in sorted(bins.items())]
    return {"count": len(values), "log_loss": loss / len(values), "brier": brier / len(values), "calibration": calibration}


def fit_difficulty(observations: list[Observation], prior: float, scale: float, prior_sd: float,
                   minimum: float, maximum: float) -> dict:
    """MAP Rasch/1PL with fixed abilities; Gaussian prior prevents separation."""
    slope = math.log(10) / scale
    precision = 1 / prior_sd ** 2

    def derivatives(difficulty: float) -> tuple[float, float]:
        gradient, curvature = (difficulty - prior) * precision, precision
        for item in observations:
            p = probability(item.rating, difficulty, scale)
            gradient += slope * (item.solved - p)
            curvature += slope ** 2 * p * (1 - p)
        return gradient, curvature

    low, high = minimum, maximum
    for _ in range(70):
        mid = (low + high) / 2
        if derivatives(mid)[0] > 0:
            high = mid
        else:
            low = mid
    estimate = (low + high) / 2
    at_bound = derivatives(minimum)[0] >= 0 or derivatives(maximum)[0] <= 0
    sd = math.sqrt(1 / derivatives(estimate)[1])
    n, solved = len(observations), sum(x.solved for x in observations)
    lower, upper = max(minimum, estimate - 1.96 * sd), min(maximum, estimate + 1.96 * sd)
    reliable = n >= 30 and 0 < solved < n and upper - lower <= 500 and not at_bound
    return {"rating": round(estimate), "estimate": estimate, "standard_error": sd,
            "lower_95": lower, "upper_95": upper, "attempts": n, "solved": solved,
            "prior": prior, "publishable": reliable, "at_bound": at_bound,
            "status": "BOUND_LIMITED" if at_bound else "SUPPORTED" if reliable else "PROVISIONAL"}


def load_priors(path: Path | None) -> dict[str, float]:
    priors: dict[str, float] = {}
    if path:
        for row in read_csv(path, {"pid", "rating"}):
            if not row["pid"] or row["pid"] in priors:
                raise ValueError("duplicate or empty prior pid")
            value = float(row["rating"])
            if not math.isfinite(value):
                raise ValueError("invalid prior rating")
            priors[row["pid"]] = value
    return priors


def train(args: argparse.Namespace) -> dict:
    cutoff = timestamp(args.cutoff)
    items, summary = load_observations(args.events, args.context)
    # Labels must have been fully observed before training cutoff; crossing sessions are purged.
    training = [x for x in items if x.ended_at <= cutoff]
    test = [x for x in items if x.started_at >= cutoff]
    fit_only = getattr(args, "fit_only", False)
    if not training or (not test and not fit_only):
        raise ValueError("need completed training sessions and later held-out sessions")
    groups: dict[str, list[Observation]] = defaultdict(list)
    for item in training:
        groups[item.pid].append(item)
    priors = load_priors(args.priors)
    if any(not args.minimum <= value <= args.maximum for value in priors.values()):
        raise ValueError("prior ratings must be within model bounds")
    problems = {pid: fit_difficulty(rows, priors.get(pid, args.prior_rating), args.scale, args.prior_sd,
                                    args.minimum, args.maximum) for pid, rows in sorted(groups.items())}
    metadata_path = args.events.parent / "export-metadata.json"
    source_metadata = json.loads(metadata_path.read_text(encoding="utf-8")) if metadata_path.is_file() else {}
    origin = data_origin(args.events)
    embargo = ("PROVISIONAL_SYNTHETIC" if origin == "synthetic" else
               "PROVISIONAL_ASSUMED_ABILITY" if source_metadata.get("rating_assumed") else
               "PROVISIONAL_FIT_ONLY" if fit_only else None)
    if embargo:
        for item in problems.values():
            item.update(publishable=False, status=embargo)
    predictions, baseline, warm = [], [], []
    for item in [] if fit_only else test:
        prior = priors.get(item.pid, args.prior_rating)
        prediction = probability(item.rating, problems.get(item.pid, {"estimate": prior})["estimate"], args.scale)
        predictions.append((item.solved, prediction))
        baseline.append((item.solved, probability(item.rating, prior, args.scale)))
        if item.pid in problems:
            warm.append((item.solved, prediction))
    report = {"schema_version": VERSION, "model_type": "fixed-ability-1PL-MAP", "context": args.context,
              "cutoff": cutoff.isoformat(), "source_sha256": digest(args.events), "data_origin": origin, "parameters": {
                  "scale": args.scale, "prior_rating": args.prior_rating, "prior_sd": args.prior_sd,
                  "minimum": args.minimum, "maximum": args.maximum},
              "data": {**summary, "train_count": len(training), "test_count": len(test),
                       "purged_crossing_cutoff": len(items) - len(training) - len(test), "train_problems": len(groups),
                       "cold_start_test_count": len(test) - len(warm)},
              "evaluation": {"status": "NOT_EVALUATED" if fit_only else "TIME_HOLDOUT",
                             "model": metrics(predictions), "prior_baseline": metrics(baseline), "seen_problems": metrics(warm)},
              "problems": problems, "cold_start_priors": priors,
              "fit_only": fit_only, "source_metadata": source_metadata,
              "interpretation": "Attempt-conditioned full-AC difficulty; interval is a local posterior approximation conditional on fixed player ratings."}
    if args.priors:
        report["priors_sha256"] = digest(args.priors)
    args.out.mkdir(parents=True, exist_ok=True)
    write_json(args.out / "problem-model.json", report)
    with (args.out / "problem-ratings.csv").open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["pid", "rating", "lower_95", "upper_95", "attempts", "solved", "status", "publishable"])
        writer.writeheader()
        for pid, item in problems.items():
            writer.writerow({"pid": pid, **{key: item[key] for key in writer.fieldnames if key != "pid"}})
    return {"model": str(args.out / "problem-model.json"), "data": report["data"], "evaluation": report["evaluation"]}


def predict(args: argparse.Namespace) -> dict:
    model = json.loads(args.model.read_text(encoding="utf-8"))
    if model.get("schema_version") != VERSION or model.get("model_type") != "fixed-ability-1PL-MAP":
        raise ValueError("unsupported problem model")
    item = model["problems"].get(args.pid)
    difficulty = item["estimate"] if item else model.get("cold_start_priors", {}).get(args.pid, model["parameters"]["prior_rating"])
    return {"pid": args.pid, "player_rating": args.rating, "problem_rating": round(difficulty),
            "predicted_ac_probability": probability(args.rating, difficulty, model["parameters"]["scale"]),
            "status": item["status"] if item else "COLD_START", "data_origin": model.get("data_origin", "unknown"),
            "context": model["context"], "attempts": item["attempts"] if item else 0,
            "lower_95": item["lower_95"] if item else None, "upper_95": item["upper_95"] if item else None}


@dataclass(frozen=True)
class Parameters:
    initial_rating: int = 1400
    scale: float = 400
    learning_rate: float = 0.5
    newcomer_multiplier: float = 1
    newcomer_contests: int = 5

    def __post_init__(self):
        if not (0 <= self.initial_rating <= 8000 and math.isfinite(self.scale) and 100 <= self.scale <= 2000
                and math.isfinite(self.learning_rate) and 0 < self.learning_rate <= 1
                and math.isfinite(self.newcomer_multiplier) and 1 <= self.newcomer_multiplier <= 3
                and self.learning_rate * self.newcomer_multiplier <= 1 and 0 <= self.newcomer_contests <= 50):
            raise ValueError("invalid contest parameters")


@dataclass(frozen=True)
class Player:
    uid: str
    rating: int
    place: float
    rated_count: int = 0


def contest_delta(players: list[Player], parameters: Parameters = Parameters()) -> dict[str, int]:
    """Equivalent to Java SiteRatingCalculator, including integer truncation and corrections."""
    n = len(players)
    if n < 2:
        return {}
    if len({x.uid for x in players}) != n or any(not x.uid or not math.isfinite(x.place)
                                               or not 1 <= x.place <= n or x.rated_count < 0 for x in players):
        raise ValueError("invalid rating population")

    def seed(rating: int, current: Player) -> float:
        return 1 + sum(probability(other.rating, rating, parameters.scale) for other in players if other.uid != current.uid)

    changes = {}
    for player in players:
        target = math.sqrt(player.place * seed(player.rating, player))
        low, high = 0, 8000
        while high - low > 1:
            mid = (low + high) // 2
            if seed(mid, player) < target:
                high = mid
            else:
                low = mid
        rate = parameters.learning_rate * (parameters.newcomer_multiplier if player.rated_count < parameters.newcomer_contests else 1)
        changes[player.uid] = int((low - player.rating) * rate)
    correction = int(-sum(changes.values()) / n) - 1
    changes = {uid: value + correction for uid, value in changes.items()}
    strongest = sorted(players, key=lambda x: (-x.rating, x.uid))
    count = min(n, math.floor(4 * math.sqrt(n) + 0.5))
    top_correction = min(0, max(-10, int(-sum(changes[x.uid] for x in strongest[:count]) / count)))
    return {uid: value + top_correction for uid, value in changes.items()}


@dataclass(frozen=True)
class Contest:
    cid: str
    start: datetime
    end: datetime
    places: dict[str, float]


def load_contests(path: Path) -> list[Contest]:
    grouped: dict[str, list[dict]] = defaultdict(list)
    for row in read_csv(path, {"cid", "uid", "started_at", "ended_at", "place"}):
        if not row["cid"] or not row["uid"]:
            raise ValueError("empty contest/user identity")
        grouped[row["cid"]].append(row)
    contests = []
    for cid, rows in grouped.items():
        start, end = timestamp(rows[0]["started_at"]), timestamp(rows[0]["ended_at"])
        places = {row["uid"]: float(row["place"]) for row in rows}
        if len(places) != len(rows) or end <= start or any(timestamp(r["started_at"]) != start or timestamp(r["ended_at"]) != end for r in rows):
            raise ValueError(f"{cid}: inconsistent times or duplicate player")
        # Canonical fractional ranks, including exclusion of staff, are required.
        ordered = sorted(places.values())
        for index, value in enumerate(ordered):
            lo, hi = ordered.index(value), len(ordered) - ordered[::-1].index(value)
            if not math.isfinite(value) or value != (lo + 1 + hi) / 2:
                raise ValueError(f"{cid}: use consecutive places and average occupied positions for ties")
        contests.append(Contest(cid, start, end, places))
    return sorted(contests, key=lambda x: (x.end, int(x.cid) if x.cid.isdecimal() else x.cid)) if all(x.cid.isdecimal() for x in contests) else sorted(contests, key=lambda x: (x.end, x.cid))


def replay(contests: list[Contest], parameters: Parameters, train_end: datetime, validation_end: datetime,
           phase: str, max_pairs: int = 2000) -> dict:
    ratings: dict[str, int] = {}
    counts: dict[str, int] = defaultdict(int)
    scores: list[tuple[float, float]] = []
    rank_errors, per_contest, evaluated = [], [], []
    numeric_ids = all(x.cid.isdecimal() for x in contests)
    events = [(x.start, 1, x) for x in contests] + [(x.end, 0, x) for x in contests]
    for _, event_type, contest in sorted(events, key=lambda x: (x[0], x[1], int(x[2].cid) if numeric_ids else x[2].cid)):
        players = [Player(uid, ratings.get(uid, parameters.initial_rating), place, counts[uid]) for uid, place in sorted(contest.places.items())]
        # Settlement matches Java's chronological end-time replay, even for overlapping contests.
        if event_type == 0:
            changes = contest_delta(players, parameters)
            if not changes:
                continue
            for uid, change in changes.items():
                ratings[uid] = ratings.get(uid, parameters.initial_rating) + change
                counts[uid] += 1
            continue
        selected = ((phase == "validation" and contest.start >= train_end and contest.end <= validation_end)
                    or (phase == "test" and contest.start >= validation_end))
        if selected and len(players) >= 2:
            pair_count = len(players) * (len(players) - 1) // 2
            # Deterministic evenly spaced sample; identical for all candidates, bounded per contest.
            stride = max(1, math.ceil(pair_count / max_pairs))
            local, pair_index = [], 0
            for i, left in enumerate(players):
                for right in players[i + 1:]:
                    if pair_index % stride == 0:
                        actual = 1.0 if left.place < right.place else 0.0 if left.place > right.place else 0.5
                        local.append((actual, probability(left.rating, right.rating, parameters.scale)))
                    pair_index += 1
                expected_rank = 1 + sum(probability(other.rating, left.rating, parameters.scale) for other in players if other.uid != left.uid)
                rank_errors.append(abs(expected_rank - left.place) / (len(players) - 1))
            scores.extend(local)
            per_contest.append(metrics(local)["log_loss"])
            evaluated.append(contest.cid)
    return {**metrics(scores), "contest_count": len(evaluated), "contests": evaluated,
            "mean_contest_log_loss": sum(per_contest) / len(per_contest) if per_contest else None,
            "normalized_expected_rank_mae": sum(rank_errors) / len(rank_errors) if rank_errors else None}


def calibrate(args: argparse.Namespace) -> dict:
    train_end, validation_end = timestamp(args.train_end), timestamp(args.validation_end)
    if validation_end <= train_end:
        raise ValueError("validation-end must follow train-end")
    contests = load_contests(args.contests)
    if not any(len(x.places) >= 2 and x.end <= train_end for x in contests):
        raise ValueError("need multiplayer warm-up contests before train-end")
    # Fail early: no candidate may inspect held-out test results during selection.
    validation_contests = [x for x in contests if x.end <= validation_end]
    baseline = Parameters()
    candidates = {baseline}
    for scale in args.scales:
        for rate in args.learning_rates:
            for multiplier in args.newcomer_multipliers:
                if rate * multiplier <= 1:
                    candidates.add(Parameters(1400, scale, rate, multiplier, args.newcomer_contests))
    evaluated = []
    for candidate in sorted(candidates, key=lambda p: (p != baseline, p.scale, p.learning_rate, p.newcomer_multiplier)):
        result = replay(validation_contests, candidate, train_end, validation_end, "validation", args.max_pairs)
        if not result["contest_count"]:
            raise ValueError("need completed validation contests within the validation window")
        evaluated.append({"parameters": asdict(candidate), "validation": result})
    winner = min(evaluated, key=lambda x: x["validation"]["mean_contest_log_loss"])
    selected = Parameters(**winner["parameters"])
    selected_test = replay(contests, selected, train_end, validation_end, "test", args.max_pairs)
    if not selected_test["contest_count"]:
        raise ValueError("need held-out contests after validation-end")
    baseline_validation = next(x["validation"] for x in evaluated if x["parameters"] == asdict(baseline))
    report = {"schema_version": VERSION, "algorithm": "CF-style-multiplayer-Elo",
              "source_sha256": digest(args.contests), "data_origin": data_origin(args.contests), "train_end": train_end.isoformat(), "validation_end": validation_end.isoformat(),
              "selection_metric": "mean_contest_log_loss", "selected_parameters": asdict(selected),
              "validation": winner["validation"], "baseline_validation": baseline_validation,
              "test": selected_test, "baseline_test": replay(contests, baseline, train_end, validation_end, "test", args.max_pairs),
              "candidates": evaluated,
              "note": "Selection uses validation only. Test scores are reported once, never used to choose parameters. Pair metrics are dependent and do not represent independent observations."}
    args.out.mkdir(parents=True, exist_ok=True)
    write_json(args.out / "contest-calibration.json", report)
    properties = {"initial-rating": selected.initial_rating, "scale": selected.scale, "learning-rate": selected.learning_rate,
                  "newcomer-multiplier": selected.newcomer_multiplier, "newcomer-contests": selected.newcomer_contests}
    (args.out / "contest-rating-experiment.properties").write_text("# EXPERIMENT ONLY: validation-selected candidate; not approved for production deployment.\n" +
        "".join(f"site.rating.{key}={value}\n" for key, value in properties.items()), encoding="utf-8")
    return {"report": str(args.out / "contest-calibration.json"),
            "experiment_properties": str(args.out / "contest-rating-experiment.properties"),
            "deployment_recommendation": "NOT_APPROVED_AUTOMATICALLY; evaluate held-out performance and operational impact separately",
            "selected": asdict(selected),
            "validation_log_loss": report["validation"]["mean_contest_log_loss"],
            "test_log_loss": report["test"]["mean_contest_log_loss"], "baseline_test_log_loss": report["baseline_test"]["mean_contest_log_loss"]}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    irt = commands.add_parser("train", help="train a fixed-ability 1PL problem difficulty model")
    irt.add_argument("--events", type=Path, required=True)
    irt.add_argument("--context", choices=["contest", "practice"], default="contest")
    irt.add_argument("--cutoff", required=True, help="timezone-aware training/test boundary")
    irt.add_argument("--fit-only", action="store_true", help="provisional fitting without evaluation; no test metrics are reported")
    irt.add_argument("--priors", type=Path, help="pid,rating CSV known before cutoff")
    irt.add_argument("--prior-rating", type=float, default=1400)
    irt.add_argument("--prior-sd", type=float, default=400)
    irt.add_argument("--scale", type=float, default=400)
    irt.add_argument("--minimum", type=float, default=0)
    irt.add_argument("--maximum", type=float, default=8000)
    irt.add_argument("--out", type=Path, required=True)
    irt.set_defaults(action=train)
    inference = commands.add_parser("predict", help="load a trained model and predict attempted full-AC probability")
    inference.add_argument("--model", type=Path, required=True)
    inference.add_argument("--pid", required=True)
    inference.add_argument("--rating", type=float, required=True)
    inference.set_defaults(action=predict)
    elo = commands.add_parser("calibrate", help="chronologically validate contest parameters")
    elo.add_argument("--contests", type=Path, required=True)
    elo.add_argument("--train-end", required=True)
    elo.add_argument("--validation-end", required=True)
    elo.add_argument("--scales", type=float, nargs="+", default=[300, 400, 500])
    elo.add_argument("--learning-rates", type=float, nargs="+", default=[0.25, 0.5])
    elo.add_argument("--newcomer-multipliers", type=float, nargs="+", default=[1, 1.5])
    elo.add_argument("--newcomer-contests", type=int, default=5)
    elo.add_argument("--max-pairs", type=int, default=2000)
    elo.add_argument("--out", type=Path, required=True)
    elo.set_defaults(action=calibrate)
    args = parser.parse_args()
    try:
        if args.command == "train" and not (all(math.isfinite(x) for x in (args.scale, args.prior_rating, args.prior_sd, args.minimum, args.maximum))
                and args.scale > 0 and args.prior_sd > 0 and args.minimum < args.maximum and args.minimum <= args.prior_rating <= args.maximum):
            raise ValueError("invalid IRT parameters")
        if args.command == "calibrate" and args.max_pairs < 1:
            raise ValueError("max-pairs must be positive")
        print(json.dumps(args.action(args), ensure_ascii=False, indent=2, allow_nan=False))
    except (ValueError, OSError, KeyError) as error:
        parser.exit(2, f"rating: {error}\n")


if __name__ == "__main__":
    main()
