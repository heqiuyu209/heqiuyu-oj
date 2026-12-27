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
        self.assertGreaterEqual(len(rag), 60)
        self.assertGreaterEqual(sum(1 for c in rag if not c.get("negative")), 45)
        self.assertGreaterEqual(sum(1 for c in rag if c.get("negative")), 15)
        rag_slices = {c.get("slice") for c in rag}
        self.assertTrue({"canonical", "paraphrase", "code_snippet", "cross_doc", "negative_ood", "negative_boundary"}.issubset(rag_slices))

        rag_gen = load_jsonl(ds / "rag_generation_cases.jsonl")
        self.assertGreaterEqual(len(rag_gen), 15)
        self.assertGreaterEqual(sum(1 for c in rag_gen if c.get("answerable")), 10)
        self.assertGreaterEqual(sum(1 for c in rag_gen if not c.get("answerable")), 5)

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

        from eval_rag_generation import _quote_supported_by_excerpt
        excerpt = "第一句是二分查找定义。无关的中间说明句子。第三句是防止死循环。"
        self.assertTrue(_quote_supported_by_excerpt("第一句是二分查找定义。 第三句是防止死循环。", excerpt))
        self.assertFalse(_quote_supported_by_excerpt("这是一段完全编造的引用。", excerpt))

        scripts_dir = SCRIPT_DIR.parent
        if str(scripts_dir) not in sys.path:
            sys.path.insert(0, str(scripts_dir))
        import stress_judge_and_isolation as stress

        lat = stress.summarize_latencies([100.0, 200.0, 300.0, 1000.0])
        self.assertEqual(lat["p50"], 200.0)
        self.assertEqual(lat["p95"], 1000.0)
        self.assertEqual(lat["avg"], 400.0)

        pool = stress.summarize_pool_samples(
            [
                {"available": True, "activeCount": 2, "activePeak": 5, "poolingCount": 18, "waitThreadCount": 0, "maxActive": 200},
                {"available": True, "activeCount": 11, "activePeak": 14, "poolingCount": 9, "waitThreadCount": 1, "maxActive": 200},
            ],
            before={"available": True, "activeCount": 1, "activePeak": 4, "poolingCount": 19, "waitThreadCount": 0, "maxActive": 200},
        )
        self.assertTrue(pool["available"])
        self.assertEqual(pool["before_active"], 1)
        self.assertEqual(pool["peak_active"], 11)
        self.assertEqual(pool["max_active_peak"], 14)
        self.assertEqual(pool["min_pooling"], 9)
        self.assertEqual(pool["max_wait_threads"], 1)

    def test_offline_fixture_baseline_and_compare_exit_codes(self):
        with tempfile.TemporaryDirectory() as tmp:
            baseline_path = Path(tmp) / "baseline.json"
            rc = run_eval.main(["--offline-fixture", "--out", str(baseline_path)])
            self.assertEqual(rc, 0)
            baseline = json.loads(baseline_path.read_text(encoding="utf-8"))
            self.assertEqual(baseline["mode"], "offline_fixture")
            self.assertEqual(baseline["guardrails"]["overall_pass_rate"], 1.0)
            self.assertGreaterEqual(baseline["rag"]["hit_at_1"], 0.9)
            self.assertIn("by_slice", baseline["rag"])
            self.assertEqual(baseline["rag"]["negative_false_positives"], 0)
            self.assertIn("rag_generation", baseline)
            self.assertEqual(baseline["rag_generation"]["refusal_accuracy"], 1.0)
            self.assertEqual(baseline["rag_generation"]["citation_provenance_rate"], 1.0)
            self.assertEqual(baseline["rag_generation"]["faithfulness_rate"], 1.0)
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
