"""Fetch official Codeforces public API snapshots and extract rated individual contest attempts."""
import argparse
import csv
import gzip
import json
import os
import re
import time
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path
from tempfile import NamedTemporaryFile
from urllib.parse import urlencode
from urllib.request import Request, urlopen

from rating_model import digest, write_json


API = 'https://codeforces.com/api/'
VALID_VERDICTS = {'OK','WRONG_ANSWER','TIME_LIMIT_EXCEEDED','MEMORY_LIMIT_EXCEEDED',
                  'RUNTIME_ERROR','IDLENESS_LIMIT_EXCEEDED','PRESENTATION_ERROR'}
PENDING_VERDICTS = {None,'TESTING'}


def utc(seconds):
    return datetime.fromtimestamp(seconds,timezone.utc).isoformat()


def contest_division(contest):
    match=re.search(r'\(Div\. ([23])\)',contest.get('name',''))
    return f'div{match.group(1)}' if match else 'other'


def supported_scoring(contest):
    return contest.get('type')=='CF' or (contest_division(contest)=='div3' and contest.get('type')=='ICPC'
        and contest.get('name','').startswith('Codeforces Round '))


def official_submission_time(submission,contest):
    creation=submission.get('creationTimeSeconds',0)
    relative=submission.get('relativeTimeSeconds')
    author=submission.get('author',{})
    start=contest['startTimeSeconds']
    if (author.get('participantType')=='CONTESTANT' and type(relative) is int and relative>=0
            and author.get('startTimeSeconds',start)==start and abs(creation-(start+relative))<=1):
        # CF can truncate relative elapsed seconds while wall time is rounded
        # to the next second at the deadline. Official elapsed time wins only
        # for an exact 0/1-second discrepancy, never arbitrary disagreement.
        return start+relative
    return creation


def api_list_result(method, data):
    if not isinstance(data, dict):
        raise ValueError(f'{method}: invalid API response')
    if data.get('status') != 'OK':
        raise ValueError(f"{method}: {data.get('comment', 'API failed')}")
    result = data.get('result')
    if not isinstance(result, list) or any(not isinstance(row, dict) for row in result):
        raise ValueError(f'{method}: missing or invalid API result list')
    return result


def write_cache(path, data):
    # A partial write must never replace a previously complete snapshot.
    temp = None
    try:
        with NamedTemporaryFile(mode='w', encoding='utf-8',
                                dir=path.parent, suffix='.tmp', delete=False) as stream:
            temp = Path(stream.name)
            stream.write(json.dumps(data, ensure_ascii=False, indent=2, allow_nan=False) + '\n')
            stream.flush()
            os.fsync(stream.fileno())
        temp.replace(path)
    finally:
        if temp is not None:
            temp.unlink(missing_ok=True)


class CodeforcesApi:
    """Sequential, cached reads; at most one network request per 2.2 seconds."""
    def __init__(self,cache: Path):
        self.cache=cache
        self.cache.mkdir(parents=True,exist_ok=True)
        self.last_request=0.0

    def get(self,method,parameters):
        key=method+'-'+('-'.join(f'{name}-{value}' for name,value in sorted(parameters.items())) or 'all')+'.json'
        path=self.cache/key
        try:
            data=json.loads(path.read_text(encoding='utf-8-sig'))
            return api_list_result(method,data),path
        except (FileNotFoundError,ValueError):
            # Keep damaged data in place until a validated replacement is ready.
            pass
        url=API+method+('?' + urlencode(parameters) if parameters else '')
        for attempt in range(3):
            remaining=2.2-(time.monotonic()-self.last_request)
            if remaining>0:time.sleep(remaining)
            self.last_request=time.monotonic()
            try:
                request=Request(url,headers={'Accept':'application/json','Accept-Encoding':'gzip','User-Agent':'HOJ-Rating-Research/1.0'})
                with urlopen(request,timeout=45) as response:
                    if response.headers.get('Content-Encoding','').lower()=='gzip':
                        with gzip.GzipFile(fileobj=response) as decoded:data=json.load(decoded)
                    else:data=json.load(response)
                result=api_list_result(method,data)
                write_cache(path,data)
                return result,path
            except (OSError,ValueError,EOFError) as error:
                if attempt==2:raise
                print(f'API retry {attempt+1}: {method}: {error}',flush=True)
                time.sleep(2.2*(attempt+1))
        raise RuntimeError('unreachable')


