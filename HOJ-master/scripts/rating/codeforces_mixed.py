"""Calibrate Div.3 relative update weight while keeping Div.2 and v1 scale/rate fixed.

Both divisions share each user's causal rating history. Evaluation uses equal
division weighting, not the much larger count of Div.2 contests or player pairs.
"""
import argparse
import hashlib
import json
import math
from collections import Counter, defaultdict
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from codeforces_data import write_csv
from codeforces_precision import canonical_places, cluster_interval, fast_contest_delta
from rating_model import digest, read_csv, timestamp, write_json
from train_codeforces import sample_pair_scores


def load_mixed(inputs):
    people=[]
    contests={}
    sources=[]
    for source in inputs:
        metadata_bytes=(source/'export-metadata.json').read_bytes()
        metadata=json.loads(metadata_bytes)
        if metadata.get('data_origin')!='codeforces-public-api' or metadata.get('rating_assumed') is not False:
            raise ValueError('verified Codeforces historical ratings required')
        local={}
        for contest in metadata['contests']:
            name=contest['name']
            division='div3' if '(Div. 3)' in name else 'div2' if '(Div. 2)' in name else None
            if division is None:raise ValueError('only explicitly identified Div.2 and Div.3 rounds supported')
            cid=str(contest['contest_id'])
            if cid in contests:raise ValueError('duplicate contest across input directories')
            local[cid]={**contest,'division':division}
        people_path=source/'rated-contestants.csv'
        people_bytes=people_path.read_bytes()
        raw=read_csv(people_path,{'cid','uid','old_rating','official_rank','started_at','ended_at'},source_bytes=people_bytes)
        coverage=Counter()
        for row in raw:
            if row['cid'] not in local:raise ValueError('unknown contest in rated population')
            if int(row['old_rating'])<=0 or int(row['official_rank'])<1:raise ValueError('invalid known ability or rank')
            contest=local[row['cid']]
            if timestamp(row['started_at'])!=timestamp(contest['start']) or timestamp(row['ended_at'])!=timestamp(contest['end']):
                raise ValueError('rated population intervals differ from contest metadata')
            coverage[row['cid']]+=1
            people.append({**row,'old_rating':int(row['old_rating']),'official_rank':int(row['official_rank']),
                'division':local[row['cid']]['division']})
        for cid,contest in local.items():
            if coverage[cid]!=contest['participants_with_known_old_rating']:raise ValueError('rated population coverage differs from export')
        contests.update(local)
        sources.append({'directory':str(source.resolve()),'metadata_sha256':hashlib.sha256(metadata_bytes).hexdigest(),
            'rated_people_sha256':hashlib.sha256(people_bytes).hexdigest()})
    ordered=sorted(contests,key=lambda cid:(timestamp(contests[cid]['start']),cid))
    if len({(row['cid'],row['uid']) for row in people})!=len(people):raise ValueError('duplicate rated contestant')
    for earlier,later in zip(ordered,ordered[1:]):
        if timestamp(contests[earlier]['end'])>timestamp(contests[later]['start']):
            raise ValueError('overlapping contests require an event-based temporal design')
    return people,contests,sources


def select_period(people,contests,start=None,end=None):
    ids={cid for cid,c in contests.items() if (start is None or timestamp(c['start'])>=start)
        and (end is None or timestamp(c['end'])<=end)}
    return [row for row in people if row['cid'] in ids],{cid:c for cid,c in contests.items() if cid in ids}


def summarize_scores(scores):
    if not scores:raise ValueError('empty evaluation split')
    divisions={}
    for division in ('div2','div3'):
        rows=[row for row in scores if row['division']==division]
        if not rows:raise ValueError('both divisions required in evaluation')
        divisions[division]={'contest_count':len(rows),'pairs':sum(row['count'] for row in rows),
            'log_loss':float(np.mean([row['log_loss'] for row in rows])),
            'brier':float(np.mean([row['brier'] for row in rows])),
            'calibration_error':float(np.mean([sum(b['count']*abs(b['predicted']-b['observed']) for b in row['calibration'])/row['count'] for row in rows]))}
    return {'balanced_division_log_loss':float(np.mean([row['log_loss'] for row in divisions.values()])),
        'balanced_division_brier':float(np.mean([row['brier'] for row in divisions.values()])),
        'by_division':divisions,'per_contest':scores,'contest_count':len(scores)}


