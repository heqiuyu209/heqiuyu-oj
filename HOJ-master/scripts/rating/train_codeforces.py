"""Train and evaluate Codeforces difficulty and win-probability scales with observed pre-contest ratings."""
import argparse
import csv
import hashlib
import json
import math
import random
from bisect import bisect_right
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path

from codeforces_data import write_csv
from rating_model import digest, fit_difficulty, load_observations, metrics, probability, read_csv, timestamp, write_json


def user_bucket(uid: str) -> int:
    return int(hashlib.sha256(uid.encode()).hexdigest()[:12],16)%5


def fit_problems(items,scale):
    groups=defaultdict(list)
    for item in items:groups[item.pid].append(item)
    return {pid:fit_difficulty(rows,1400,scale,400,0,8000) for pid,rows in groups.items()}


def problem_scores(items,model,scale):
    return metrics((item.solved,probability(item.rating,model[item.pid]['estimate'],scale)) for item in items if item.pid in model)


def fit_problem_model(items,scales,progress=False):
    # Same user stays in one partition across every task; no outcome from held-out users enters a task estimate.
    train=[item for item in items if user_bucket(item.uid)<3]
    validation=[item for item in items if user_bucket(item.uid)==3]
    test=[item for item in items if user_bucket(item.uid)==4]
    if not train or not validation or not test:raise ValueError('need users in training, validation and test partitions')
    candidates=[]
    for scale in scales:
        model=fit_problems(train,scale)
        score=problem_scores(validation,model,scale)
        if score['count']==0:raise ValueError('no validation tasks seen in training')
        candidates.append({'scale':scale,'validation':score,'model':model})
        if progress:print(f"Difficulty scale {scale:g}: validation Log Loss {score['log_loss']:.6f}",flush=True)
    winner=min(candidates,key=lambda row:row['validation']['log_loss'])
    scale=winner['scale']
    model=winner['model']
    # Comparable task-wise empirical baseline, using only training labels.
    groups=defaultdict(list)
    for item in train:groups[item.pid].append(item)
    empirical={pid:(sum(row.solved for row in rows)+1)/(len(rows)+2) for pid,rows in groups.items()}
    evaluated_test=[item for item in test if item.pid in model]
    baseline=metrics((item.solved,empirical[item.pid]) for item in evaluated_test)
    score=problem_scores(test,model,scale)
    report={'model_type':'fixed-ability-1PL-MAP','selection_metric':'validation log_loss','selected_scale':scale,
        'split':'SHA256 user buckets 0/1/2 train; 3 validation; 4 test. Same task may appear across partitions, users do not.',
        'train_observations':len(train),'validation_observations':len(validation),'test_observations':len(test),
        'test_evaluated':len(evaluated_test),'test_cold_start_tasks':len(test)-len(evaluated_test),
        'validation':winner['validation'],'test':score,'task_empirical_baseline_test':baseline,
        'improves_over_task_only_baseline':score['log_loss']<baseline['log_loss'],
        'candidates':[{'scale':candidate['scale'],'validation':candidate['validation']} for candidate in candidates],
        'test_models':model,
        'interpretation':'Predicting established-rated users on attempted tasks from these contests, not unseen future tasks. Difficulty conditional on attempting, division and duration.'}
    return report


