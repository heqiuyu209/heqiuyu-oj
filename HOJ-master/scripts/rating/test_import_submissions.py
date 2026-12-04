import argparse
import json
import tempfile
import unittest
from pathlib import Path

from import_submissions import align_ac_elapsed, import_data, read_pages, rebuild
from rating_model import timestamp


START=timestamp('2026-11-22T11:00:00Z')
CUTOFF=timestamp('2026-11-22T13:30:00Z')


def row(sid,uid,when,status,task=1,display='A'):
    return {'cid':1,'submitId':sid,'uid':uid,'username':uid,'cpid':task,'displayId':display,
            'title':'task','submitTime':when,'status':status,'pid':None}


class SubmissionImportTest(unittest.TestCase):
    def page(self,root,current,rows,total=3,size=2,pages=2):
        path=Path(root)/f'page-{current}.json'
        path.write_text(json.dumps({'status':200,'data':{'records':rows,'current':current,
            'total':total,'size':size,'pages':pages}}),encoding='utf-8')
        return path

    def test_complete_pages_sorted_and_duplicate_or_missing_pages_rejected(self):
        a=row(1,'a','2026-11-22T11:00:00Z',0)
        b=row(2,'b','2026-11-22T11:01:00Z',-1)
        c=row(3,'b','2026-11-22T11:02:00Z',0)
        with tempfile.TemporaryDirectory() as root:
            p1=self.page(root,1,[c,b]);p2=self.page(root,2,[a])
            rows,summary=read_pages([p2,p1],'1')
            self.assertEqual([1,2,3],[r['submitId'] for r in rows])
            self.assertEqual(3,summary['total'])
            with self.assertRaises(ValueError):
                read_pages([p1],'1')
            p2=self.page(root,2,[b])
            with self.assertRaises(ValueError):
                read_pages([p1,p2],'1')

    def test_changed_totals_and_cross_contest_rows_rejected(self):
        a=row(1,'a','2026-11-22T11:00:00Z',0)
        with tempfile.TemporaryDirectory() as root:
            p1=self.page(root,1,[a],total=1,size=1,pages=1)
            with self.assertRaises(ValueError):
                read_pages([p1],'2')
            p1=self.page(root,1,[a],total=2,size=1,pages=2)
            p2=self.page(root,2,[row(2,'b','2026-11-22T11:01:00Z',0)],total=3,size=1,pages=3)
            with self.assertRaises(ValueError):
                read_pages([p1,p2],'1')

    def test_penalty_ce_repeated_ac_and_cutoff_filtering(self):
        rows=[row(1,'a','2026-11-22T11:01:00Z',-2),row(2,'a','2026-11-22T11:02:00Z',-1),
              row(3,'a','2026-11-22T11:03:00Z',1),row(4,'a','2026-11-22T11:04:00Z',0),
              row(5,'a','2026-11-22T11:05:00Z',-1),row(6,'a','2026-11-22T11:06:00Z',0),
              row(7,'b','2026-11-22T13:30:00Z',0),row(8,'coach','2026-11-22T11:07:00Z',0),
              row(9,'c','2026-11-22T11:08:00Z',-1)]
        users,summary=rebuild(rows,{'a','b','c'},START,CUTOFF)
        self.assertEqual(2,summary['participants'])
        self.assertEqual(1,summary['solved_pairs'])
        self.assertEqual(2,summary['valid_trials'])
        self.assertEqual(7,summary['submissions'])
        winner=users[0]
        self.assertEqual(2640,winner['penalty_seconds'])
        self.assertEqual(2,winner['problems']['1']['errors_before_ac'])
        self.assertEqual(0,users[1]['ac'])

    def test_pending_result_blocks_reconstruction_and_zero_ties_are_averaged(self):
        with self.assertRaises(ValueError):
            rebuild([row(1,'a','2026-11-22T11:01:00Z',5)],{'a'},START,CUTOFF)
        users,_=rebuild([row(1,'a','2026-11-22T11:01:00Z',-1),row(2,'b','2026-11-22T11:02:00Z',-1)],{'a','b'},START,CUTOFF)
        self.assertEqual([1.5,1.5],[u['place'] for u in users])

    def test_authoritative_first_ac_time_preserved_and_bad_alignment_rejected(self):
        users,_=rebuild([row(1,'a','2026-11-22T11:01:01Z',0)],{'a'},START,CUTOFF)
        rank=[{'uid':'a','ac':1,'total':1,'submissionInfo':{'A':{'isAC':True,'ACTime':60,'errorNum':0}}}]
        elapsed,alignment=align_ac_elapsed(users,rank)
        self.assertEqual({1:60},elapsed)
        self.assertEqual({1:1},alignment['submit_elapsed_minus_rank_elapsed'])
        exact,_=rebuild([row(1,'a','2026-11-22T11:01:01Z',0)],{'a'},START,CUTOFF,elapsed)
        self.assertEqual(60,exact[0]['penalty_seconds'])
        rank[0]['submissionInfo']['A']['ACTime']=59
        with self.assertRaises(ValueError):
            align_ac_elapsed(users,rank)

    def single_rank_import(self, folder, added_rows, configured_end=CUTOFF):
        base=Path(folder)
        a=row(1,'a','2026-11-22T11:01:00Z',0)
        size=1+len(added_rows)
        page=self.page(folder,1,[a,*added_rows],total=size,size=size,pages=1)
        rank=base/'rank.json'
        rank.write_text(json.dumps({'status':200,'data':{'current':1,'pages':1,'total':1,'records':[
            {'uid':'a','rank':1,'ac':1,'total':1,'totalTime':60,'submissionInfo':{'A':{'isAC':True,'ACTime':60}}}]}}))
        info=base/'info.json'
        info.write_text(json.dumps({'status':200,'data':{'id':1,'type':0,'title':'round','startTime':START.isoformat(),
            'endTime':configured_end.isoformat(),'now':'2026-11-23T12:00:00Z'}}))
        cutoff=base/'cutoff.json'
        cutoff.write_text(json.dumps({'contest_id':1,'start':START.isoformat(),'official_cutoff':CUTOFF.isoformat(),
            'official_duration_seconds':9000,'authority':'user'}))
        return argparse.Namespace(pages=[page],rank=rank,contest_info=info,official_cutoff=cutoff,cid='1',
            assumed_rating=1400,data_out=base/'data',out=base/'out')

    def test_unranked_unfinished_submissions_block_import_before_output(self):
        for status in (None,4,5,6,7,9,10,15,99):
            with self.subTest(status=status), tempfile.TemporaryDirectory() as root:
                args=self.single_rank_import(root,[row(2,'unranked',START.isoformat(),status)])
                with self.assertRaisesRegex(ValueError,r'submission 2 has a pending, unsettled or unknown outcome'):
                    import_data(args)
                self.assertFalse(args.data_out.exists())
                self.assertFalse(args.out.exists())

    def test_outside_window_unranked_unfinished_submissions_do_not_block(self):
        with tempfile.TemporaryDirectory() as root:
            rows=[row(2,'before','2026-11-22T10:59:58Z',5),row(3,'late','2026-11-22T13:30:02Z',10)]
            report=import_data(self.single_rank_import(root,rows))
            self.assertEqual(1,report['official_summary']['participants'])
            self.assertEqual(0,report['excluded_official_rows'])

    def test_unranked_submission_with_rounded_cutoff_time_blocks_import(self):
        with tempfile.TemporaryDirectory() as root:
            args=self.single_rank_import(root,[row(2,'unranked',CUTOFF.isoformat(),5)])
            with self.assertRaisesRegex(ValueError,'cutoff may be rounded'):
                import_data(args)
            self.assertFalse(args.data_out.exists())

    def test_cutoff_after_configured_end_is_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            args=self.single_rank_import(root,[],configured_end=timestamp('2026-11-22T13:00:00Z'))
            with self.assertRaisesRegex(ValueError,'configured contest end'):
                import_data(args)
            self.assertFalse(args.data_out.exists())

    def test_active_or_unconfirmed_rank_seal_cannot_hide_official_submissions(self):
        cases=[('2026-11-22T13:00:00Z',None,False),
               ('2026-11-22T13:00:00Z',True,True),
               (CUTOFF.isoformat(),None,True)]
        for seal_time, auto_unseal, expected in cases:
            with self.subTest(seal_time=seal_time,auto_unseal=auto_unseal), tempfile.TemporaryDirectory() as root:
                args=self.single_rank_import(root,[])
                info=json.loads(args.contest_info.read_bytes())
                info['data'].update(sealRank=True,sealRankTime=seal_time,autoRealRank=auto_unseal)
                args.contest_info.write_text(json.dumps(info),encoding='utf-8')
                if expected:
                    self.assertEqual(1,import_data(args)['official_summary']['participants'])
                else:
                    with self.assertRaisesRegex(ValueError,'sealed standings'):
                        import_data(args)
                    self.assertFalse(args.data_out.exists())

    def test_end_to_end_exports_trials_and_excludes_late_only_user(self):
        with tempfile.TemporaryDirectory() as root:
            base=Path(root)
            page=self.page(root,1,[row(1,'a','2026-11-22T11:01:01Z',0),row(2,'b','2026-11-23T11:01:00Z',0)],total=2,size=2,pages=1)
            rank=base/'rank.json'
            rank.write_text(json.dumps({'status':200,'data':{'current':1,'pages':1,'total':2,'records':[
                {'uid':'a','rank':1,'ac':1,'total':1,'totalTime':60,'submissionInfo':{'A':{'isAC':True,'ACTime':60}}},
                {'uid':'b','rank':2,'ac':1,'total':1,'totalTime':86460,'submissionInfo':{'A':{'isAC':True,'ACTime':86460}}}]}}))
            info=base/'info.json'
            info.write_text(json.dumps({'status':200,'data':{'id':1,'type':0,'title':'round','startTime':START.isoformat(),
                'endTime':'2030-11-28T13:00:00Z','now':'2026-11-23T12:00:00Z'}}))
            cutoff=base/'cutoff.json'
            cutoff.write_text(json.dumps({'contest_id':1,'start':START.isoformat(),'official_cutoff':CUTOFF.isoformat(),
                'official_duration_seconds':9000,'authority':'user'}))
            report=import_data(argparse.Namespace(pages=[page],rank=rank,contest_info=info,official_cutoff=cutoff,cid='1',
                assumed_rating=1400,data_out=base/'data',out=base/'out'))
            self.assertEqual(1,report['official_summary']['valid_trials'])
            self.assertEqual('b',report['eligible_users_without_timely_submissions'][0]['uid'])
            self.assertTrue(report['extended_rank_verified'])
            self.assertTrue(report['rating_assumed'])
            self.assertFalse(report['publishable'])
            self.assertTrue((base/'data'/'events.csv').is_file())
            self.assertIn('contest:1:cpid:1',(base/'data'/'events.csv').read_text(encoding='utf-8-sig'))
            self.assertEqual(0,report['standings'][0]['delta'])


if __name__=='__main__':
    unittest.main()