def mixed_replay(people,contests,scale,base_rate,div3_weight,evaluated_ids,max_pairs=5000):
    if not math.isfinite(div3_weight) or div3_weight<0 or base_rate*div3_weight>1:
        raise ValueError('Div.3 weight must keep effective update rate between zero and one')
    grouped=defaultdict(list)
    for row in people:grouped[row['cid']].append(row)
    ordered=sorted(grouped,key=lambda cid:(timestamp(contests[cid]['start']),cid))
    ratings={}
    prior_divisions=defaultdict(set)
    scores=[]
    snapshots=[]
    for cid in ordered:
        rows=canonical_places(grouped[cid])
        division=contests[cid]['division']
        for row in rows:
            if row['uid'] not in ratings:ratings[row['uid']]=row['old_rating']
        players=[{**row,'rating':ratings[row['uid']]} for row in rows]
        if cid in evaluated_ids:
            score=sample_pair_scores([{**row,'old_rating':row['rating']} for row in players],scale,max_pairs)
            scores.append({**score['per_contest'][0],'division':division,'start':contests[cid]['start'],
                'previously_observed_players':sum(bool(prior_divisions[row['uid']]) for row in players),
                'players_with_other_division_history':sum(bool(prior_divisions[row['uid']]-{division}) for row in players)})
            snapshots.extend({'cid':cid,'division':division,'uid':row['uid'],'rating_before':row['rating'],'place':row['place']} for row in players)
        effective_rate=base_rate*(div3_weight if division=='div3' else 1)
        if effective_rate>0:
            # Weight enters the learning rate before integer and population
            # corrections. Zero skips the complete settlement, corrections too.
            changes=fast_contest_delta(players,scale,effective_rate)
            for uid,value in changes.items():ratings[uid]+=value
        for row in players:prior_divisions[row['uid']].add(division)
    return {**summarize_scores(scores),'div2_weight':1,'div3_weight':div3_weight,'scale':scale,'base_learning_rate':base_rate,
        'effective_div3_learning_rate':base_rate*div3_weight,'snapshots':snapshots,
        'initialization':'first observed positive official oldRating only; subsequent ratings replay both divisions',
        'history_scope':'only selected Div.2 and Div.3 rounds; other official contests not restored',
        'newcomer_multiplier':1,'newcomer_counts_trained':False}


def compare_models(model,baseline):
    baseline_rows={row['cid']:row for row in baseline['per_contest']}
    result={}
    for division in ('div2','div3'):
        rows=[row for row in model['per_contest'] if row['division']==division]
        gains=[baseline_rows[row['cid']]['log_loss']-row['log_loss'] for row in rows]
        result[division]={'log_loss_improvement':float(np.mean(gains)),
            'improvement_95':cluster_interval(gains),'improved_contests':sum(gain>0 for gain in gains),
            'contest_count':len(rows)}
    # Each division has equal influence; resample chronological blocks within
    # divisions. Pair-level samples are never treated as independent evidence.
    rng=np.random.default_rng(6207)
    division_samples=[]
    for division in ('div2','div3'):
        values=np.array([baseline_rows[row['cid']]['log_loss']-row['log_loss'] for row in model['per_contest'] if row['division']==division])
        starts=rng.integers(0,len(values),(4000,math.ceil(len(values)/2)))
        indices=(starts[:,:,None]+np.arange(2))%len(values)
        division_samples.append(values[indices.reshape(4000,-1)[:,:len(values)]].mean(axis=1))
    samples=np.mean(division_samples,axis=0)
    return {'balanced_improvement':baseline['balanced_division_log_loss']-model['balanced_division_log_loss'],
        'balanced_improvement_95':[float(np.quantile(samples,0.025)),float(np.quantile(samples,0.975))],
        'by_division':result}


def split_ids(contests,validation_start,test_start):
    if validation_start>=test_start:raise ValueError('test must follow validation')
    groups={'training':[],'validation':[],'test':[]}
    for cid,c in sorted(contests.items(),key=lambda item:timestamp(item[1]['start'])):
        start,end=timestamp(c['start']),timestamp(c['end'])
        if end<=validation_start:phase='training'
        elif start>=validation_start and end<=test_start:phase='validation'
        elif start>=test_start:phase='test'
        else:raise ValueError('contest crosses split boundary')
        groups[phase].append(cid)
    for phase,ids in groups.items():
        coverage=Counter(contests[cid]['division'] for cid in ids)
        if min(coverage['div2'],coverage['div3'])<2:raise ValueError('need at least two contests per division per split')
    return groups


