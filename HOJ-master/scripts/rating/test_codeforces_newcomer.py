import unittest
from copy import deepcopy
from datetime import timedelta

try:
    import numpy as np
except ImportError:
    np = None

from rating_model import Parameters, Player, contest_delta, timestamp

if np is not None:
    from codeforces_newcomer import (
        evaluate_newcomer_candidates,
        fast_contest_delta_with_rates,
        newcomer_replay,
    )


@unittest.skipIf(np is None, 'numpy required for newcomer tests')
class NewcomerTest(unittest.TestCase):
    def test_vector_rate_histogram_delta_matches_scalar_reference(self):
        rng = np.random.default_rng(2026)
        params = Parameters(initial_rating=1400, scale=1000, learning_rate=0.5, newcomer_multiplier=1.5, newcomer_contests=3)
        rows = [
            {'uid': f'u{i}', 'rating': int(r), 'place': i + 1, 'rated_count': 0 if i % 2 == 0 else 4}
            for i, r in enumerate(rng.integers(900, 2200, 20))
        ]
        expected = contest_delta(
            [Player(row['uid'], row['rating'], row['place'], row['rated_count']) for row in rows],
            params,
        )
        rates = [0.5 * (1.5 if row['rated_count'] < 3 else 1.0) for row in rows]
        actual = fast_contest_delta_with_rates(rows, 1000, rates)
        self.assertEqual(expected, actual)

    def sample_data(self):
        start = timestamp('2025-01-01T00:00:00Z')
        contests = {}
        people = []
        for idx in range(1, 7):
            cid = str(idx)
            division = 'div2' if idx % 2 else 'div3'
            at = start + timedelta(days=idx)
            contests[cid] = {'start': at.isoformat(), 'end': (at + timedelta(hours=2)).isoformat(), 'division': division}
            entries = [
                ('est1', 1600, 1),
                ('est2', 1400, 2),
                ('new1', 0 if idx == 1 else 1500, 3 if idx == 1 else 1),
                ('new2', 0 if idx == 1 else 1200, 4),
            ]
            for uid, old_rating, rank in entries:
                people.append({
                    'cid': cid,
                    'uid': uid,
                    'division': division,
                    'started_at': at.isoformat(),
                    'ended_at': (at + timedelta(hours=2)).isoformat(),
                    'official_rank': rank,
                    'old_rating': old_rating,
                })
        split = {'training': ['1', '2'], 'validation': ['3', '4'], 'test': ['5', '6']}
        return people, contests, split

    def test_test_outcomes_do_not_influence_newcomer_selection(self):
        people, contests, split = self.sample_data()
        candidates = [
            {'base_rate': 0.75, 'initial_rating': 1400, 'newcomer_multiplier': 1.0, 'newcomer_contests': 0},
            {'base_rate': 0.75, 'initial_rating': 1200, 'newcomer_multiplier': 1.3333333333333333, 'newcomer_contests': 3},
        ]
        first = evaluate_newcomer_candidates(people, contests, split, 1000, candidates, 100)
        changed = deepcopy(people)
        for row in changed:
            if row['cid'] in split['test']:
                row['official_rank'] = 5 - row['official_rank']
        second = evaluate_newcomer_candidates(changed, contests, split, 1000, candidates, 100)
        self.assertEqual(first['selected_config'], second['selected_config'])
        self.assertNotEqual(
            first['test_selected']['overall']['balanced_division_log_loss'],
            second['test_selected']['overall']['balanced_division_log_loss'],
        )


if __name__ == '__main__':
    unittest.main()