def sample_pair_scores(people,scale,max_pairs=5000):
    by_contest=defaultdict(list)
    for row in people:by_contest[row['cid']].append(row)
    all_pairs=[]
    per_contest=[]
    for cid,rows in sorted(by_contest.items()):
        rows=sorted(rows,key=lambda row:row['uid'])
        n=len(rows)
        total=n*(n-1)//2
        if total==0:continue
        prefix=[i*(2*n-i-1)//2 for i in range(n)]
        rng=random.Random(int(hashlib.sha256(cid.encode()).hexdigest()[:12],16))
        indices=range(total) if total<=max_pairs else sorted(rng.sample(range(total),max_pairs))
        pairs=[]
        for index in indices:
            i=bisect_right(prefix,index)-1
            j=i+1+index-prefix[i]
            left,right=rows[i],rows[j]
            actual=1.0 if left['official_rank']<right['official_rank'] else 0.0 if left['official_rank']>right['official_rank'] else 0.5
            pairs.append((actual,probability(left['old_rating'],right['old_rating'],scale)))
        local=metrics(pairs)
        baseline=metrics((actual,0.5) for actual,_ in pairs)
        per_contest.append({'cid':cid,'participants':n,**local,'equal_ability_baseline':baseline})
        all_pairs.extend(pairs)
    combined=metrics(all_pairs)
    combined.update(contest_count=len(per_contest),per_contest=per_contest,
        mean_contest_log_loss=sum(row['log_loss'] for row in per_contest)/len(per_contest) if per_contest else None)
    return combined


def chronological_contest_split(people,test_count=1,validation_count=None):
    grouped=defaultdict(list)
    for row in people:grouped[row['cid']].append(row)
    ordered=sorted(grouped,key=lambda cid:(timestamp(grouped[cid][0]['started_at']),cid))
    if len(ordered)<3:raise ValueError('need at least three contests for chronological validation and test')
    if type(test_count) is not int or test_count<1:raise ValueError('test contest count must be a positive integer')
    if validation_count is None:
        validation_count=len(ordered)-max(1,len(ordered)//2)-test_count
    if type(validation_count) is not int or validation_count<1:raise ValueError('validation contest count must be a positive integer')
    if test_count+validation_count>=len(ordered):raise ValueError('need earlier reference, validation and test contests')
    for cid,rows in grouped.items():
        intervals={(timestamp(row['started_at']),timestamp(row['ended_at'])) for row in rows}
        if len(intervals)!=1:raise ValueError('conflicting contest intervals')
        start,end=next(iter(intervals))
        if end<=start:raise ValueError('invalid contest interval')
    for earlier,later in zip(ordered,ordered[1:]):
        if timestamp(grouped[earlier][0]['ended_at'])>timestamp(grouped[later][0]['started_at']):
            raise ValueError('overlapping contests need an explicit temporal evaluation design')
    training=ordered[:len(ordered)-validation_count-test_count]
    validation=ordered[len(training):-test_count]
    test=ordered[-test_count:]
    return training,validation,test


def fit_contest_scale(people,scales,max_pairs,test_count=1,validation_count=None):
    grouped=defaultdict(list)
    for row in people:grouped[row['cid']].append(row)
    training,validation,test=chronological_contest_split(people,test_count,validation_count)
    # Old rating supplied by CF includes earlier full history; no synthetic warm-up required.
    validate_rows=[row for cid in validation for row in grouped[cid]]
    test_rows=[row for cid in test for row in grouped[cid]]
    candidates=[{'scale':scale,'validation':sample_pair_scores(validate_rows,scale,max_pairs)} for scale in scales]
    winner=min(candidates,key=lambda row:row['validation']['mean_contest_log_loss'])
    test_score=sample_pair_scores(test_rows,winner['scale'],max_pairs)
    default_test=sample_pair_scores(test_rows,400,max_pairs)
    return {'algorithm':'pairwise-rating-probability-calibration','calibrated_parameter':'win-probability scale only',
        'source':'published contest.ratingChanges.oldRating and rank; no post-contest newRating used in prediction',
        'train_contests':training,'validation_contests':validation,'test_contests':test,
        'reference_contests_role':'earlier history only; scale selection uses validation contests, published oldRating supplies abilities',
        'selected_scale':winner['scale'],'validation':winner['validation'],'test':test_score,
        'default_scale_400_test':default_test,'candidates':candidates,
        'improves_over_default_test':test_score['mean_contest_log_loss']<default_test['mean_contest_log_loss'],
        'selection_used_test':False,'scoreboard_pair_sampling':f'deterministic random up to {max_pairs} pairs per contest; same pairs for all scales',
        'elo_update_parameters_trained':False,
        'note':'Calibrates pre-contest win probabilities, not rating delta or a reproduction of current CF official rating changes. Contest samples and pair outcomes are dependent.'}


def write_review(out,metadata,problem,contest,summary):
    def value(number):
        return f'{number:.5f}'
    rows=['# Codeforces 继续训练结果', '',
        f"完成 {summary['contests']} 场历史比赛的题目难度拟合与比赛成对胜率校准。学校 OJ 数据未混入。", '',
        '| 数据覆盖 | 数量 |','| --- | --- |',
        f"| 原始提交 | {sum(row['raw_submissions'] for row in metadata['contests'])} |",
        f"| 有真实赛前 Rating 的不同选手 | {summary['unique_established_players']} |",
        f"| 已知赛前 Rating 的参赛记录 | {metadata['total_player_contest_rows']} |",
        f"| 独立用户题目作答 | {summary['observations']} |",
        f"| 有样本题目 | {summary['tasks']} |", '',
        '## 题目模型', '',
        f"训练 {problem['train_observations']} 条、验证 {problem['validation_observations']} 条、测试 {problem['test_observations']} 条。同一账号固定在一个分区，测试用户标签不参与训练或尺度选择。", '',
        '| 测试指标（越低越好） | 每题训练通过率基线 | IRT 模型 |','| --- | --- | --- |',
        f"| Log Loss | {value(problem['task_empirical_baseline_test']['log_loss'])} | {value(problem['test']['log_loss'])} |",
        f"| Brier | {value(problem['task_empirical_baseline_test']['brier'])} | {value(problem['test']['brier'])} |", '',
        f"验证选定尺度 {problem['selected_scale']:g}。这是已见题目对其他已建立评级选手的通过概率预测，不是未见题面的 Rating 预测，也未与官方题目分值做误差比较。", '',
        '| 题目候选尺度 | 验证 Log Loss |','| --- | --- |']
    rows.extend(f"| {row['scale']:g} | {value(row['validation']['log_loss'])} |" for row in problem['candidates'])
    rows.extend(['', f"全量模型中 {summary['problem_status_counts'].get('BOUND_LIMITED',0)} 题触及估计边界，标为 BOUND_LIMITED，不进入发布候选。其余状态与区间见 problem-ratings.csv。难度以已尝试、正式时限内完整 AC 为定义；未提交不算失败。", '',
        '## 比赛成对胜率', '',
        f"按真实开赛时间划分：早期参考 {', '.join(contest['train_contests'])}；验证 {', '.join(contest['validation_contests'])}；测试 {', '.join(contest['test_contests'])}。", '',
        '赛前能力由官方 oldRating 提供，早期参考场次无需重新拟合能力。只在验证场次选择尺度，按比赛平均 Log Loss 选择，所有候选使用同一组固定随机配对。', '',
        '| 测试比赛 | 配对数 | 默认尺度 400 Log Loss | 选定模型 Log Loss | 默认 Brier | 模型 Brier |',
        '| --- | --- | --- | --- | --- | --- |'])
    defaults={row['cid']:row for row in contest['default_scale_400_test']['per_contest']}
    for row in contest['test']['per_contest']:
        base=defaults[row['cid']]
        rows.append(f"| [{row['cid']}](https://codeforces.com/contest/{row['cid']}) | {row['count']} | {value(base['log_loss'])} | {value(row['log_loss'])} | {value(base['brier'])} | {value(row['brier'])} |")
    rows.extend(['',f"验证选定尺度 {contest['selected_scale']:g}；测试各场平均 Log Loss：默认 {value(contest['default_scale_400_test']['mean_contest_log_loss'])}，模型 {value(contest['test']['mean_contest_log_loss'])}。", '',
        '| 比赛候选尺度 | 验证场均 Log Loss |','| --- | --- |'])
    rows.extend(f"| {row['scale']:g} | {value(row['validation']['mean_contest_log_loss'])} |" for row in contest['candidates'])
    rows.extend(['', '比赛实验只训练 Rating 差到成对名次概率的尺度。Elo 积分增减、新人系数训练和网站部署：未执行。配对共享选手，同一选手跨场出现，不能把配对数当作独立样本数量。', '',
        '## 比赛与数据来源', '',
        '| 比赛 | 开赛时间（UTC） | 已知 Rating 人数 | 独立作答 |','| --- | --- | --- | --- |'])
    rows.extend(f"| [{row['contest_id']} · {row['name']}](https://codeforces.com/contest/{row['contest_id']}) | {row['start']} | {row['participants_with_known_old_rating']} | {row['attempted_trials']} |" for row in metadata['contests'])
    rows.extend(['', '仅使用正赛单人 CONTESTANT、有效最终判题，OK 必须来自 TESTS。oldRating=0 排除；练习、虚拟、团队、仅编译失败、失效提交排除。排名采用官方 ratingChanges.rank。原始响应、排除统计与 SHA256 保存在数据目录的 export-metadata.json。', '',
        'experiment-plan.json 在拟合及测试前保存参数范围和划分；run-provenance.json 保存本次输入与训练代码哈希。problem-evaluation.json 是用户留出评估；problem-model.json 是评估结束后的全量拟合模型，不用全量拟合报告测试成绩。', '',
        '本轮新增历史场次与第一批测试覆盖不同，不直接比较两批分数来宣称精度提升。新增证据以本轮相同测试数据上的模型与基线比较为准。', ''])
    (out/'review.md').write_text('\n'.join(rows),encoding='utf-8')


def run(args):
    metadata=json.loads((args.data/'export-metadata.json').read_text(encoding='utf-8'))
    if metadata.get('data_origin')!='codeforces-public-api' or metadata.get('rating_assumed') is not False:
        raise ValueError('need Codeforces data with actual published oldRating; school and assumed data are not mixed')
    items,counts=load_observations(args.data/'events.csv','contest')
    # Preserve actual CF-rated values. The 0 cases were excluded rather than substituted.
    if any(item.rating<=0 for item in items):raise ValueError('first-rated unknown abilities must be excluded')
    raw=read_csv(args.data/'rated-contestants.csv',{'cid','uid','official_rank','old_rating','new_rating','started_at','ended_at'})
    people=[{**row,'official_rank':int(row['official_rank']),'old_rating':int(row['old_rating'])} for row in raw]
    args.out.mkdir(parents=True,exist_ok=True)
    test_count=getattr(args,'test_contests',1)
    validation_count=getattr(args,'validation_contests',None)
    training,validation,test=chronological_contest_split(people,test_count,validation_count)
    write_json(args.out/'experiment-plan.json',{'created_at':datetime.now(timezone.utc).isoformat(),
        'scales':args.scales,'max_pairs':args.max_pairs,'reference_contests':training,'validation_contests':validation,'test_contests':test,
        'problem_split':'SHA256 user buckets 0/1/2 train; 3 validation; 4 test',
        'selection':'validation only; problem log_loss and mean contest log_loss',
        'export_metadata_sha256':digest(args.data/'export-metadata.json')})
    write_json(args.out/'run-provenance.json',{
        'inputs':{name:digest(args.data/name) for name in ('events.csv','rated-contestants.csv','problems.json','export-metadata.json')},
        'code':{name:digest(Path(__file__).parent/name) for name in ('train_codeforces.py','codeforces_data.py','rating_model.py')},
        'data_origin':'codeforces-public-api','rating_assumed':False,'school_data_included':False})
    print(f'Fitting difficulty: {len(items)} trials, {len({item.pid for item in items})} tasks',flush=True)
    problem_report=fit_problem_model(items,args.scales,progress=True)
    write_json(args.out/'problem-evaluation.json',problem_report)
    print('Difficulty user-holdout test complete. Fitting all observations with validation-selected scale.',flush=True)
    full_model=fit_problems(items,problem_report['selected_scale'])
    catalog=json.loads((args.data/'problems.json').read_text(encoding='utf-8'))
    rows=[]
    for pid,model in sorted(full_model.items()):
        task=catalog[pid]
        rows.append({'pid':pid,'title':task['title'],'rating':model['rating'],'attempts':model['attempts'],
            'solved':model['solved'],'lower_95':round(model['lower_95']),'upper_95':round(model['upper_95']),
            'reference_rating':task.get('reference_rating'),'status':model['status'],'at_bound':model['at_bound']})
    write_csv(args.out/'problem-ratings.csv',list(rows[0]),rows)
    write_json(args.out/'problem-model.json',{'schema_version':1,'model_type':'fixed-ability-1PL-MAP','context':'contest',
        'data_origin':'codeforces-public-api','parameters':{'scale':problem_report['selected_scale'],'prior_rating':1400,'prior_sd':400},
        'problems':full_model,'catalog':catalog,'publication_applied':False,
        'coverage':'regular CF-scoring Div.2, attempted tasks with positive observed oldRating',
        'interval_note':'local posterior approximation conditional on published ability; no platform difficulty equivalence guaranteed'})
    print('Calibrating win-probability scale on chronological contests.',flush=True)
    contest_report=fit_contest_scale(people,args.scales,args.max_pairs,test_count,validation_count)
    write_json(args.out/'contest-probability-calibration.json',contest_report)
    summary={'source':'Codeforces official API','contests':len(metadata['contests']),'observations':len(items),
        'tasks':len(full_model),'unique_established_players':metadata['unique_players'],'old_rating_assumed':False,
        'school_data_included':False,'problem_selected_scale':problem_report['selected_scale'],
        'problem_test':{key:problem_report['test'][key] for key in ('count','log_loss','brier')},
        'problem_task_only_baseline':{key:problem_report['task_empirical_baseline_test'][key] for key in ('count','log_loss','brier')},
        'contest_selected_scale':contest_report['selected_scale'],'contest_test_contests':contest_report['test_contests'],
        'contest_test_log_loss':contest_report['test']['mean_contest_log_loss'],
        'contest_default_test_log_loss':contest_report['default_scale_400_test']['mean_contest_log_loss'],
        'problem_improves_over_baseline':problem_report['improves_over_task_only_baseline'],
        'contest_improves_over_baseline':contest_report['improves_over_default_test'],
        'problem_status_counts':{status:sum(model['status']==status for model in full_model.values()) for status in ('SUPPORTED','PROVISIONAL','BOUND_LIMITED')},
        'update_formula_changed':False,'publication_applied':False,'data_summary':counts}
    write_json(args.out/'summary.json',summary)
    write_review(args.out,metadata,problem_report,contest_report,summary)
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--scales',type=float,nargs='+',default=[300,400,500,600,800])
    parser.add_argument('--max-pairs',type=int,default=5000)
    parser.add_argument('--test-contests',type=int,default=1,help='latest contests held out from parameter selection')
    parser.add_argument('--validation-contests',type=int,help='contests immediately before test; default leaves earlier half as reference')
    args=parser.parse_args()
    try:
        if args.max_pairs<1 or any(not math.isfinite(scale) or scale<=0 for scale in args.scales):raise ValueError('invalid scale or pair budget')
        print(json.dumps(run(args),ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:
        parser.exit(2,f'CF training: {error}\n')
