"""Generate explicitly synthetic data to exercise training, never production rating labels."""
import argparse
import csv
import json
import random
from datetime import datetime, timedelta, timezone
from pathlib import Path

from rating_model import probability


def generate(out: Path, seed: int = 20261123):
    rng = random.Random(seed)
    out.mkdir(parents=True, exist_ok=True)
    start = datetime(2026, 1, 1, tzinfo=timezone.utc)
    abilities = {f"demo-user-{i:03}": rng.gauss(1400, 350) for i in range(120)}
    difficulties = {f"demo-task-{i:02}": 700 + i * 100 for i in range(16)}
    event_fields = ["uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"]
    with (out / "events.csv").open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=event_fields)
        writer.writeheader()
        for i, (uid, ability) in enumerate(abilities.items()):
            # Different users hold out future outcomes for the same tasks.
            when = start + timedelta(days=i // 4)
            for pid, difficulty in difficulties.items():
                writer.writerow({"uid": uid, "pid": pid, "session_id": f"demo-{i}", "started_at": when.isoformat(),
                    "ended_at": (when + timedelta(hours=3)).isoformat(), "rating_at_start": round(ability),
                    "solved": int(rng.random() < probability(ability, difficulty)), "context": "contest"})
    with (out / "contests.csv").open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["cid", "uid", "started_at", "ended_at", "place"])
        writer.writeheader()
        for i in range(30):
            participants = rng.sample(list(abilities), 24)
            performances = sorted(participants, key=lambda uid: abilities[uid] + rng.gauss(0, 180), reverse=True)
            when = start + timedelta(days=i)
            for rank, uid in enumerate(performances, 1):
                writer.writerow({"cid": str(i + 1), "uid": uid, "started_at": when.isoformat(),
                    "ended_at": (when + timedelta(hours=3)).isoformat(), "place": rank})
    metadata = {"synthetic": True, "seed": seed, "problem_true_difficulties": difficulties,
                "problem_cutoff": "2026-01-21T00:00:00Z", "contest_train_end": "2026-01-11T00:00:00Z",
                "contest_validation_end": "2026-01-21T00:00:00Z",
                "warning": "This data demonstrates algorithm execution only; it is not evidence of accuracy on HOJ users."}
    (out / "demo-metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"synthetic": True, "out": str(out), "attempts": 1920, "contests": 30, "seed": seed}))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path(__file__).parent / "data" / "demo")
    parser.add_argument("--seed", type=int, default=20261123)
    args = parser.parse_args()
    generate(args.out, args.seed)