def calibrate_weights(people,contests,split,scale,rate,weights,max_pairs):
    development=[row for row in people if row['cid'] in split['training']+split['validation']]
    candidates=[]
    for weight in weights:
        score=mixed_replay(development,contests,scale,rate,weight,set(split['validation']),max_pairs)
        score.pop('snapshots')
        candidates.append({'div3_weight':weight,'validation':score})
        print(f"Div3 weight={weight:g}: balanced validation {score['balanced_division_log_loss']:.6f}; Div2 {score['by_division']['div2']['log_loss']:.6f}; Div3 {score['by_division']['div3']['log_loss']:.6f}",flush=True)
    winner=min(candidates,key=lambda row:(row['validation']['balanced_division_log_loss'],abs(row['div3_weight']-1)))
    equal_winner=next(row for row in candidates if row['div3_weight']==1)
    test=mixed_replay(people,contests,scale,rate,winner['div3_weight'],set(split['test']),max_pairs)
    equal=mixed_replay(people,contests,scale,rate,1,set(split['test']),max_pairs)
    no_div3=mixed_replay(people,contests,scale,rate,0,set(split['test']),max_pairs)
    snapshots=test.pop('snapshots');equal.pop('snapshots');no_div3.pop('snapshots')
    return {'selected_div3_weight':winner['div3_weight'],'div2_weight':1,'scale':scale,'base_learning_rate':rate,
        'candidates':candidates,'validation':winner['validation'],'equal_weight_validation':equal_winner['validation'],
        'test':test,'equal_weight_test':equal,'no_div3_update_test':no_div3,
        'versus_equal_test':compare_models(test,equal),'versus_no_div3_test':compare_models(test,no_div3),
        'selection_used_test':False,'snapshots':snapshots}


def frozen_replication(people,contests,model,test_start,max_pairs):
    evaluated={cid for cid,c in contests.items() if timestamp(c['start'])>=test_start}
    for division in ('div2','div3'):
        if sum(contests[cid]['division']==division for cid in evaluated)<4:raise ValueError('need four replication contests in each division')
    parameters=(model['scale'],model['base_learning_rate'])
    selected=mixed_replay(people,contests,*parameters,model['selected_div3_weight'],evaluated,max_pairs)
    equal=mixed_replay(people,contests,*parameters,1,evaluated,max_pairs)
    no_div3=mixed_replay(people,contests,*parameters,0,evaluated,max_pairs)
    selected.pop('snapshots');equal.pop('snapshots');no_div3.pop('snapshots')
    return {'model_frozen':True,'test':selected,'equal_weight_test':equal,'no_div3_update_test':no_div3,
        'versus_equal_test':compare_models(selected,equal),'versus_no_div3_test':compare_models(selected,no_div3)}


def adoption_decision(primary,replication):
    checks={}
    for label,report in (('primary',primary),('replication',replication)):
        comparison=report['versus_equal_test']
        gain=report['versus_no_div3_test']
        checks[label+'_balanced_gain_over_equal_positive']=comparison['balanced_improvement_95'][0]>0
        checks[label+'_no_division_loss_increase_over_0_002']=all(row['log_loss_improvement']>=-0.002 for row in comparison['by_division'].values())
        checks[label+'_gain_over_omitting_div3_positive']=gain['balanced_improvement_95'][0]>0
    special=all(checks.values()) and primary['selected_div3_weight']!=1
    # A non-equal weight is adopted only with replicated added value. Selection
    # artifact stays immutable even if this predeclared gate retains equal weights.
    return {'checks':checks,'non_equal_weight_supported':special,
        'validation_selected_div3_weight':primary['selected_div3_weight'],'recommended_div3_weight':primary['selected_div3_weight'] if special else 1,
        'div2_weight':1,'rule':'non-equal weight needs positive block interval vs equal in both periods and no division deterioration >0.002; otherwise retain equal',
        'production_deployment_applied':False,'newcomers_validated':False}


def dataset_summary(people,contests):
    users=defaultdict(set)
    for row in people:users[row['division']].add(row['uid'])
    return {'contests':len(contests),'contests_by_division':dict(Counter(c['division'] for c in contests.values())),
        'player_contest_rows':len(people),'unique_players':len(set().union(*users.values())),
        'cross_division_players':len(users['div2']&users['div3'])}


