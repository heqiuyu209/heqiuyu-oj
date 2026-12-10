import json
import tempfile
import unittest
from copy import deepcopy
from datetime import timedelta
from pathlib import Path

try:
    import numpy as np
except ImportError:
    np = None

from rating_model import Parameters, Player, contest_delta, digest, timestamp

if np is not None:
    from codeforces_newcomer import (
        evaluate_newcomer_candidates,
        format_returning_newcomer_loss,
        fast_contest_delta_with_rates,
        load_cached_with_newcomers,
        newcomer_replay,
        sample_subset_pair_scores,
        sample_unique_indices,
    )


@unittest.skipIf(np is None, 'numpy required for newcomer tests')
class NewcomerTest(unittest.TestCase):
    def test_snapshot_provenance_hashes_consumed_bytes_and_checks_saved_pin(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory)
            (source / 'cache').mkdir()
            snapshot = source / 'cache' / 'contest.ratingChanges-contestId-17.json'
            event = {'contestId':17,'handle':'first','rank':1,'oldRating':0}
            snapshot.write_text(json.dumps({'status':'OK','result':[event]}),encoding='utf-8')
            original_hash = digest(snapshot)
            metadata_path = source / 'export-metadata.json'
            metadata = {'data_origin':'codeforces-public-api','rating_assumed':False,
                        'contests':[{'contest_id':17,'division':'div2','start':'2026-01-01T00:00:00Z',
                                     'end':'2026-01-01T02:00:00Z'}],
                        'sources':[{'contest_id':17,'rating_changes_sha256':original_hash}]}
            metadata_path.write_text(json.dumps(metadata),encoding='utf-8')
            people, _, sources = load_cached_with_newcomers([source])
            self.assertEqual(0,people[0]['old_rating'])
            self.assertEqual({'17':original_hash},sources[0]['rating_changes_sha256_by_contest'])

            event['oldRating'] = 1430
            snapshot.write_text(json.dumps({'status':'OK','result':[event]}),encoding='utf-8')
            with self.assertRaisesRegex(ValueError,'hash does not match export metadata for contest 17'):
                load_cached_with_newcomers([source])

            # Legacy exports may lack the saved pin. Even then the plan records
            # the bytes actually consumed so replacing the file is observable.
            del metadata['sources']
            metadata_path.write_text(json.dumps(metadata),encoding='utf-8')
            people, _, sources = load_cached_with_newcomers([source])
            self.assertEqual(1430,people[0]['old_rating'])
            self.assertNotEqual(original_hash,sources[0]['rating_changes_sha256_by_contest']['17'])
            self.assertEqual(digest(snapshot),sources[0]['rating_changes_sha256_by_contest']['17'])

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


    def test_floyd_sampler_is_bounded_for_huge_population(self):
        chosen=sample_unique_indices(5_000_000_000,5000,np.random.default_rng(9))
        self.assertEqual(5000,len(chosen))
        self.assertEqual(5000,len(set(chosen)))
        self.assertGreaterEqual(chosen[0],0)
        self.assertLess(chosen[-1],5_000_000_000)

    def test_pair_sampling_caps_at_actual_pairs_without_replacement(self):
        players=[{'uid':f'p{i}','rating':1400,'place':i+1} for i in range(401)]
        result=sample_subset_pair_scores(players,None,1000,100000,23)
        self.assertEqual(401*400//2,result['count'])

    def test_pair_sampling_returns_all_pairs_touching_subset_once(self):
        players=[{'uid':f'p{i}','rating':1400,'place':i+1} for i in range(5)]
        result=sample_subset_pair_scores(players,[True,True,False,False,False],1000,100,1)
        self.assertEqual(7,result['count'])

    def test_no_returning_newcomers_is_explicitly_reportable(self):
        self.assertEqual('样本不足（无回访新人）',format_returning_newcomer_loss(None))
        people,contests,split=self.sample_data()
        for row in people:
            row['old_rating']=max(100,row['old_rating'])
        candidates=[{'base_rate':0.75,'initial_rating':1400,'newcomer_multiplier':1.0,'newcomer_contests':0}]
        evaluated=evaluate_newcomer_candidates(people,contests,split,1000,candidates,100)
        self.assertIsNone(evaluated['test_selected']['returning_newcomers'])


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
