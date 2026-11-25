import unittest
from copy import deepcopy

try:
    import numpy as np
except ImportError:
    np = None

if np is not None:
    from codeforces_mixed_tasks import (
        evaluate_frozen_replication,
        mixed_task_calibration,
        mixed_task_readiness,
    )


@unittest.skipIf(np is None, 'numpy required for mixed task calibration tests')
class MixedTaskCalibrationTest(unittest.TestCase):
    def sample_rows(self):
        rows = []
        for cid_num in range(1, 7):
            cid = str(cid_num)
            for division in ('div2', 'div3'):
                for i in range(6):
                    offset = 800 if division == 'div3' else 1000
                    rows.append({
                        'pid': f'{cid}:{division}:{i}',
                        'cid': f'{cid}_{division}',
                        'division': division,
                        'index': chr(65 + i),
                        'tags': ['math', 'dp'] if i >= 3 else ['implementation'],
                        'reference_rating': offset + 200 * i,
                        'features': {
                            'difficulty': (offset + 200 * i) / 1000.0,
                            'index': float(i + 1),
                            'log_attempts': 5.0,
                            'ability_mean': 1.4 if division == 'div2' else 1.2,
                            'ability_sd': 0.25,
                            'log_uncertainty': 3.0,
                            'duration_hours': 2.0 if division == 'div2' else 2.25,
                            'cohort_difficulty': (offset + 200 * i) / 1000.0,
                            'cohort_solve_fraction': max(0.05, 0.8 - 0.1 * i),
                            'attempt_fraction': max(0.1, 0.9 - 0.1 * i),
                            'is_div3': 1.0 if division == 'div3' else 0.0,
                            'div3_index': float(i + 1) if division == 'div3' else 0.0,
                        },
                    })
        split = {
            'training': ['1_div2', '1_div3', '2_div2', '2_div3'],
            'validation': ['3_div2', '3_div3', '4_div2', '4_div3'],
            'test': ['5_div2', '5_div3', '6_div2', '6_div3'],
        }
        return rows, split

    def test_test_labels_do_not_influence_mixed_task_selection(self):
        rows, split = self.sample_rows()
        first = mixed_task_calibration(rows, split, [0.1, 1, 10])
        changed = deepcopy(rows)
        for row in changed:
            if row['cid'] in split['test']:
                row['reference_rating'] += 500
        second = mixed_task_calibration(changed, split, [0.1, 1, 10])
        self.assertEqual(first['selected_candidate'], second['selected_candidate'])
        self.assertEqual(first['model'], second['model'])
        self.assertEqual(first['candidates'], second['candidates'])
        self.assertNotEqual(first['test']['mae'], second['test']['mae'])

    def test_readiness_requires_both_divisions_to_meet_thresholds(self):
        rows, split = self.sample_rows()
        report = mixed_task_calibration(rows, split, [0.1, 1, 10])
        ready = mixed_task_readiness(report)
        self.assertFalse(ready['checks']['task_test_count_at_least_40'])
        self.assertTrue(ready['checks']['div2_mae_at_most_200'])
        self.assertTrue(ready['checks']['div3_mae_at_most_200'])

        broken = deepcopy(report)
        broken['test']['by_division']['div3']['mae'] = 215.0
        broken_ready = mixed_task_readiness(broken)
        self.assertFalse(broken_ready['checks']['div3_mae_at_most_200'])
        self.assertFalse(broken_ready['offline_criteria_met'])

    def test_frozen_replication_uses_frozen_model_and_baseline(self):
        rows, split = self.sample_rows()
        report = mixed_task_calibration(rows, split, [0.1, 1, 10])
        contests = {
            cid: {'start': f'2025-07-0{idx + 1}T14:35:00Z', 'division': cid.split('_')[1]}
            for idx, cid in enumerate(split['test'])
        }
        from rating_model import timestamp
        rep = evaluate_frozen_replication(
            rows,
            contests,
            timestamp('2025-07-01T00:00:00Z'),
            report['model'],
            report['division_index_baseline_model'],
        )
        self.assertEqual(rep['test_tasks'], 24)
        self.assertEqual(rep['test']['mae'], report['test']['mae'])


if __name__ == '__main__':
    unittest.main()