def run(args):
    people,contests,sources=load_mixed(args.inputs)
    replication_people,replication_contests,replication_sources=load_mixed(args.replication_inputs)
    people,contests=select_period(people,contests,timestamp(args.period_start),timestamp(args.period_end))
    replication_people,replication_contests=select_period(replication_people,replication_contests,timestamp(args.replication_start),timestamp(args.replication_end))
    if set(contests)&set(replication_contests):raise ValueError('primary and replication contests overlap')
    split=split_ids(contests,timestamp(args.validation_start),timestamp(args.test_start))
    v1=json.loads(args.base_model.read_text(encoding='utf-8'))['parameters']
    scale,rate=v1['scale'],v1['learning_rate']
    weights=sorted(set(args.weights+[1]))
    if any(not math.isfinite(w) or w<=0 or w*rate>1 for w in weights):raise ValueError('weight violates effective-rate range')
    args.out.mkdir(parents=True,exist_ok=True)
    plan={'created_at':datetime.now(timezone.utc).isoformat(),'split':split,'scale_fixed':scale,'base_learning_rate_fixed':rate,
        'div2_weight_fixed':1,'candidate_div3_weights':weights,'selection_metric':'equal division mean of per-contest validation log_loss',
        'source_inputs':sources,'replication_inputs':replication_sources,'base_model_sha256':digest(args.base_model),
        'replication_test_start':args.replication_test_start,'max_pairs':args.max_pairs,
        'primary_period':[args.period_start,args.period_end],'replication_period':[args.replication_start,args.replication_end],
        'numpy_version':np.__version__,
        'code_hashes':{name:digest(Path(__file__).parent/name) for name in ('codeforces_mixed.py','codeforces_precision.py','codeforces_data.py','train_codeforces.py','rating_model.py')},
        'adoption_gate':'replicated block interval improvement over equal; each division degradation <=0.002; improvement over no Div3 updates',
        'previous_div2_outcomes_reused':True,'new_div3_outcomes_previously_evaluated':False,
        'evaluation_note':'Div2 source outcomes used in prior v1 evaluation; mixed-history comparison is new, not a fresh independent Div2-only accuracy claim'}
    write_json(args.out/'experiment-plan.json',plan)
    print(f"Mixed main data: {dataset_summary(people,contests)}",flush=True)
    primary=calibrate_weights(people,contests,split,scale,rate,weights,args.max_pairs)
    snapshots=primary.pop('snapshots')
    write_csv(args.out/'test-rating-snapshots.csv',['cid','division','uid','rating_before','place'],snapshots)
    write_json(args.out/'mixed-evaluation.json',primary)
    print('Freezing selected relative weight for the other historical period.',flush=True)
    replication=frozen_replication(replication_people,replication_contests,primary,timestamp(args.replication_test_start),args.max_pairs)
    write_json(args.out/'frozen-replication.json',replication)
    decision=adoption_decision(primary,replication)
    write_json(args.out/'adoption-decision.json',decision)
    recommended_weight=decision['recommended_div3_weight']
    write_json(args.out/'mixed-contest-parameters.json',{'parameters':{'scale':scale,'learning_rate':rate,'newcomer_multiplier':1},
        'division_weights':{'div2':1,'div3':recommended_weight},'validation_selected_div3_weight':primary['selected_div3_weight'],
        'non_equal_weight_supported':decision['non_equal_weight_supported'],'publication_applied':False,
        'weight_application':'effective learning rate = base rate * division weight before corrections',
        'scope':'established-rated individual Div2/Div3; selected-history causal replay only'})
    summary={'main_data':dataset_summary(people,contests),'replication_data':dataset_summary(replication_people,replication_contests),
        'validation_selected_div3_weight':primary['selected_div3_weight'],'recommended_weights':{'div2':1,'div3':recommended_weight},
        'primary_selected_test':primary['test']['by_division'],'primary_equal_test':primary['equal_weight_test']['by_division'],
        'replication_selected_test':replication['test']['by_division'],'replication_equal_test':replication['equal_weight_test']['by_division'],
        'primary_comparison':primary['versus_equal_test'],'replication_comparison':replication['versus_equal_test'],'decision':decision}
    write_json(args.out/'summary.json',summary)
    write_review(args.out,summary,primary,replication)
    return summary


