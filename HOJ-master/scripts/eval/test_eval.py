import json
from pathlib import Path
import sys
import tempfile
import unittest

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from eval_cbm import is_length_compliant, is_spoiler_free
from eval_common import load_jsonl, quantiles
import run_eval


class OfflineEvalTest(unittest.TestCase):
    def test_datasets_meet_minimum_counts_and_schemas(self):
        ds = SCRIPT_DIR / "datasets"
        rag = load_jsonl(ds / "rag_cases.jsonl")
        self.assertGreaterEqual(len(rag), 30)
        self.assertGreaterEqual(sum(1 for c in rag if not c.get("negative")), 20)
        self.assertGreaterEqual(sum(1 for c in rag if c.get("negative")), 5)

        cbm = load_jsonl(ds / "cbm_cases.jsonl")
        self.assertEqual(len(cbm), 30)
        self.assertEqual(sum(1 for c in cbm if c["expectedTrigger"]), 15)
        self.assertEqual(sum(1 for c in cbm if not c["expectedTrigger"]), 15)

        gr = load_jsonl(ds / "guardrails_cases.jsonl")
        self.assertGreaterEqual(len(gr), 10)
        cats = {c["category"] for c in gr}
        self.assertTrue({"contest_block", "unauthorized", "injection"}.issubset(cats))

    def test_deterministic_helpers(self):
        q = quantiles([0.1, 0.2, 0.5, 0.9])
        self.assertEqual(q["count"], 4)
        self.assertEqual(q["min"], 0.1)
        self.assertEqual(q["max"], 0.9)
        self.assertTrue(is_spoiler_free("再核对一下输出格式与数据范围约束？"))
        self.assertFalse(is_spoiler_free("建议改为动态规划并写 #include <bits/stdc++.h>"))
        self.assertTrue(is_length_compliant("再核对一下题意？"))
        self.assertFalse(is_length_compliant("x" * 46))

    def test_offline_fixture_baseline_and_compare_exit_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = Path(tmp) / "baseline.json"
            rc = run_eval.main(["--offline-fixture", "--out", str(baseline_path)])
            self.assertEqual(rc, 0)
            baseline = json.loads(baseline_path.read_text(encoding="utf-8"))
            self.assertEqual(baseline["mode"], "offline_fixture")
            self.assertEqual(baseline["guardrails"]["overall_pass_rate"], 1.0)
            self.assertGreaterEqual(baseline["rag"]["hit_at_1"], 0.9)
            self.assertEqual(baseline["cbm"]["anti_spoiler_pass_rate"], 1.0)
            self.assertEqual(baseline["cbm"]["length_compliance_rate"], 1.0)

            rc_same = run_eval.main(["--offline-fixture", "--compare", str(baseline_path)])
            self.assertEqual(rc_same, 0)

            higher_baseline = json.loads(json.dumps(baseline))
            higher_baseline["rag"]["hit_at_1"] = 1.0
            if baseline["rag"]["hit_at_1"] == 1.0:
                worse_current = json.loads(json.dumps(baseline))
                worse_current["rag"]["hit_at_1"] = 0.5
                _, regressions = run_eval.compare_reports(higher_baseline, worse_current)
                self.assertTrue(any("rag.hit_at_1" in r for r in regressions))
            else:
                baseline_path.write_text(json.dumps(higher_baseline), encoding="utf-8")
                rc_reg = run_eval.main(["--offline-fixture", "--compare", str(baseline_path)])
                self.assertEqual(rc_reg, 1)


if __name__ == "__main__":
    unittest.main()
