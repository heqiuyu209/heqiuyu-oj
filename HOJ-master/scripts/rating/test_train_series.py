import argparse
import csv
import json
import tempfile
import unittest
from pathlib import Path
from datetime import timedelta

from rating_model import Contest, timestamp
from train_series import continue_training, replay_abilities


START=timestamp('2026-01-01T00:00:00Z')


class SeriesTest(unittest.TestCase):
    def make_input(self,root,cid,start,origin='user-provided-complete-contest-submissions',winner='a',users=('a','b')):
        directory=Path(root)/f'contest-{cid}'
        directory.mkdir()
        end=start+timedelta(hours=2)
        (directory/'export-metadata.json').write_text(json.dumps({'data_origin':origin,'start':start.isoformat(),
            'official_cutoff':end.isoformat(),'rating_assumed':True}))
        with (directory/'contests.csv').open('w',newline='') as f:
            writer=csv.writer(f);writer.writerow(['cid','uid','started_at','ended_at','place'])
            for place,uid in enumerate(users,1):
                rank=1 if len(users)==1 or uid==winner else 2
                writer.writerow([cid,uid,start.isoformat(),end.isoformat(),rank])
        with (directory/'events.csv').open('w',newline='') as f:
            writer=csv.writer(f);writer.writerow(['uid','pid','session_id','started_at','ended_at','rating_at_start','solved','context'])
            for uid in users:
                writer.writerow([uid,f'contest:{cid}:cpid:1',f'contest:{cid}',start.isoformat(),end.isoformat(),9999,int(uid==winner),'contest'])
        return directory

    def test_causal_replay_uses_only_completed_preceding_contests(self):
        first=Contest('1',START,START+timedelta(hours=3),{'a':1,'b':2})
        overlap=Contest('2',START+timedelta(hours=1),START+timedelta(hours=2),{'a':2,'b':1})
        later=Contest('3',START+timedelta(hours=4),START+timedelta(hours=5),{'a':1,'b':2})
        before,history=replay_abilities([first,overlap,later])
        self.assertEqual((1400,0),before[('1','a')])
        self.assertEqual((1400,0),before[('2','a')])
        self.assertEqual(2,before[('3','a')][1])
        self.assertEqual(['2','2','1','1','3','3'],[row['cid'] for row in history])

    def test_one_contest_fits_without_fabricating_calibration(self):
        with tempfile.TemporaryDirectory() as root:
            source=self.make_input(root,'1',START)
            result=continue_training(argparse.Namespace(inputs=[source],out=Path(root)/'out'))
            self.assertFalse(result['calibration_executed'])
            self.assertEqual(2,result['cold_start_observations'])
            self.assertEqual(0,result['observations_with_preceding_contest'])
            self.assertEqual('NOT_RUN',result['fixed_parameter_backtest']['status'])
            model=json.loads((Path(root)/'out/model/problem-model.json').read_text())
            self.assertEqual('PROVISIONAL_ASSUMED_ABILITY',model['problems']['contest:1:cpid:1']['status'])
            with (Path(root)/'out/series-data/events.csv').open(encoding='utf-8-sig') as f:
                self.assertEqual({'1400'},{row['rating_at_start'] for row in csv.DictReader(f)})


    def test_single_player_contest_keeps_problem_observations_without_rating_settlement(self):
        with tempfile.TemporaryDirectory() as root:
            source=self.make_input(root,'1',START,users=('solo',))
            result=continue_training(argparse.Namespace(inputs=[source],out=Path(root)/'out'))
            self.assertEqual(1,result['raw_observations'])
            self.assertEqual(0,result['observations_with_preceding_contest'])
            self.assertEqual(1,result['cold_start_observations'])
            self.assertFalse(result['calibration_executed'])
            history_lines=(Path(root)/'out/replayed-rating-history.csv').read_text(encoding='utf-8-sig').splitlines()
            self.assertEqual(['cid,uid,ended_at,old_rating,delta,rating,rated_count'],history_lines)
            model=json.loads((Path(root)/'out/model/problem-model.json').read_text())
            self.assertIn('contest:1:cpid:1',model['problems'])


    def test_single_player_contest_mixed_with_rated_series(self):
        with tempfile.TemporaryDirectory() as root:
            single=self.make_input(root,'1',START,users=('solo',))
            rated=[self.make_input(root,str(i),START+timedelta(days=i-1),winner='a' if i<4 else 'b')
                   for i in (2,3,4)]
            result=continue_training(argparse.Namespace(inputs=[single,*rated],out=Path(root)/'out'))
            self.assertEqual(7,result['raw_observations'])
            self.assertEqual(4,result['observations_with_preceding_contest'])
            self.assertEqual(3,result['cold_start_observations'])
            self.assertTrue(result['calibration_executed'])
            history=(Path(root)/'out/replayed-rating-history.csv').read_text(encoding='utf-8-sig')
            self.assertNotIn(',solo,',history)
            events=(Path(root)/'out/series-data/events.csv').read_text(encoding='utf-8-sig')
            self.assertIn('solo,contest:1:cpid:1',events)

    def test_three_contests_calibrate_then_fit_with_historical_replay(self):
        with tempfile.TemporaryDirectory() as root:
            sources=[self.make_input(root,str(i+1),START+timedelta(days=i),winner='a' if i<2 else 'b') for i in range(3)]
            result=continue_training(argparse.Namespace(inputs=sources,out=Path(root)/'out'))
            self.assertTrue(result['calibration_executed'])
            self.assertEqual(4,result['observations_with_preceding_contest'])
            self.assertEqual(2,result['cold_start_observations'])
            self.assertEqual('PRELIMINARY_FIXED_PARAMETER_BACKTEST',result['fixed_parameter_backtest']['status'])
            self.assertEqual(['2','3'],result['fixed_parameter_backtest']['result']['contests'])
            report=json.loads((Path(root)/'out/calibration/contest-calibration.json').read_text())
            self.assertEqual(['2'],report['validation']['contests'])
            self.assertEqual(['3'],report['test']['contests'])

    def test_duplicate_contest_and_synthetic_data_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            source=self.make_input(root,'1',START)
            with self.assertRaises(ValueError):
                continue_training(argparse.Namespace(inputs=[source,source],out=Path(root)/'out'))
            fake=self.make_input(root,'2',START+timedelta(days=1),origin='synthetic')
            with self.assertRaises(ValueError):
                continue_training(argparse.Namespace(inputs=[fake],out=Path(root)/'out'))


if __name__=='__main__':
    unittest.main()
