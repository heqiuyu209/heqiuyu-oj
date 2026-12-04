import argparse
import hashlib
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from io import StringIO
from pathlib import Path
from unittest.mock import patch

from import_bundle import unpack


class BundleTest(unittest.TestCase):
    def payload(self):
        return {'schema_version':1,'bundle_type':'hoj-contest-rating-data','contest_id':123,
            'source_origin':'https://www.cdutetcoj.xyz','captured_at':'2026-01-01T00:00:00Z',
            'scope':{'only_mine':False,'remove_star':True,'contains_end':True,'keyword':None},
            'rank_pages':[{'status':200,'data':{'total':2,'pages':2,'size':1,'current':1,'records':[{'uid':'a','rank':1}]}},
                          {'status':200,'data':{'total':2,'pages':2,'size':1,'current':2,'records':[{'uid':'b','rank':2}]}}],
            'contest_info':{'status':200,'data':{'id':123}},'official_cutoff':{'contest_id':123},
            'submission_pages':[{'status':200,'data':{'records':[]}}]}

    def run_bundle(self,root,payload):
        path=Path(root)/'bundle.json';path.write_text(json.dumps(payload),encoding='utf-8')
        return unpack(argparse.Namespace(bundle=path,data_root=Path(root)/'data',out_root=Path(root)/'out',assumed_rating=1400))

    def valid_payload(self):
        payload=self.payload()
        payload['rank_pages']=[{'status':200,'data':{'total':1,'pages':1,'size':100,'current':1,'records':[
            {'uid':'a','rank':1,'ac':1,'total':1,'totalTime':60,'submissionInfo':{'A':{'isAC':True,'ACTime':60}}}]}}]
        payload['contest_info']['data'].update(type=0,title='round',startTime='2026-01-01T11:00:00Z',
            endTime='2026-01-01T13:30:00Z',now='2026-01-01T14:00:00Z')
        payload['official_cutoff'].update(start='2026-01-01T11:00:00Z',official_cutoff='2026-01-01T13:30:00Z',
            official_duration_seconds=9000,authority='test')
        payload['submission_pages']=[{'status':200,'data':{'total':1,'pages':1,'size':100,'current':1,'records':[
            {'cid':123,'submitId':1,'uid':'a','cpid':1,'displayId':'A','submitTime':'2026-01-01T11:01:00Z','status':0}]}}]
        return payload

    def snapshot(self,root):
        return {p.relative_to(root):p.read_bytes() for name in ('data','out') for p in (root/name).rglob('*') if p.is_file()}

    def test_failed_reimport_preserves_all_previous_files_then_valid_retry_replaces_them(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            self.run_bundle(root,self.valid_payload())
            raw=root/'data/contest-123/bundle'
            model=root/'out/contest-123/official/model/problem-model.json'
            model.parent.mkdir()
            model.write_bytes(b'trained separately')
            (raw/'submissions-page-2.json').write_bytes(b'old extra page')
            previous=self.snapshot(root)
            metadata=raw/'bundle-metadata.json'
            self.assertEqual(hashlib.sha256((root/'bundle.json').read_bytes()).hexdigest(),json.loads(metadata.read_bytes())['bundle_sha256'])
            bad=self.valid_payload()
            bad['submission_pages'][0]['data']['records'][0]['status']=-1
            with self.assertRaisesRegex(ValueError,'scoreboard'):
                self.run_bundle(root,bad)
            self.assertEqual(previous,self.snapshot(root))
            new=self.valid_payload()
            new['captured_at']='2026-01-01T15:00:00Z'
            new['submission_pages'][0]['data']['records'][0]['submitId']=42
            self.run_bundle(root,new)
            self.assertIn(b'42,', (root/'data/contest-123/official/all-submissions.csv').read_bytes())
            self.assertEqual(hashlib.sha256((root/'bundle.json').read_bytes()).hexdigest(),json.loads(metadata.read_bytes())['bundle_sha256'])
            self.assertNotEqual(previous,self.snapshot(root))
            self.assertEqual(b'trained separately',model.read_bytes())
            self.assertFalse((raw/'submissions-page-2.json').exists())

    def test_install_failure_rolls_back_directories_already_replaced(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            self.run_bundle(root,self.valid_payload())
            previous=self.snapshot(root)
            dest=root/'out/contest-123/official'
            real_rename=Path.rename

            def fail_install(source,target):
                if target==dest and source.name=='official' and source.parent.name.startswith('.bundle-import-'):
                    raise PermissionError('simulated replace failure')
                return real_rename(source,target)

            with patch.object(Path,'rename',fail_install),self.assertRaisesRegex(PermissionError,'simulated replace failure'):
                self.run_bundle(root,self.valid_payload())
            self.assertEqual(previous,self.snapshot(root))

    def test_cleanup_failure_does_not_report_successful_reimport_as_failed(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            self.run_bundle(root,self.valid_payload())
            payload=self.valid_payload()
            payload['submission_pages'][0]['data']['records'][0]['submitId']=42
            warnings=StringIO()
            with redirect_stderr(warnings), patch('import_bundle.shutil.rmtree',side_effect=PermissionError('read-only backup')):
                result=self.run_bundle(root,payload)
            self.assertIn('could not clean temporary files',warnings.getvalue())
            self.assertIn(b'42,',(Path(result['data_directory'])/'all-submissions.csv').read_bytes())

    def test_merge_rank_pages_before_delegating_to_validated_import(self):
        with tempfile.TemporaryDirectory() as root,patch('import_bundle.import_data') as importer:
            importer.return_value={'official_summary':{'participants':2},'extended_rank_verified':True}
            result=self.run_bundle(root,self.payload())
            self.assertEqual('123',result['contest_id'])
            rank=json.loads((Path(root)/'data/contest-123/bundle/rank.json').read_text())
            self.assertEqual(1,rank['data']['pages'])
            self.assertEqual(['a','b'],[r['uid'] for r in rank['data']['records']])
            self.assertEqual(1,len(importer.call_args.args[0].pages))

    def test_missing_pages_duplicates_filters_and_wrong_origin_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            bad=self.payload();bad['rank_pages'].pop()
            with self.assertRaises(ValueError):self.run_bundle(root,bad)
            bad=self.payload();bad['rank_pages'][1]['data']['records'][0]['uid']='a'
            with self.assertRaises(ValueError):self.run_bundle(root,bad)
            bad=self.payload();bad['scope']['only_mine']=True
            with self.assertRaises(ValueError):self.run_bundle(root,bad)
            bad=self.payload();bad['source_origin']='https://unrelated.example'
            with self.assertRaises(ValueError):self.run_bundle(root,bad)


if __name__=='__main__':
    unittest.main()
