"""Evaluate frozen task and Elo parameters on an untouched historical batch."""
import argparse
import json
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from codeforces_precision import causal_replay, cluster_interval, readiness, task_features, task_metrics, task_predict
from rating_model import digest, load_observations, read_csv, timestamp, write_json


def validate_nonoverlapping_contests(contests):
    """Reject any temporal overlap, including nested intervals missed by neighbors."""
    ordered=sorted(contests,key=lambda row:(timestamp(row['start']),timestamp(row['end']),str(row['contest_id'])))
    active_end=None
    active_id=None
    for contest in ordered:
        start,end=timestamp(contest['start']),timestamp(contest['end'])
        if end<=start:
            raise ValueError(f"invalid contest interval: {contest['contest_id']}")
        if active_end is not None and start<active_end:
            raise ValueError(f"overlapping replication contests: {active_id} and {contest['contest_id']}")
        if active_end is None or end>active_end:
            active_end,active_id=end,str(contest['contest_id'])


def run(args):
    plan=json.loads((args.model/'experiment-plan.json').read_text(encoding='utf-8'))
    task_source=json.loads((args.model/'task-rating-evaluation.json').read_text(encoding='utf-8'))
    frozen_task=json.loads((args.model/'task-rating-calibrator.json').read_text(encoding='utf-8'))['model']
    if frozen_task!=task_source['model']:raise ValueError('frozen task model does not match evaluation artifact')
    parameters=json.loads((args.model/'contest-parameters.json').read_text(encoding='utf-8'))['parameters']
    metadata=json.loads((args.data/'export-metadata.json').read_text(encoding='utf-8'))
    if metadata.get('data_origin')!='codeforces-public-api' or metadata.get('rating_assumed') is not False:
        raise ValueError('verified CF source required')
    contests=sorted(metadata['contests'],key=lambda row:timestamp(row['start']))
    validate_nonoverlapping_contests(contests)
    ids=[str(row['contest_id']) for row in contests]
    if set(ids)&set(plan['training']+plan['validation']+plan['test']):raise ValueError('replication contests overlap training batch')
    warmup=args.warmup_contests if args.warmup_contests is not None else len(ids)-8
    if warmup<1 or len(ids)-warmup<8:raise ValueError('need warmup and at least eight replication evaluation contests')
    test=ids[warmup:]
    args.out.mkdir(parents=True,exist_ok=True)
    write_json(args.out/'frozen-replication-plan.json',{'created_at':datetime.now(timezone.utc).isoformat(),
        'task_model_sha256':digest(args.model/'task-rating-calibrator.json'),
        'contest_model_sha256':digest(args.model/'contest-parameters.json'),
        'metadata_sha256':digest(args.data/'export-metadata.json'),
        'replication_code_sha256':digest(Path(__file__)),
        'warmup':ids[:warmup],'test':test,'no_fitting':True,
        'interpretation':'independent earlier historical period; not a future deployment test'})
    raw=read_csv(args.data/'rated-contestants.csv',{'cid','uid','official_rank','old_rating','started_at','ended_at'})
    people=[{**row,'old_rating':int(row['old_rating']),'official_rank':int(row['official_rank'])} for row in raw]
    items,_=load_observations(args.data/'events.csv','contest')
    catalog=json.loads((args.data/'problems.json').read_text(encoding='utf-8'))
    features=task_features(items,catalog,people)
    held=[row for row in features if row['cid'] in test and isinstance(row['reference_rating'],(float,int))]
    predictions=[task_predict(row,frozen_task) for row in held]
    # Baseline values persist from training; never infer them from replication labels.
    baseline=task_source['index_baseline_model']
    base_predictions=[baseline['by_index'].get(row['index'][0],baseline['fallback']) for row in held]
    grouped=defaultdict(list)
    for row,prediction in zip(held,predictions):grouped[row['cid']].append(abs(row['reference_rating']-prediction))
    task={'test_tasks':len(held),'test':task_metrics(held,predictions),'index_median_test':task_metrics(held,base_predictions),
        'contest_mean_mae_95':cluster_interval([float(np.mean(grouped[cid])) for cid in test if cid in grouped]),
        'model_frozen':True,'predictions':[{'pid':row['pid'],'estimate':p,'reference_rating':row['reference_rating']} for row,p in zip(held,predictions)]}
    selected=causal_replay(people,parameters['scale'],parameters['learning_rate'],set(test),args.max_pairs)
    base=causal_replay(people,400,0.5,set(test),args.max_pairs)
    static=causal_replay(people,parameters['scale'],0,set(test),args.max_pairs)
    selected.pop('snapshots');base.pop('snapshots');static.pop('snapshots')
    base_byid={row['cid']:row for row in base['per_contest']}
    static_byid={row['cid']:row for row in static['per_contest']}
    improvements=[base_byid[row['cid']]['log_loss']-row['log_loss'] for row in selected['per_contest']]
    updates=[static_byid[row['cid']]['log_loss']-row['log_loss'] for row in selected['per_contest']]
    contest={'selected_learning_rate':parameters['learning_rate'],'selected_scale':parameters['scale'],
        'test':selected,'default_400_rate_0_5_test':base,'same_scale_no_update_test':static,
        'test_loss_improvement_95':cluster_interval(improvements),'test_update_gain_95':cluster_interval(updates),
        'improved_test_contests':sum(value>0 for value in improvements),'model_frozen':True}
    ready=readiness(task,contest)
    write_json(args.out/'task-rating-evaluation.json',task)
    write_json(args.out/'elo-update-evaluation.json',contest)
    write_json(args.out/'readiness.json',ready)
    summary={'contests':len(contests),'players':metadata['unique_players'],'attempts':len(items),'test_contests':test,
        'task_test':task['test'],'task_baseline':task['index_median_test'],
        'contest_test_loss':selected['mean_contest_log_loss'],'contest_baseline_loss':base['mean_contest_log_loss'],
        'contest_improvement_95':contest['test_loss_improvement_95'],'update_gain_95':contest['test_update_gain_95'],
        'calibration_error':selected['mean_contest_calibration_error'],'ready':ready}
    write_json(args.out/'summary.json',summary)
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path,required=True)
    parser.add_argument('--model',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--warmup-contests',type=int,help='default reserves latest eight rated contests for fixed replication')
    parser.add_argument('--max-pairs',type=int,default=5000)
    args=parser.parse_args()
    print(json.dumps(run(args),ensure_ascii=False,indent=2))
