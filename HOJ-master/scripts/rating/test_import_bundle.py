import argparse
import json
import tempfile
import unittest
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
