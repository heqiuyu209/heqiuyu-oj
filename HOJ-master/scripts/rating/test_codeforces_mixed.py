import unittest
import json
import tempfile
from copy import deepcopy
from datetime import timedelta
from pathlib import Path

try:
    import numpy as np
except ImportError:
    np=None

from rating_model import timestamp
if np is not None:
    from codeforces_mixed import adoption_decision, calibrate_weights, mixed_replay, summarize_scores
    from codeforces_mixed_predict import update
    from codeforces_precision import causal_replay


@unittest.skipIf(np is None,'numpy required for mixed training')
class MixedWeightTest(unittest.TestCase):
    def data(self):
        start=timestamp('2025-01-01T00:00:00Z')
        contests={}
        people=[]
        for i in range(1,7):
            cid=str(i)
            division='div2' if i%2 else 'div3'
            at=start+timedelta(days=i)
            contests[cid]={'start':at.isoformat(),'end':(at+timedelta(hours=2)).isoformat(),'division':division}
            for uid,rating,rank in [('a',1100,3),('b',1400,1),('c',1700,2)]:
                people.append({'cid':cid,'division':division,'uid':uid,'old_rating':rating,'official_rank':rank,
                    'started_at':at.isoformat(),'ended_at':(at+timedelta(hours=2)).isoformat()})
        return people,contests

    def test_equal_weights_match_existing_full_elo_replay(self):
        people,contests=self.data()
        expected=causal_replay(people,1000,0.75,{'5','6'},100)
        actual=mixed_replay(people,contests,1000,0.75,1,{'5','6'},100)
        snapshots=[{k:v for k,v in row.items() if k!='division'} for row in actual['snapshots']]
        self.assertEqual(expected['snapshots'],snapshots)
        self.assertAlmostEqual(expected['mean_contest_log_loss'],actual['balanced_division_log_loss'])

    def test_div3_weight_changes_later_div2_history_and_does_not_import_official_ratings(self):
        people,contests=self.data()
        normal=mixed_replay(people,contests,1000,0.75,1,{'5','6'},100)
        reduced=mixed_replay(people,contests,1000,0.75,0.5,{'5','6'},100)
        self.assertNotEqual([row for row in normal['snapshots'] if row['cid']=='5'],
            [row for row in reduced['snapshots'] if row['cid']=='5'])
        modified=deepcopy(people)
        for row in modified:
            if row['cid']!='1':row['old_rating']=9999
        self.assertEqual(normal,mixed_replay(modified,contests,1000,0.75,1,{'5','6'},100))

    def test_zero_div3_weight_skips_all_settlement_corrections(self):
        people,contests=self.data()
        scores=mixed_replay(people,contests,1000,0.75,0,{'3','4'},100)
        first={row['uid']:row['rating_before'] for row in scores['snapshots'] if row['cid']=='3'}
        # Div2 contest 3 settles before Div3 contest 4, but Div3 2 was skipped.
        trimmed=[row for row in people if row['cid'] in ('1','3','4')]
        other=mixed_replay(trimmed,contests,1000,0.75,0,{'3','4'},100)
        self.assertEqual(first,{row['uid']:row['rating_before'] for row in other['snapshots'] if row['cid']=='3'})

    def test_test_outcomes_do_not_select_weight(self):
        people,contests=self.data()
        split={'training':['1','2'],'validation':['3','4'],'test':['5','6']}
        first=calibrate_weights(people,contests,split,1000,0.75,[0.5,1,1.25],100)
        changed=deepcopy(people)
        for row in changed:
            if row['cid'] in split['test']:row['official_rank']=4-row['official_rank']
        second=calibrate_weights(changed,contests,split,1000,0.75,[0.5,1,1.25],100)
        self.assertEqual(first['candidates'],second['candidates'])
        self.assertEqual(first['selected_div3_weight'],second['selected_div3_weight'])
        self.assertNotEqual(first['test']['balanced_division_log_loss'],second['test']['balanced_division_log_loss'])

    def test_each_division_has_equal_influence_even_with_different_contest_counts(self):
        bins=[{'count':10,'predicted':0.5,'observed':0.5}]
        scores=[{'division':'div2','count':10,'log_loss':0.4,'brier':0.1,'calibration':bins} for _ in range(8)]
        scores.append({'division':'div3','count':10,'log_loss':0.6,'brier':0.2,'calibration':bins})
        self.assertAlmostEqual(0.5,summarize_scores(scores)['balanced_division_log_loss'])
        people,contests=self.data()
        with self.assertRaises(ValueError):mixed_replay(people,contests,1000,0.75,1.5,{'5','6'},100)

    def test_adoption_retains_equal_when_replication_does_not_confirm_weight(self):
        comparison={'balanced_improvement_95':[0.001,0.01],
            'by_division':{'div2':{'log_loss_improvement':0.003},'div3':{'log_loss_improvement':0.005}}}
        primary={'selected_div3_weight':0.75,'versus_equal_test':comparison,'versus_no_div3_test':comparison}
        self.assertEqual(0.75,adoption_decision(primary,primary)['recommended_div3_weight'])
        replica=deepcopy(primary)
        replica['versus_equal_test']['balanced_improvement_95']=[-0.001,0.01]
        self.assertEqual(1,adoption_decision(primary,replica)['recommended_div3_weight'])

    def test_inference_weight_enters_before_corrections_and_validates_ties(self):
        from codeforces_precision import fast_contest_delta
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            model={'parameters':{'scale':1000,'learning_rate':0.75},'division_weights':{'div2':1,'div3':0.5}}
            players=[{'uid':'a','rating':1400,'place':1},{'uid':'b','rating':1500,'place':2}]
            (root/'model.json').write_text(json.dumps(model),encoding='utf-8')
            (root/'players.json').write_text(json.dumps(players),encoding='utf-8')
            actual=update(root/'model.json',root/'players.json','div3')
            self.assertEqual(fast_contest_delta(players,1000,0.375),{row['uid']:row['delta'] for row in actual['players']})
            for row in players:row['place']=1
            (root/'players.json').write_text(json.dumps(players),encoding='utf-8')
            with self.assertRaises(ValueError):update(root/'model.json',root/'players.json','div3')


if __name__=='__main__':unittest.main()
