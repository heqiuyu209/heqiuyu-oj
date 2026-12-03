import argparse
import json
import tempfile
import unittest
from pathlib import Path

from cutoff_rank import truncate


class CutoffRankTest(unittest.TestCase):
    def run_cutoff(self,root,rows,duration=9000,end="2030-11-28T13:00:00Z"):
        path=Path(root)
        rank=path/"rank.json"
        info=path/"info.json"
        rank.write_text(json.dumps({"status":200,"data":{"records":rows,"current":1,"pages":1,"total":len(rows)}}))
        info.write_text(json.dumps({"status":200,"data":{"id":1,"type":0,"title":"round",
            "startTime":"2026-11-22T11:00:00Z","endTime":end,"now":"2026-11-23T12:00:00Z"}}))
        return truncate(argparse.Namespace(rank=rank,contest_info=info,cid="1",duration_seconds=duration,out=path/"out"))

    def test_late_ac_changes_leader_and_does_not_invent_zero_solver_participation(self):
        rows=[{"uid":"a","rank":1,"ac":2,"submissionInfo":{"A":{"isAC":True,"ACTime":1000,"errorNum":2},
               "B":{"isAC":True,"ACTime":10000,"errorNum":0}}},
              {"uid":"b","rank":2,"ac":1,"submissionInfo":{"A":{"isAC":True,"ACTime":1500,"errorNum":0}}},
              {"uid":"c","rank":3,"ac":1,"submissionInfo":{"A":{"isAC":True,"ACTime":12000,"errorNum":0}}}]
        with tempfile.TemporaryDirectory() as root:
            report=self.run_cutoff(root,rows)
            self.assertEqual("2026-11-22T13:30:00+00:00",report["official_cutoff"])
            self.assertEqual(2,report["removed_late_solved_pairs"])
            self.assertEqual("b",report["known_solvers"][0]["uid"])
            self.assertEqual(3400,report["known_solvers"][1]["cutoff_penalty_seconds"])
            self.assertEqual(1,report["participation_unknown_users"])
            self.assertFalse(report["rating_calculation_executed"])
            self.assertFalse(report["official_population_complete"])

    def test_exact_cutoff_excluded_and_ties_preserved(self):
        rows=[{"uid":"a","rank":1,"ac":2,"submissionInfo":{"A":{"isAC":True,"ACTime":8999},"B":{"isAC":True,"ACTime":9000}}},
              {"uid":"b","rank":2,"ac":1,"submissionInfo":{"A":{"isAC":True,"ACTime":8999}}}]
        with tempfile.TemporaryDirectory() as root:
            report=self.run_cutoff(root,rows)
            self.assertEqual(1,report["removed_late_solved_pairs"])
            self.assertEqual([1,1],[r["known_solver_rank"] for r in report["known_solvers"]])
            self.assertTrue(report["official_population_complete"])

    def test_missing_ac_time_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaises(ValueError):
                self.run_cutoff(root,[{"uid":"a","rank":1,"ac":1,"submissionInfo":{"A":{"isAC":True}}}])

    def test_future_cutoff_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaises(ValueError):
                self.run_cutoff(root,[{"uid":"a","rank":1,"ac":0}],duration=200000)


    def test_cutoff_after_configured_end_is_rejected(self):
        rows=[{"uid":"a","rank":1,"ac":0}]
        with tempfile.TemporaryDirectory() as root:
            report=self.run_cutoff(root,rows,duration=7200,end="2026-11-22T13:00:00Z")
            self.assertEqual("2026-11-22T13:00:00+00:00",report["official_cutoff"])
        with tempfile.TemporaryDirectory() as root:
            with self.assertRaisesRegex(ValueError,"configured contest end"):
                self.run_cutoff(root,rows,end="2026-11-22T13:00:00Z")
            self.assertFalse((Path(root)/"out").exists())


if __name__=="__main__":
    unittest.main()