def write_review(out,summary,primary,replication):
    lines=['# Div.2 / Div.3 混合权重实验', '',
        f"验证选择 Div.3 权重 {primary['selected_div3_weight']:g}，Div.2 固定为1；经过预设采用门槛后，建议权重 Div.3={summary['recommended_weights']['div3']:g}。", '',
        '胜率尺度固定1000、基础学习率固定0.75，仅权重改变积分更新速度。有效学习率=0.75×权重，在取整和全场修正前应用。', '',
        '| 数据覆盖 | 主时段 | 复核时段 |','| --- | --- | --- |',
        f"| 比赛 | {summary['main_data']['contests_by_division']} | {summary['replication_data']['contests_by_division']} |",
        f"| 不同选手 | {summary['main_data']['unique_players']} | {summary['replication_data']['unique_players']} |",
        f"| 跨两种赛制选手 | {summary['main_data']['cross_division_players']} | {summary['replication_data']['cross_division_players']} |", '',
        '## 新增候选验证', '', '| Div.3 权重 | 平衡验证 Log Loss | Div.2 | Div.3 |','| --- | --- | --- | --- |']
    lines.extend(f"| {row['div3_weight']:g} | {row['validation']['balanced_division_log_loss']:.6f} | {row['validation']['by_division']['div2']['log_loss']:.6f} | {row['validation']['by_division']['div3']['log_loss']:.6f} |" for row in primary['candidates'])
    for label,report in (('主时段留出',primary),('固定权重复核',replication)):
        lines.extend(['',f'## {label}', '', '| 赛制 | 场次 | 选定权重 Log Loss | 等权 Log Loss | 不更新 Div.3 Log Loss |','| --- | --- | --- | --- | --- |'])
        for division in ('div2','div3'):
            selected=report['test']['by_division'][division]
            equal=report['equal_weight_test']['by_division'][division]
            no=report['no_div3_update_test']['by_division'][division]
            lines.append(f"| {division} | {selected['contest_count']} | {selected['log_loss']:.6f} | {equal['log_loss']:.6f} | {no['log_loss']:.6f} |")
        comparison=report['versus_equal_test']
        interval=comparison['balanced_improvement_95']
        lines.extend(['',f"相对等权平衡改善：{comparison['balanced_improvement']:.6f}，相邻比赛分块重采样95%区间 {interval[0]:.6f}–{interval[1]:.6f}。各赛制单独区间见JSON。", ''])
    lines.extend(['## 采用判断', '', '| 检查 | 通过 |','| --- | --- |'])
    lines.extend(f"| {name} | {'是' if value else '否'} |" for name,value in summary['decision']['checks'].items())
    lines.extend(['', '不等权只有在两个时段均稳定优于等权、每种赛制恶化不超过0.002、且优于不更新Div.3时才采用，否则保留等权。验证选定值和测试评估不会被替换。', '',
        '## 解释与适用范围', '',
        '同一账号在两种赛制之间连续更新积分，首次出现时用真实oldRating初始化，之后不再代入官方后续分数。每场采用相同固定随机配对，按每种赛制各占50%的验证目标选参数，避免Div.2场次多而主导选择。', '',
        'Div.3在官方API中为ICPC计分，只保留正式已评级选手。oldRating=0排除、练习/虚拟/打星及失效提交排除。首次参赛机制和未评级新人适配：未执行。', '',
        '既有Div.2数据曾参与v1评估；本实验新增的是Div.3数据和混合积分历史对比，不将已见Div.2成绩当作全新的独立精度证据。复核时段的权重完全固定，未重新选择。', '',
        '学校尺度迁移、题目模型混合重训、生产网站部署：未执行。原v1模型保留。', '',
        'experiment-plan.json保存预设范围、时间划分与哈希；mixed-evaluation.json保存候选和主测试；frozen-replication.json保存复核；mixed-contest-parameters.json为推荐的离线混合积分配置。', ''])
    (out/'review.md').write_text('\n'.join(lines),encoding='utf-8')


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--inputs',type=Path,nargs='+',required=True)
    parser.add_argument('--replication-inputs',type=Path,nargs='+',required=True)
    parser.add_argument('--base-model',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--period-start',required=True)
    parser.add_argument('--period-end',required=True)
    parser.add_argument('--validation-start',required=True)
    parser.add_argument('--test-start',required=True)
    parser.add_argument('--replication-start',required=True)
    parser.add_argument('--replication-end',required=True)
    parser.add_argument('--replication-test-start',required=True)
    parser.add_argument('--weights',nargs='+',type=float,default=[0.25,0.5,0.75,1,1.25,4/3])
    parser.add_argument('--max-pairs',type=int,default=5000)
    args=parser.parse_args()
    if args.max_pairs<1:parser.error('invalid pair count')
    try:print(json.dumps(run(args),ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:parser.exit(2,f'CF mixed weight training: {error}\n')
