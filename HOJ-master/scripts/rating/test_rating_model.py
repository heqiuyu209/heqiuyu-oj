"""Focused regressions: identification, time leakage, replay and cross-language parity."""
import argparse
import csv
import json
import math
import random
import shutil
import subprocess
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from rating_model import (Contest, Observation, Parameters, Player, calibrate, contest_delta,
                          fit_difficulty, load_contests, load_observations, predict, probability, replay, train)


BASE = datetime(2026, 1, 1, tzinfo=timezone.utc)


class DifficultyTest(unittest.TestCase):
    def observation(self, uid, solved, rating=1400):
        return Observation(uid, "1", "s", BASE, BASE + timedelta(hours=3), rating, solved, "contest")

    def test_probability_direction_and_extremes(self):
        self.assertEqual(0.5, probability(1400, 1400))
        self.assertAlmostEqual(10 / 11, probability(1800, 1400))
        self.assertGreater(probability(1800, 1400), probability(1200, 1400))
        self.assertEqual(0, probability(-1e100, 1e100))

    def test_recovers_known_difficulty_from_different_abilities(self):
        rng = random.Random(8)
        observations = []
        for i in range(3000):
            rating = rng.uniform(900, 2100)
            observations.append(self.observation(str(i), int(rng.random() < probability(rating, 1650)), rating))
        model = fit_difficulty(observations, 1400, 400, 400, 0, 8000)
        self.assertLess(abs(model["estimate"] - 1650), 50)
        self.assertTrue(model["publishable"])
        self.assertLess(model["lower_95"], 1650)
        self.assertGreater(model["upper_95"], 1650)

    def test_separation_and_no_data_shrink_to_prior(self):
        empty = fit_difficulty([], 1400, 400, 400, 0, 8000)
        self.assertAlmostEqual(1400, empty["estimate"])
        self.assertFalse(empty["publishable"])
        easy = fit_difficulty([self.observation(str(i), 1) for i in range(100)], 1400, 400, 400, 0, 8000)
        hard = fit_difficulty([self.observation(str(i), 0) for i in range(100)], 1400, 400, 400, 0, 8000)
        self.assertLess(easy["estimate"], 1400)
        self.assertGreater(hard["estimate"], 1400)
        self.assertFalse(easy["publishable"])
        self.assertTrue(math.isfinite(hard["standard_error"]))

    def test_fit_only_reports_no_accuracy_and_labels_assumed_ability(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            events = root / "events.csv"
            events.write_text("uid,pid,session_id,started_at,ended_at,rating_at_start,solved,context\n"
                "a,1,s,2026-01-01T00:00:00Z,2026-01-01T03:00:00Z,1400,1,practice\n", encoding="utf-8")
            (root / "export-metadata.json").write_text(json.dumps({"data_origin":"public-api","rating_assumed":True}))
            args = argparse.Namespace(events=events, context="practice", cutoff="2026-01-02T00:00:00Z", priors=None,
                prior_rating=1400, prior_sd=400, scale=400, minimum=0, maximum=8000, out=root / "out")
            with self.assertRaises(ValueError):
                train(args)
            args.fit_only = True
            result = train(args)
            self.assertEqual("NOT_EVALUATED",result["evaluation"]["status"])
            self.assertIsNone(result["evaluation"]["model"]["log_loss"])
            self.assertEqual(0,result["evaluation"]["model"]["count"])
            model = json.loads((root / "out" / "problem-model.json").read_text())
            self.assertEqual("public-api",model["data_origin"])
            self.assertEqual("PROVISIONAL_ASSUMED_ABILITY",model["problems"]["1"]["status"])
            self.assertFalse(model["problems"]["1"]["publishable"])

    def test_publication_gate_applies_to_both_artifacts_after_sample_threshold(self):
        for case, status, publishable, origin, fit_only in (
            ("evaluated", "SUPPORTED", True, "user-csv", False),
            ("demo", "PROVISIONAL_SYNTHETIC", False, "synthetic", False),
            ("export", "PROVISIONAL_SYNTHETIC", False, "synthetic", False),
            ("fit", "PROVISIONAL_FIT_ONLY", False, "user-csv", True),
        ):
            with self.subTest(case=case), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                events = root / "events.csv"
                with events.open("w", encoding="utf-8", newline="") as stream:
                    writer = csv.writer(stream)
                    writer.writerow(["uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"])
                    for i in range(40):
                        writer.writerow([i, "p", "s", "2026-01-01T00:00:00Z", "2026-01-01T02:00:00Z", 1400, i % 2, "contest"])
                    writer.writerow(["held-out", "p", "t", "2026-01-03T00:00:00Z", "2026-01-03T02:00:00Z", 1400, 1, "contest"])
                if case == "demo":
                    (root / "demo-metadata.json").write_text('{"synthetic": true}', encoding="utf-8")
                if case == "export":
                    (root / "export-metadata.json").write_text('{"synthetic": true, "data_origin": "user-csv"}', encoding="utf-8")
                out = root / "out"
                train(argparse.Namespace(events=events, context="contest", cutoff="2026-01-02T00:00:00Z",
                    priors=None, prior_rating=1400, prior_sd=400, scale=400, minimum=0, maximum=8000,
                    out=out, fit_only=fit_only))
                model = json.loads((out / "problem-model.json").read_text(encoding="utf-8"))
                self.assertEqual(origin, model["data_origin"])
                self.assertIs(publishable, model["problems"]["p"]["publishable"])
                self.assertEqual(status, model["problems"]["p"]["status"])
                with (out / "problem-ratings.csv").open(encoding="utf-8", newline="") as stream:
                    row, = csv.DictReader(stream)
                self.assertEqual(("40", status, str(publishable)), (row["attempts"], row["status"], row["publishable"]))

    def test_dedup_and_time_boundary_purge(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "events.csv"
            fields = ["uid", "pid", "session_id", "started_at", "ended_at", "rating_at_start", "solved", "context"]
            rows = [
                ["a", "1", "one", "2026-01-01T00:00:00Z", "2026-01-01T03:00:00Z", 1400, 0, "contest"],
                ["a", "1", "one", "2026-01-01T00:00:00Z", "2026-01-01T03:00:00Z", 1400, 1, "contest"],
                ["a", "1", "repeat", "2026-01-03T00:00:00Z", "2026-01-03T03:00:00Z", 1800, 1, "contest"],
                ["b", "1", "cross", "2026-01-01T23:00:00Z", "2026-01-02T03:00:00Z", 1400, 0, "contest"],
                ["c", "1", "test", "2026-01-03T00:00:00Z", "2026-01-03T03:00:00Z", 1400, 0, "contest"],
            ]
            with path.open("w", newline="") as handle:
                writer = csv.writer(handle); writer.writerow(fields); writer.writerows(rows)
            observations, counts = load_observations(path, "contest")
            self.assertEqual(3, len(observations))
            self.assertEqual(1, next(x for x in observations if x.uid == "a").solved)
            result = train(argparse.Namespace(events=path, context="contest", cutoff="2026-01-02T00:00:00Z", priors=None,
                prior_rating=1400, prior_sd=400, scale=400, minimum=0, maximum=8000, out=Path(directory) / "out"))
            self.assertEqual(1, result["data"]["train_count"])
            self.assertEqual(1, result["data"]["test_count"])
            self.assertEqual(1, result["data"]["purged_crossing_cutoff"])
            model = json.loads((Path(directory) / "out" / "problem-model.json").read_text())
            self.assertEqual(1, model["problems"]["1"]["attempts"])
            inference = predict(argparse.Namespace(model=Path(directory) / "out" / "problem-model.json", pid="1", rating=1400))
            self.assertAlmostEqual(probability(1400,model["problems"]["1"]["estimate"]),inference["predicted_ac_probability"])
            cold = predict(argparse.Namespace(model=Path(directory) / "out" / "problem-model.json", pid="new", rating=1400))
            self.assertEqual("COLD_START",cold["status"])
            self.assertEqual(0.5,cold["predicted_ac_probability"])


class ContestTest(unittest.TestCase):
    def test_newcomer_gain_and_default_properties(self):
        players = [Player("a", 1400, 1), Player("b", 1400, 2)]
        old = contest_delta(players)
        fast = contest_delta(players, Parameters(newcomer_multiplier=1.5))
        self.assertGreater(old["a"], 0)
        self.assertLess(old["b"], 0)
        self.assertGreater(fast["a"], old["a"])
        experienced = [Player("a", 1400, 1, 5), Player("b", 1400, 2, 5)]
        self.assertEqual(old, contest_delta(experienced, Parameters(newcomer_multiplier=1.5)))

    def test_ties_and_invalid_inputs(self):
        players = [Player("a", 1400, 1.5), Player("b", 1400, 1.5), Player("c", 1800, 3)]
        deltas = contest_delta(players)
        self.assertEqual(deltas["a"], deltas["b"])
        self.assertEqual(deltas, contest_delta(list(reversed(players))))
        with self.assertRaises(ValueError):
            contest_delta([Player("a", 1400, float("nan")), Player("b", 1400, 2)])
        with self.assertRaises(ValueError):
            Parameters(learning_rate=0.8, newcomer_multiplier=2)

    def test_overlap_uses_start_snapshot_then_end_order_settlement(self):
        # A and B start before either finishes; C must observe both end-time updates.
        a = Contest("1", BASE, BASE + timedelta(hours=3), {"a": 1, "b": 2})
        b = Contest("2", BASE + timedelta(hours=1), BASE + timedelta(hours=2), {"a": 2, "b": 1})
        c = Contest("3", BASE + timedelta(hours=4), BASE + timedelta(hours=5), {"a": 1, "b": 2})
        result = replay([a, b, c], Parameters(), BASE + timedelta(hours=4), BASE + timedelta(hours=6), "validation")
        after_b = contest_delta([Player("a", 1400, 2), Player("b", 1400, 1)])
        after_a = contest_delta([Player("a", 1400 + after_b["a"], 1, 1), Player("b", 1400 + after_b["b"], 2, 1)])
        expected = probability(1400 + after_b["a"] + after_a["a"], 1400 + after_b["b"] + after_a["b"])
        self.assertAlmostEqual(-math.log(expected), result["log_loss"])

    def test_selection_does_not_use_held_out_results(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "contests.csv"

            def write(reverse_test):
                with path.open("w", newline="") as handle:
                    writer = csv.writer(handle); writer.writerow(["cid", "uid", "started_at", "ended_at", "place"])
                    for day in range(6):
                        for uid, place in [("a", 1), ("b", 2)]:
                            if day >= 4 and reverse_test:
                                place = 3 - place
                            writer.writerow([day + 1, uid, (BASE + timedelta(days=day)).isoformat(),
                                (BASE + timedelta(days=day, hours=3)).isoformat(), place])

            arguments = argparse.Namespace(contests=path, train_end="2026-01-03T00:00:00Z", validation_end="2026-01-05T00:00:00Z",
                scales=[300, 400], learning_rates=[0.25, 0.5], newcomer_multipliers=[1, 1.5], newcomer_contests=5, max_pairs=2000,
                out=Path(directory) / "out")
            write(False); first = calibrate(arguments)
            write(True); second = calibrate(arguments)
            self.assertEqual(first["selected"], second["selected"])
            self.assertEqual(first["validation_log_loss"], second["validation_log_loss"])
            self.assertNotEqual(first["test_log_loss"], second["test_log_loss"])
            self.assertEqual("NOT_APPROVED_AUTOMATICALLY; evaluate held-out performance and operational impact separately",
                             first["deployment_recommendation"])
            self.assertTrue((arguments.out / "contest-rating-experiment.properties").is_file())
            self.assertFalse((arguments.out / "contest-rating.properties").exists())
            self.assertIn("EXPERIMENT ONLY", (arguments.out / "contest-rating-experiment.properties").read_text())

    def test_single_player_contest_is_loaded_for_non_rating_observations(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory)/"contests.csv"
            path.write_text("cid,uid,started_at,ended_at,place\n1,a,2026-01-01T00:00:00Z,2026-01-01T03:00:00Z,1\n")
            contests=load_contests(path)
            self.assertEqual(1,len(contests))
            self.assertEqual({"a":1.0},contests[0].places)
            self.assertEqual({},contest_delta([Player("a",1400,1)]))

    def test_reject_noncanonical_tied_places(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "contests.csv"
            path.write_text("cid,uid,started_at,ended_at,place\n1,a,2026-01-01T00:00:00Z,2026-01-01T03:00:00Z,1\n1,b,2026-01-01T00:00:00Z,2026-01-01T03:00:00Z,1\n")
            with self.assertRaises(ValueError):
                load_contests(path)

    @staticmethod
    def javac_target_args(javac_version):
        parts = javac_version.split(".")
        major = int(parts[0])
        if major == 1 and len(parts) > 1:
            major = int(parts[1])
        return ["--release", "8"] if major >= 9 else ["-source", "1.8", "-target", "1.8"]

    def test_javac_arguments_support_jdk8_and_newer(self):
        self.assertEqual(["-source", "1.8", "-target", "1.8"], self.javac_target_args("1.8.0_402"))
        self.assertEqual(["-source", "1.8", "-target", "1.8"], self.javac_target_args("8.0.402"))
        self.assertEqual(["--release", "8"], self.javac_target_args("9.0.1"))
        self.assertEqual(["--release", "8"], self.javac_target_args("26.0.1"))

    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "JDK needed for Python/Java parity")
    def test_matches_java_for_random_populations_and_calibrated_parameters(self):
        source = Path(__file__).resolve().parents[2] / "hoj-springboot" / "DataBackup" / "src" / "main" / "java" / "top" / "hcode" / "hoj" / "manager" / "oj" / "SiteRatingCalculator.java"
        with tempfile.TemporaryDirectory() as directory:
            harness = Path(directory) / "Parity.java"
            harness.write_text('''import java.util.*;
import top.hcode.hoj.manager.oj.SiteRatingCalculator;
public class Parity {
  public static void main(String[] args) {
    SiteRatingCalculator.Parameters p = new SiteRatingCalculator.Parameters(1400, Double.parseDouble(args[0]), Double.parseDouble(args[1]), Double.parseDouble(args[2]), 5);
    List<SiteRatingCalculator.Player> players = new ArrayList<>();
    for (int i=3;i<args.length;i++) { String[] s=args[i].split(":"); players.add(new SiteRatingCalculator.Player(s[0],Integer.parseInt(s[1]),Double.parseDouble(s[2]),Integer.parseInt(s[3]))); }
    Map<String,Integer> d=SiteRatingCalculator.contest(players,p); for (String uid:new TreeSet<>(d.keySet())) System.out.println(uid+"="+d.get(uid));
  }
}''', encoding="utf-8")
            version = subprocess.run(["javac", "-version"], check=True, capture_output=True, text=True)
            compiler_version = (version.stderr or version.stdout).strip().split()[-1]
            subprocess.run(["javac", *self.javac_target_args(compiler_version), "-d", directory, str(source), str(harness)], check=True, capture_output=True)
            rng = random.Random(17)
            for _ in range(12):
                size = rng.randint(2, 12)
                params = Parameters(scale=rng.choice([300, 400, 500]), learning_rate=rng.choice([0.25, 0.5]), newcomer_multiplier=rng.choice([1, 1.5]))
                players = [Player(str(i), rng.randint(-200, 3000), i + 1, rng.randint(0, 8)) for i in range(size)]
                result = subprocess.run(["java", "-cp", directory, "Parity", str(params.scale), str(params.learning_rate), str(params.newcomer_multiplier)] +
                    [f"{p.uid}:{p.rating}:{p.place}:{p.rated_count}" for p in players], check=True, capture_output=True, text=True)
                java = {line.split("=")[0]: int(line.split("=")[1]) for line in result.stdout.strip().splitlines()}
                self.assertEqual(java, contest_delta(players, params))


if __name__ == "__main__":
    unittest.main(verbosity=2)
