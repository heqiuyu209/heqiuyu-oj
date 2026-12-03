import unittest
import gzip
import io
import json
import tempfile
from copy import deepcopy
from datetime import timedelta
from pathlib import Path
from unittest.mock import patch

from codeforces_data import CodeforcesApi, extract_contest, write_cache
from rating_model import Observation, probability, timestamp
from train_codeforces import chronological_contest_split, fit_contest_scale, fit_problem_model, sample_pair_scores, user_bucket


CONTEST={'id':1,'name':'Codeforces Round (Div. 2)','phase':'FINISHED','type':'CF','frozen':False,
         'startTimeSeconds':1000,'durationSeconds':7200}


def change(handle,old=1400,rank=1):
    return {'contestId':1,'handle':handle,'oldRating':old,'newRating':old+50,'rank':rank}


def submission(sid,handle,verdict='OK',kind='CONTESTANT',when=1100,index='A'):
    return {'id':sid,'contestId':1,'creationTimeSeconds':when,'verdict':verdict,'testset':'TESTS',
            'author':{'members':[{'handle':handle}],'participantType':kind,'ghost':False},
            'problem':{'contestId':1,'index':index,'name':'task','type':'PROGRAMMING','tags':['math']}}


class CodeforcesDataTest(unittest.TestCase):
    def test_div3_official_icpc_scoring_is_supported_but_other_icpc_is_not(self):
        contest={**CONTEST,'name':'Codeforces Round 1 (Div. 3)','type':'ICPC'}
        events,people,_,summary=extract_contest(contest,[change('a')],[submission(1,'a')])
        self.assertEqual(1,len(events))
        self.assertEqual(1,len(people))
        self.assertEqual('div3',summary['division'])
        self.assertEqual('ICPC',summary['scoring_type'])
        with self.assertRaises(ValueError):
            extract_contest({**contest,'name':'Unrelated ICPC contest'},[change('a')],[submission(1,'a')])

    def test_gzip_response_is_decoded_and_cached_without_new_request(self):
        class Response(io.BytesIO):
            headers={'Content-Encoding':'gzip'}
        payload={'status':'OK','result':[{'id':17}]}
        with tempfile.TemporaryDirectory() as directory:
            response=Response(gzip.compress(json.dumps(payload).encode()))
            api=CodeforcesApi(Path(directory))
            with patch('codeforces_data.urlopen',return_value=response) as request:
                data,path=api.get('contest.list',{'gym':'false'})
            self.assertEqual(payload['result'],data)
            self.assertEqual('gzip',request.call_args.args[0].headers['Accept-encoding'])
            self.assertEqual(payload,json.loads(path.read_text(encoding='utf-8')))
            with patch('codeforces_data.urlopen',side_effect=AssertionError('cache should avoid request')):
                self.assertEqual(data,api.get('contest.list',{'gym':'false'})[0])

    def test_damaged_cache_is_downloaded_and_replaced(self):
        class Response(io.BytesIO):
            headers = {}
        payload = {'status':'OK','result':[{'id':17}]}
        for bad in (b'{"status":"OK",', b'{"status":"OK"}', b'{"status":"OK","result":null}',
                    b'{"status":"OK","result":[0]}', b'\xff'):
            with self.subTest(bad=bad), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                cache = root / 'contest.list-gym-false.json'
                cache.write_bytes(bad)
                api = CodeforcesApi(root)
                with patch('codeforces_data.urlopen',return_value=Response(json.dumps(payload).encode())) as request:
                    result, path = api.get('contest.list', {'gym':'false'})
                request.assert_called_once()
                self.assertEqual((payload['result'], cache),(result, path))
                self.assertEqual(payload,json.loads(cache.read_bytes()))
                self.assertEqual([cache],list(root.iterdir()))

    def test_interrupted_cache_write_preserves_previous_response(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            cache = root / 'contest.list-gym-false.json'
            original = {'status':'OK','result':[{'id':17}]}
            write_cache(cache, original)
            original_bytes = cache.read_bytes()

            def interrupt(_):
                self.assertEqual(original_bytes, cache.read_bytes())
                raise OSError('interrupted write')

            with patch('codeforces_data.os.fsync',side_effect=interrupt), self.assertRaisesRegex(OSError,'interrupted write'):
                write_cache(cache, {'status':'OK','result':[{'id':23}]})
            self.assertEqual(original_bytes, cache.read_bytes())
            self.assertEqual([cache],list(root.iterdir()))

    def test_real_old_rating_dedup_and_official_time(self):
        changes=[change('Alice',1700),change('Bob',0,2)]
        rows=[submission(1,'Alice','WRONG_ANSWER'),submission(2,'alice','OK'),
              submission(3,'Alice','OK',kind='PRACTICE'),submission(4,'Bob','OK')]
        events,people,problems,summary=extract_contest(CONTEST,changes,rows)
        self.assertEqual(1,len(events))
        self.assertEqual(1700,events[0]['rating_at_start'])
        self.assertEqual(1,events[0]['solved'])
        self.assertEqual(2,events[0]['valid_submissions'])
        self.assertEqual('cf:alice',events[0]['uid'])
        self.assertEqual(1,len(people))
        self.assertEqual(1,summary['excluded_first_rating_participants'])

    def test_reclassified_skipped_rank_retained_but_no_difficulty_label(self):
        events,people,_,summary=extract_contest(CONTEST,[change('a'),change('b',1500,2)],
            [submission(1,'a'),submission(2,'b','SKIPPED',kind='OUT_OF_COMPETITION')])
        self.assertEqual(1,len(events));self.assertEqual(2,len(people))
        self.assertEqual(1,summary['rating_handles_with_reclassified_submissions'])

    def test_missing_coverage_and_pending_results_fail(self):
        with self.assertRaises(ValueError):
            extract_contest(CONTEST,[change('a'),change('b')],[submission(1,'a')])
        with self.assertRaises(ValueError):
            extract_contest(CONTEST,[change('a')],[submission(1,'a','TESTING')])

    def test_compile_only_and_exact_end_are_not_trials(self):
        events,_,_,_=extract_contest(CONTEST,[change('a')],
            [submission(1,'a','COMPILATION_ERROR'),submission(2,'a','OK',when=8200)])
        self.assertEqual([],events)
        with self.assertRaises(ValueError):
            extract_contest({**CONTEST,'phase':'CODING'},[change('a')],[submission(1,'a')])

    def test_pretest_pass_cannot_be_used_as_full_ac_label(self):
        passed=submission(1,'a');passed['testset']='PRETESTS'
        with self.assertRaises(ValueError):
            extract_contest(CONTEST,[change('a')],[passed])

    def test_official_elapsed_deadline_handles_one_second_rounding(self):
        row=submission(1,'a',when=8200)
        row['relativeTimeSeconds']=7199
        row['author']['startTimeSeconds']=1000
        events,_,_,summary=extract_contest(CONTEST,[change('a')],[row])
        self.assertEqual(1,len(events))
        self.assertEqual(1,summary['elapsed_boundary_adjustments'])
        row['relativeTimeSeconds']=7200
        with self.assertRaises(ValueError):extract_contest(CONTEST,[change('a')],[row])

    def test_clipped_difficulty_is_not_publishable(self):
        from rating_model import fit_difficulty
        start=timestamp('2026-01-01T00:00:00Z')
        items=[Observation(f'cf:{i}','cf:1:A','s',start,start+timedelta(hours=2),1400,0 if i==0 else 1,'contest') for i in range(1000)]
        model=fit_difficulty(items,1400,800,400,0,8000)
        self.assertEqual(0,model['rating'])
        self.assertTrue(model['at_bound'])
        self.assertEqual('BOUND_LIMITED',model['status'])
        self.assertFalse(model['publishable'])


class CodeforcesTrainingTest(unittest.TestCase):
    def people(self,cid,start):
        return [{'cid':str(cid),'uid':f'cf:{uid}','started_at':start.isoformat(),'ended_at':(start+timedelta(hours=2)).isoformat(),
                 'official_rank':rank,'old_rating':rating} for uid,rank,rating in [('a',1,1800),('b',2,1500),('c',2,1400),('d',4,1100)]]

    def test_pair_sampling_exact_rank_outcomes_and_ties(self):
        rows=self.people(1,timestamp('2026-01-01T00:00:00Z'))
        score=sample_pair_scores(rows,400,100)
        self.assertEqual(6,score['count'])
        self.assertEqual(1,score['contest_count'])
        self.assertAlmostEqual(5/6*0.25,score['per_contest'][0]['equal_ability_baseline']['brier'])
        self.assertEqual(score,sample_pair_scores(list(reversed(rows)),400,100))

    def test_latest_test_outcomes_do_not_select_probability_scale(self):
        start=timestamp('2026-01-01T00:00:00Z')
        rows=[row for cid in (1,2,3) for row in self.people(cid,start+timedelta(days=cid))]
        original=fit_contest_scale(rows,[300,400,800],100)
        modified=deepcopy(rows)
        for row in modified:
            if row['cid']=='3':row['official_rank']=5-row['official_rank']
        revised=fit_contest_scale(modified,[300,400,800],100)
        self.assertEqual(original['selected_scale'],revised['selected_scale'])
        self.assertEqual(original['validation'],revised['validation'])
        self.assertNotEqual(original['test']['log_loss'],revised['test']['log_loss'])
        self.assertEqual(['2'],original['validation_contests'])
        self.assertEqual(['3'],original['test_contests'])
        self.assertFalse(original['elo_update_parameters_trained'])

    def test_user_test_labels_do_not_enter_difficulty_fit_or_scale_selection(self):
        start=timestamp('2026-01-01T00:00:00Z')
        items=[]
        for i in range(180):
            uid=f'cf:user{i}'
            rating=900+i*5
            solved=int(i%10 < probability(rating,1400)*10)
            items.append(Observation(uid,'cf:1:A','c',start,start+timedelta(hours=2),rating,solved,'contest'))
        first=fit_problem_model(items,[300,400,600])
        changed=[Observation(i.uid,i.pid,i.session_id,i.started_at,i.ended_at,i.rating,1-i.solved if user_bucket(i.uid)==4 else i.solved,i.context) for i in items]
        second=fit_problem_model(changed,[300,400,600])
        self.assertEqual(first['selected_scale'],second['selected_scale'])
        self.assertEqual(first['test_models'],second['test_models'])
        self.assertEqual(first['validation'],second['validation'])
        self.assertNotEqual(first['test']['log_loss'],second['test']['log_loss'])

    def test_multi_contest_test_results_do_not_change_validation_selection(self):
        start=timestamp('2026-01-01T00:00:00Z')
        rows=[row for cid in range(1,13) for row in self.people(cid,start+timedelta(days=cid))]
        original=fit_contest_scale(rows,[300,400,800,1200],100,test_count=3,validation_count=3)
        modified=deepcopy(rows)
        for row in modified:
            if row['cid'] in ('10','11','12'):
                row['official_rank']=5-row['official_rank']
                row['new_rating']=9999
        revised=fit_contest_scale(modified,[300,400,800,1200],100,test_count=3,validation_count=3)
        self.assertEqual([str(cid) for cid in range(1,7)],original['train_contests'])
        self.assertEqual(['7','8','9'],original['validation_contests'])
        self.assertEqual(['10','11','12'],original['test_contests'])
        self.assertEqual(original['candidates'],revised['candidates'])
        self.assertEqual(original['selected_scale'],revised['selected_scale'])
        self.assertEqual(3,original['test']['contest_count'])
        self.assertNotEqual(original['test']['log_loss'],revised['test']['log_loss'])

    def test_time_split_rejects_missing_partitions_and_overlapping_contests(self):
        start=timestamp('2026-01-01T00:00:00Z')
        rows=[row for cid in (1,2,3) for row in self.people(cid,start+timedelta(days=cid))]
        for test_count,validation_count in ((0,1),(1,0),(2,1),(1,-1)):
            with self.assertRaises(ValueError):
                chronological_contest_split(rows,test_count,validation_count)
        changed=deepcopy(rows)
        changed[0]['ended_at']=(start+timedelta(days=4)).isoformat()
        with self.assertRaisesRegex(ValueError,'conflicting'):
            chronological_contest_split(changed)
        overlap=[row for cid in (1,2,3) for row in self.people(cid,start+timedelta(minutes=cid))]
        with self.assertRaisesRegex(ValueError,'overlapping'):
            chronological_contest_split(overlap)


if __name__=='__main__':
    unittest.main()
