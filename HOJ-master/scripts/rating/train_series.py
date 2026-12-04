"""Continue real-data training across validated contest imports; derive ability using only earlier contests."""
import argparse
import csv
import json
import math
from collections import Counter, defaultdict
from dataclasses import asdict
from pathlib import Path

from import_submissions import write_csv
from rating_model import Parameters, Player, calibrate, contest_delta, digest, load_contests, read_csv, replay, timestamp, train, write_json


def replay_abilities(contests,parameters=Parameters()):
    ratings,counts={},defaultdict(int)
    before,history={},[]
    numeric=all(contest.cid.isdecimal() for contest in contests)
    events=[(contest.start,1,contest) for contest in contests]+[(contest.end,0,contest) for contest in contests]
    for _,kind,contest in sorted(events,key=lambda x:(x[0],x[1],int(x[2].cid) if numeric else x[2].cid)):
        players=[Player(uid,ratings.get(uid,parameters.initial_rating),place,counts[uid]) for uid,place in sorted(contest.places.items())]
        if kind==1:
            for player in players:
                before[(contest.cid,player.uid)]=(player.rating,player.rated_count)
        else:
            changes=contest_delta(players,parameters)
            if not changes:
                continue
            for player in players:
                change=changes.get(player.uid,0)
                ratings[player.uid]=player.rating+change
                counts[player.uid]+=1
                history.append({'cid':contest.cid,'uid':player.uid,'ended_at':contest.end.isoformat(),
                    'old_rating':player.rating,'delta':change,'rating':player.rating+change,'rated_count':counts[player.uid]})
    return before,history