def extract_contest(contest: dict,changes: list,submissions: list) -> tuple[list,list,list,dict]:
    cid=contest['id']
    if contest.get('phase')!='FINISHED' or not supported_scoring(contest) or contest.get('frozen'):
        raise ValueError('only finished, unfrozen CF scoring contests or official ICPC-scoring Div.3 rounds are included')
    start=contest['startTimeSeconds']
    end=start+contest['durationSeconds']
    ratings={}
    for event in changes:
        if event.get('contestId')!=cid or not event.get('handle'):
            raise ValueError('rating event belongs to another contest or lacks handle')
        handle=event['handle'].casefold()
        if handle in ratings or type(event.get('oldRating')) is not int or event.get('rank',0)<1:
            raise ValueError('duplicate handle or invalid rating event')
        ratings[handle]=event
    if not ratings:raise ValueError('contest has no published rating changes')
    positive={handle:event for handle,event in ratings.items() if event['oldRating']>0}
    groups=defaultdict(list)
    source_handles=set()
    interval_handles=set()
    ids=set()
    problems={}
    skipped=Counter()
    for submission in submissions:
        sid=submission.get('id')
        if sid in ids:raise ValueError('duplicate submission ID in API snapshot')
        ids.add(sid)
        if submission.get('contestId')!=cid:
            raise ValueError('submission belongs to another contest')
        author=submission.get('author',{})
        members=author.get('members',[])
        when=official_submission_time(submission,contest)
        if len(members)==1 and start<=when<end:
            interval_handles.add(members[0]['handle'].casefold())
        if author.get('participantType')!='CONTESTANT' or len(members)!=1 or author.get('ghost'):
            skipped['non_individual_official']+=1;continue
        handle=members[0]['handle'].casefold()
        if not start<=when<end:
            skipped['outside_official_window']+=1;continue
        if handle not in ratings:
            skipped['not_in_rating_changes']+=1;continue
        source_handles.add(handle)
        if handle not in positive:
            skipped['unknown_first_rating']+=1;continue
        verdict=submission.get('verdict')
        if verdict in PENDING_VERDICTS:
            raise ValueError(f'submission {sid} has an unfinished verdict')
        if verdict not in VALID_VERDICTS:
            skipped[verdict or 'unknown_verdict']+=1;continue
        if verdict=='OK' and submission.get('testset')!='TESTS':
            raise ValueError(f'submission {sid} is only a pretest pass, not a final full acceptance')
        problem=submission['problem']
        if problem.get('type')!='PROGRAMMING' or not problem.get('index'):
            skipped['unsupported_problem']+=1;continue
        # CF contest problem identity is stable within the contest; shared Div.1/2 aliases stay separate.
        pid=f"cf:{problem['contestId']}:{problem['index']}"
        problems[pid]={'pid':pid,'contest_id':problem['contestId'],'index':problem['index'],
            'title':problem['name'],'tags':problem.get('tags',[]),'reference_rating':problem.get('rating')}
        groups[(handle,pid)].append(submission)
    missing=set(ratings)-source_handles
    unexplained=missing-interval_handles
    if unexplained:
        raise ValueError(f'contest.status snapshot has no in-window submissions for {len(unexplained)} rating participants; review download coverage')
    observations=[]
    for (handle,pid),rows in sorted(groups.items()):
        event=positive[handle]
        observations.append({'uid':f'cf:{handle}','pid':pid,'session_id':f'cf-contest:{cid}',
            'started_at':utc(start),'ended_at':utc(end),'rating_at_start':event['oldRating'],
            'solved':int(any(row['verdict']=='OK' for row in rows)),'context':'contest',
            'valid_submissions':len(rows)})
    people=[{'cid':str(cid),'uid':f'cf:{handle}','handle':event['handle'],'started_at':utc(start),'ended_at':utc(end),
        'official_rank':event['rank'],'old_rating':event['oldRating'],'new_rating':event['newRating']} for handle,event in sorted(positive.items())]
    summary={'contest_id':cid,'name':contest['name'],'start':utc(start),'end':utc(end),
        'division':contest_division(contest),'scoring_type':contest['type'],
        'raw_submissions':len(submissions),'official_rated_participants':len(ratings),
        'participants_with_known_old_rating':len(positive),'excluded_first_rating_participants':len(ratings)-len(positive),
        'verified_official_submission_handles':len(source_handles),'rating_handles_with_reclassified_submissions':len(missing),
        'reclassification_handling':'rated rank rows retained; non-CONTESTANT/invalid submissions excluded from difficulty labels',
        'boundary_time_source':'official relativeTimeSeconds when same contest start and wall/elapsed discrepancy at most one second; otherwise creationTimeSeconds',
        'elapsed_boundary_adjustments':sum(official_submission_time(row,contest)!=row.get('creationTimeSeconds',0) for row in submissions),
        'attempted_trials':len(observations),
        'solved_trials':sum(row['solved'] for row in observations),'problems':len(problems),'skipped':dict(skipped)}
    return observations,people,list(problems.values()),summary


