import tempfile
import unittest
from datetime import timedelta
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from rating_model import timestamp

try:
    import numpy
except ImportError:
    numpy = None

if numpy is not None:
    import codeforces_replication
    from codeforces_replication import validate_nonoverlapping_contests


@unittest.skipIf(numpy is None, 'numpy required for Codeforces replication tests')
class ReplicationIntervalTest(unittest.TestCase):
    def test_rejects_overlapping_contests_with_shared_players(self):
        start=timestamp('2026-01-01T00:00:00Z')
        contests=[
            {'contest_id':1,'start':start.isoformat(),'end':(start+timedelta(hours=3)).isoformat(),'players':['a','b']},
            {'contest_id':2,'start':(start+timedelta(hours=1)).isoformat(),'end':(start+timedelta(hours=2)).isoformat(),'players':['a','c']},
        ]
        with self.assertRaisesRegex(ValueError,'overlapping replication contests'):
            validate_nonoverlapping_contests(contests)

    def test_rejects_nested_interval_that_a_neighbor_check_would_miss(self):
        start=timestamp('2026-01-01T00:00:00Z')
        contests=[
            {'contest_id':1,'start':start.isoformat(),'end':(start+timedelta(hours=10)).isoformat()},
            {'contest_id':2,'start':(start+timedelta(hours=1)).isoformat(),'end':(start+timedelta(hours=2)).isoformat()},
            {'contest_id':3,'start':(start+timedelta(hours=3)).isoformat(),'end':(start+timedelta(hours=4)).isoformat()},
        ]
        with self.assertRaisesRegex(ValueError,'overlapping replication contests'):
            validate_nonoverlapping_contests(contests)

    def test_run_checks_intervals_before_writing_replication_plan(self):
        start=timestamp('2026-01-01T00:00:00Z')
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            (root/'experiment-plan.json').write_text('{"training":[],"validation":[],"test":[]}')
            (root/'task-rating-evaluation.json').write_text('{"model":{}}')
            (root/'task-rating-calibrator.json').write_text('{"model":{}}')
            (root/'contest-parameters.json').write_text('{"parameters":{}}')
            data=root/'data';data.mkdir()
            (data/'export-metadata.json').write_text(__import__('json').dumps({
                'data_origin':'codeforces-public-api','rating_assumed':False,'unique_players':3,
                'contests':[
                    {'contest_id':1,'start':start.isoformat(),'end':(start+timedelta(hours=3)).isoformat()},
                    {'contest_id':2,'start':(start+timedelta(hours=1)).isoformat(),'end':(start+timedelta(hours=2)).isoformat()},
                ]}))
            args=SimpleNamespace(model=root,data=data,out=root/'out',warmup_contests=1,max_pairs=10)
            with patch.object(codeforces_replication,'digest',return_value='fixture'):
                with self.assertRaisesRegex(ValueError,'overlapping replication contests'):
                    codeforces_replication.run(args)
            self.assertFalse((root/'out'/'frozen-replication-plan.json').exists())

    def test_accepts_back_to_back_contests(self):
        start=timestamp('2026-01-01T00:00:00Z')
        contests=[
            {'contest_id':1,'start':start.isoformat(),'end':(start+timedelta(hours=2)).isoformat()},
            {'contest_id':2,'start':(start+timedelta(hours=2)).isoformat(),'end':(start+timedelta(hours=4)).isoformat()},
        ]
        validate_nonoverlapping_contests(contests)


if __name__=='__main__':
    unittest.main()