def continue_training(args):
    if not args.inputs:
        raise ValueError('at least one validated contest import needed')
    all_events,all_standings,sources=[],[],[]
    contests_seen=set()
    for directory in args.inputs:
        metadata=json.loads((directory/'export-metadata.json').read_text(encoding='utf-8-sig'))
        if metadata.get('data_origin')!='user-provided-complete-contest-submissions':
            raise ValueError('series input must be a validated real contest submission import; synthetic and unrelated records are excluded')
        standings=read_csv(directory/'contests.csv',{'cid','uid','started_at','ended_at','place'})
        ids={row['cid'] for row in standings}
        if len(ids)!=1 or ids&contests_seen:
            raise ValueError('each input must contain one distinct contest; duplicate contests are not extra evidence')
        contests_seen.update(ids)
        events=read_csv(directory/'events.csv',{'uid','pid','session_id','started_at','ended_at','rating_at_start','solved','context'})
        cid=next(iter(ids))
        users={row['uid'] for row in standings}
        for row in events:
            if row['session_id']!=f'contest:{cid}' or row['uid'] not in users or row['context']!='contest':
                raise ValueError('event is outside its validated contest population')
            if timestamp(row['started_at'])!=timestamp(metadata['start']) or timestamp(row['ended_at'])!=timestamp(metadata['official_cutoff']):
                raise ValueError('event interval differs from validated official interval')
        all_events.extend(events);all_standings.extend(standings)
        sources.append({'cid':cid,'events_sha256':digest(directory/'events.csv'),'contests_sha256':digest(directory/'contests.csv'),
                        'metadata_sha256':digest(directory/'export-metadata.json'),'observations':len(events)})
    args.out.mkdir(parents=True,exist_ok=True)
    raw=args.out/'series-data'
    raw.mkdir(parents=True,exist_ok=True)
    write_csv(raw/'contests.csv',['cid','uid','started_at','ended_at','place'],all_standings)
    contests=load_contests(raw/'contests.csv')
    cid_to_contest={contest.cid:contest for contest in contests}
    before,history=replay_abilities(contests)
    rated_contests=[contest for contest in contests if len(contest.places)>=2]
    first_end=min((contest.end for contest in rated_contests),default=None)
    later=[contest for contest in rated_contests if first_end is not None and contest.start>=first_end]
    fixed_backtest={'status':'NOT_RUN','reason':'need a later contest starting after the first supplied contest ends'}
    if later:
        default_result=replay(contests,Parameters(),first_end,max(contest.end for contest in rated_contests),'validation')
        fixed_backtest={'status':'PRELIMINARY_FIXED_PARAMETER_BACKTEST','parameters':asdict(Parameters()),
            'result':default_result,'equal_ability_baseline':{'count':default_result['count'],'log_loss':math.log(2),'brier':0.25},
            'note':'Default parameters fixed before this comparison; no selection on later results. Pair comparisons are dependent; one or two later contests are preliminary evidence.'}
        # Tied observed places have outcome 0.5, for which the Brier of the 0.5 baseline is zero.
        tied_pairs=sum(sum(count*(count-1)//2 for count in Counter(contest.places.values()).values()) for contest in later)
        if tied_pairs:
            fixed_backtest['equal_ability_baseline']['brier']=None
            fixed_backtest['equal_ability_baseline']['note']='Brier omitted when ties occur because replay may sample pairs; baseline must use the identical sampled pairs.'
    write_json(args.out/'fixed-parameter-backtest.json',fixed_backtest)
    calibrated=False
    calibration_summary={'status':'NOT_RUN','reason':'need at least three nonoverlapping contests to form warmup, validation and future test periods'}
    if len(rated_contests)>=3:
        # The automatic split is deliberately conservative; interleaved contests need explicit study boundaries.
        ordered=sorted(rated_contests,key=lambda c:(c.start,c.end,c.cid))
        if all(a.end<=b.start for a,b in zip(ordered,ordered[1:])):
            warmup=max(1,len(ordered)//3)
            validation=max(1,(len(ordered)-warmup)//2)
            train_end=ordered[warmup].start
            validation_end=ordered[warmup+validation].start
            calibration_summary=calibrate(argparse.Namespace(contests=raw/'contests.csv',train_end=train_end.isoformat(),
                validation_end=validation_end.isoformat(),scales=[300,400,500],learning_rates=[0.25,0.5],
                newcomer_multipliers=[1,1.5],newcomer_contests=5,max_pairs=2000,out=args.out/'calibration'))
            calibrated=True
    for row in all_events:
        cid=row['session_id'].split(':',1)[1]
        contest=cid_to_contest[cid]
        if timestamp(row['started_at'])!=contest.start or timestamp(row['ended_at'])!=contest.end:
            raise ValueError('submission interval and contest ranking interval disagree')
        row['rating_at_start']=before[(cid,row['uid'])][0]
    write_csv(raw/'events.csv',['uid','pid','session_id','started_at','ended_at','rating_at_start','solved','context'],all_events)
    write_csv(args.out/'replayed-rating-history.csv',['cid','uid','ended_at','old_rating','delta','rating','rated_count'],history)
    evidence_note={'data_origin':'real-contest-series','rating_assumed':True,'initial_rating':1400,
        'historical_ability_verified':False,'ability_source':'default Elo replay of supplied preceding contests; no future outcomes used',
        'scale_warning':'history may be incomplete; initial rating is a prior, not a verified skill measurement',
        'problem_identity':'contest-scoped cpid; same task across contests not merged without a verified global identity',
        'parameters':asdict(Parameters()),'sources':sources}
    write_json(raw/'export-metadata.json',evidence_note)
    cutoff=max(contest.end for contest in contests).isoformat()
    model_summary=train(argparse.Namespace(events=raw/'events.csv',context='contest',cutoff=cutoff,fit_only=True,
        priors=None,prior_rating=1400,prior_sd=400,scale=400,minimum=0,maximum=8000,out=args.out/'model'))
    historical_samples=sum(before[(row['session_id'].split(':',1)[1],row['uid'])][1]>0 for row in all_events)
    summary={'contests':len(contests),'raw_observations':len(all_events),'unique_players':len({row['uid'] for row in all_standings}),
        'observations_with_preceding_contest':historical_samples,'cold_start_observations':len(all_events)-historical_samples,
        'problem_training':model_summary['data'],'problem_evaluation':'NOT_EVALUATED',
        'fixed_parameter_backtest':fixed_backtest,
        'calibration_executed':calibrated,'calibration':calibration_summary,
        'publishable':False,'sources':sources,'out':str(args.out)}
    write_json(args.out/'series-summary.json',summary)
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inputs',type=Path,nargs='+',required=True,help='official data directories produced by import_submissions or import_bundle')
    parser.add_argument('--out',type=Path,required=True)
    args=parser.parse_args()
    try:
        print(json.dumps(continue_training(args),ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f'series training: {error}\n')
