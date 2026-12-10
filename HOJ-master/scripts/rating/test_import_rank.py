import argparse
import json
import tempfile
import unittest
from pathlib import Path

from import_rank import inspect_contest_info, preview, read_standings


class RankImportTest(unittest.TestCase):
    def write(self, root, rows, total=None):
        path = Path(root) / "rank.json"
        path.write_text(json.dumps({"status": 200, "data": {"records": rows, "current": 1,
            "pages": 1, "total": len(rows) if total is None else total}}), encoding="utf-8")
        return path

    def test_ties_convert_to_average_place_and_star_is_excluded(self):
        with tempfile.TemporaryDirectory() as root:
            path = self.write(root, [{"uid":"a","rank":1},{"uid":"b","rank":1},
                                     {"uid":"c","rank":3},{"uid":"star","rank":-1}])
            rows, metadata = read_standings(path)
            self.assertEqual(3,len(rows))
            self.assertEqual(1,metadata["starred_excluded"])
            self.assertEqual({"a":1.5,"b":1.5,"c":3.0},metadata["places"])
            report = preview(argparse.Namespace(rank=path,cid="1",assumed_rating=1400,out=Path(root)/"out"))
            self.assertEqual(report["results"][0]["delta"],report["results"][1]["delta"])
            self.assertTrue(report["rating_assumed"])
            self.assertFalse(report["publishable"])
            self.assertEqual("NOT_EVALUATED",report["evaluation"]["status"])

    def test_partial_page_and_duplicate_users_are_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            path = self.write(root,[{"uid":"a","rank":1}],total=2)
            with self.assertRaises(ValueError):
                read_standings(path)
            path = self.write(root,[{"uid":"a","rank":1},{"uid":"a","rank":1}])
            with self.assertRaises(ValueError):
                read_standings(path)

    def test_filtered_ranks_and_hidden_results_are_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            path = self.write(root,[{"uid":"a","rank":2},{"uid":"b","rank":3}])
            with self.assertRaises(ValueError):
                read_standings(path)
            path = self.write(root,[{"uid":"a","rank":1,"submissionInfo":{"A":{"tryNum":1}}}])
            with self.assertRaises(ValueError):
                read_standings(path)

    def test_attempted_and_solved_users_do_not_count_repeated_submissions(self):
        with tempfile.TemporaryDirectory() as root:
            path = self.write(root,[{"uid":"a","rank":1,"total":10,"ac":1,"submissionInfo":{"A":{"isAC":True,"errorNum":9}}},
                                   {"uid":"b","rank":2,"total":6,"ac":0,"submissionInfo":{"A":{"errorNum":6}}}])
            report = preview(argparse.Namespace(rank=path,cid="1",assumed_rating=1400,out=Path(root)/"out"))
            self.assertEqual({"attempted_users":2,"solved_users":1,"unsolved_attempted_users":1},report["problem_stats"]["A"])
            self.assertEqual(16,report["total_submissions_in_rank"])

    def test_open_contest_cannot_be_marked_training_ready_and_ids_must_match(self):
        with tempfile.TemporaryDirectory() as root:
            info = Path(root)/"info.json"
            info.write_text(json.dumps({"status":200,"data":{"id":1258,"status":0,"count":29,"type":0,
                "startTime":"2026-11-22T11:00:00+00:00","endTime":"2030-11-28T13:00:00+00:00",
                "now":"2026-11-23T12:31:45+00:00","duration":126756000}}))
            context = inspect_contest_info(info,"1258")
            self.assertEqual("RUNNING",context["lifecycle"])
            self.assertEqual(126756000,context["duration_seconds"])
            self.assertTrue(context["duration_matches_config"])
            self.assertFalse(context["eligible_for_training"])
            rank = self.write(root,[{"uid":"a","rank":1},{"uid":"b","rank":2}])
            result = preview(argparse.Namespace(rank=rank,cid="1258",contest_info=info,assumed_rating=1400,out=Path(root)/"out"))
            self.assertFalse(result["training_ready"])
            self.assertEqual("RUNNING",result["contest_info"]["lifecycle"])
            with self.assertRaises(ValueError):
                inspect_contest_info(info,"1259")


if __name__ == "__main__":
    unittest.main()