def write_csv(path,fields,rows):
    with path.open('w',encoding='utf-8-sig',newline='') as handle:
        writer=csv.DictWriter(handle,fieldnames=fields,extrasaction='ignore')
        writer.writeheader();writer.writerows(rows)


def download(args):
    args.out.mkdir(parents=True,exist_ok=True)
    api=CodeforcesApi(args.out/'cache')
    catalog,catalog_path=api.get('contest.list',{'gym':'false'})
    byid={contest['id']:contest for contest in catalog}
    if args.contest_ids:
        contests=[byid[cid] for cid in args.contest_ids]
    else:
        # Same division/scoring family; fetch oldest to newest after choosing recent rounds.
        division=getattr(args,'division',2)
        contests=[c for c in catalog if c.get('phase')=='FINISHED' and supported_scoring(c) and not c.get('frozen')
                  and re.search(r'^Codeforces Round .*\(Div\. '+str(division)+r'\)',c['name'])][:args.latest]
    if not contests or len({c['id'] for c in contests})!=len(contests):
        raise ValueError('need nonempty unique contest selection')
    events,people,problems,summaries,sources=[],[],{},[],[]
    excluded=[]
    for contest in sorted(contests,key=lambda c:(c['startTimeSeconds'],c['id'])):
        cid=contest['id']
        print(f'Downloading {cid}: {contest["name"]}',flush=True)
        changes,changes_path=api.get('contest.ratingChanges',{'contestId':cid})
        if not changes and getattr(args,'skip_unrated',False):
            excluded.append({'contest_id':cid,'name':contest['name'],'reason':'no published rating changes',
                'rating_changes_sha256':digest(changes_path)})
            print(f'Excluded {cid}: no published rating changes',flush=True)
            continue
        submissions,submissions_path=api.get('contest.status',{'contestId':cid})
        e,p,t,s=extract_contest(contest,changes,submissions)
        events.extend(e);people.extend(p);problems.update({task['pid']:task for task in t});summaries.append(s)
        sources.append({'contest_id':cid,'rating_changes_sha256':digest(changes_path),'submissions_sha256':digest(submissions_path)})
        print(f'Extracted {cid}: {len(e)} trials, {len(p)} rated contestants with established ratings',flush=True)
    if not summaries:raise ValueError('no rated contests in selection')
    write_csv(args.out/'events.csv',['uid','pid','session_id','started_at','ended_at','rating_at_start','solved','context','valid_submissions'],events)
    write_csv(args.out/'rated-contestants.csv',['cid','uid','handle','started_at','ended_at','official_rank','old_rating','new_rating'],people)
    write_json(args.out/'problems.json',problems)
    metadata={'data_origin':'codeforces-public-api','rating_assumed':False,'ability_source':'contest.ratingChanges.oldRating',
        'historical_ability_verified':True,'label_definition':'attempt-conditioned full OK by official end for single-member CONTESTANT; practice/virtual/unrated/compile-only excluded',
        'contest_population':'official rated CF rounds; known positive oldRating only',
        'divisions':sorted({summary['division'] for summary in summaries}),
        'first_contest_handling':'oldRating=0 excluded rather than guessed',
        'ranking_source':'official contest.ratingChanges.rank, not potentially filtered contest.standings',
        'snapshot_note':'current published final verdicts and ratings; revisions before snapshot are not historically archived',
        'catalog_sha256':digest(catalog_path),'contests':summaries,'sources':sources,
        'total_observations':len(events),'total_player_contest_rows':len(people),'unique_players':len({row['uid'] for row in people}),
        'school_data_included':False,'excluded_contests':excluded,'api_docs':'https://codeforces.com/apiHelp'}
    write_json(args.out/'export-metadata.json',metadata)
    return metadata


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out',type=Path,default=Path(__file__).parent/'data/codeforces')
    group=parser.add_mutually_exclusive_group()
    group.add_argument('--latest',type=int,default=5,help='latest regular CF-scoring Div.2 rounds')
    group.add_argument('--contest-ids',type=int,nargs='+')
    parser.add_argument('--division',type=int,choices=[2,3],default=2,help='division to select when using --latest')
    parser.add_argument('--skip-unrated',action='store_true',help='audit and exclude empty published rating-change lists; other errors still stop export')
    args=parser.parse_args()
    try:
        if args.latest<1:raise ValueError('latest must be positive')
        result=download(args)
        print(json.dumps({key:result[key] for key in ('total_observations','total_player_contest_rows','unique_players','contests')},ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f'Codeforces export: {error}\n')
