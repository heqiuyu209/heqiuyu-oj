import unittest
from copy import deepcopy
from datetime import timedelta

try:
    import numpy as np
except ImportError:
    np=None

from rating_model import Parameters, Player, contest_delta, timestamp

if np is not None:
    from codeforces_precision import canonical_places, causal_replay, contest_training, fast_contest_delta, task_calibration


@unittest.skipIf(np is None,'numpy required for precision training tests')
class PrecisionTest(unittest.TestCase):
    def test_histogram_delta_matches_existing_algorithm(self):
        rng=np.random.default_rng(883)
        for size in (2,5,17,50):
            for scale in (400,600,800):
                rows=[{'uid':f'p{i}','rating':int(r),'place':i+1} for i,r in enumerate(rng.integers(-200,3000,size))]
                expected=contest_delta([Player(row['uid'],row['rating'],row['place'],20) for row in rows],Parameters(scale=scale,learning_rate=0.25))
                self.assertEqual(expected,fast_contest_delta(rows,scale,0.25))
        rows=[{'uid':str(i),'rating':1400,'place':2} for i in range(3)]
        self.assertEqual(contest_delta([Player(r['uid'],r['rating'],r['place']) for r in rows]),fast_contest_delta(rows))

    def people(self):
        start=timestamp('2025-01-01T00:00:00Z')
        rows=[]
        for cid in range(1,5):
            for i,rating in enumerate((1200,1400,1600,1800)):
                rows.append({'cid':str(cid),'uid':f'p{i}','started_at':(start+timedelta(days=cid)).isoformat(),
                    'ended_at':(start+timedelta(days=cid,hours=2)).isoformat(),'old_rating':rating,'official_rank':4-i})
        return rows

    def test_causal_replay_does_not_import_later_official_ratings(self):
        rows=self.people()
        first=causal_replay(rows,600,0.25,{'3','4'},100)
        changed=deepcopy(rows)
        for row in changed:
            if row['cid']!='1':row['old_rating']=9000
        second=causal_replay(changed,600,0.25,{'3','4'},100)
        self.assertEqual(first,second)
        snapshots={row['uid']:row['rating_before'] for row in first['snapshots'] if row['cid']=='3'}
        self.assertNotEqual({'p0':1200,'p1':1400,'p2':1600,'p3':1800},snapshots)

    def test_canonical_places_rebase_excluded_population_and_keep_ties(self):
        rows=[{'uid':'a','official_rank':2},{'uid':'b','official_rank':8},{'uid':'c','official_rank':8}]
        self.assertEqual([1,2.5,2.5],[row['place'] for row in canonical_places(rows)])

    def test_test_task_reference_does_not_select_or_fit_model(self):
        rows=[]
        for cid in range(1,7):
            for i in range(12):
                rows.append({'pid':f'{cid}:{i}','cid':str(cid),'index':chr(65+i%6),'tags':['math'],
                    'reference_rating':800+100*i,'features':{'difficulty':i/10,'index':i%6+1,'log_attempts':4,
                    'ability_mean':1.4,'ability_sd':0.2,'log_uncertainty':2,'duration_hours':2}})
        first=task_calibration(rows,['1','2'],['3','4'],['5','6'],[0.1,1,10])
        changed=deepcopy(rows)
        for row in changed:
            if row['cid'] in ('5','6'):row['reference_rating']+=500
        second=task_calibration(changed,['1','2'],['3','4'],['5','6'],[0.1,1,10])
        self.assertEqual(first['model'],second['model'])
        self.assertEqual(first['candidates'],second['candidates'])
        self.assertNotEqual(first['test'],second['test'])

    def test_full_elo_selection_does_not_use_test_outcomes(self):
        rows=self.people()
        first=contest_training(rows,['1'],['2'],['3','4'],[400,600],[0.25,0.5],100)
        changed=deepcopy(rows)
        for row in changed:
            if row['cid'] in ('3','4'):row['official_rank']=5-row['official_rank']
        second=contest_training(changed,['1'],['2'],['3','4'],[400,600],[0.25,0.5],100)
        self.assertEqual(first['candidates'],second['candidates'])
        self.assertEqual(first['selected_scale'],second['selected_scale'])
        self.assertEqual(first['selected_learning_rate'],second['selected_learning_rate'])
        self.assertNotEqual(first['test']['mean_contest_log_loss'],second['test']['mean_contest_log_loss'])


if __name__=='__main__':unittest.main()
