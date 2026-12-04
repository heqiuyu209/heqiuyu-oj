"""Chronological CF task-rating calibration and causal multiplayer Elo training.

Requires numpy. Reference task ratings are used only in the training and
validation partitions; task response features require a completed contest.
"""
import argparse
import json
import math
from collections import Counter, defaultdict
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from codeforces_data import write_csv
from rating_model import digest, fit_difficulty, load_observations, metrics, probability, read_csv, timestamp, write_json
from train_codeforces import chronological_contest_split, sample_pair_scores


def seed_table(ratings,scale):
    ratings=np.asarray(ratings,dtype=int)
    minimum=min(0,int(ratings.min()))
    maximum=max(8000,int(ratings.max()))
    counts=np.bincount(ratings-minimum,minlength=maximum-minimum+1)
    length=len(counts)
    offsets=np.arange(-(length-1),length,dtype=float)
    exponent=np.clip(math.log(10)*offsets/scale,-700,700)
    kernel=1/(1+np.exp(exponent))
    size=1<<(len(counts)+len(kernel)-2).bit_length()
    convolution=np.fft.irfft(np.fft.rfft(counts,size)*np.fft.rfft(kernel,size),size)
    return 1+convolution[length-1:length-1+length],minimum


def fast_contest_delta(rows,scale=400,rate=0.5):
    """Histogram convolution computes exactly the seed used by existing Elo.

    No newcomer factor: lifetime contest counts are not in this snapshot.
    Rows require canonical average occupied places for this rated population.
    """
    if len(rows)<2:return {}
    ratings=np.asarray([row['rating'] for row in rows],dtype=int)
    places=np.asarray([row['place'] for row in rows],dtype=float)
    if len({row['uid'] for row in rows})!=len(rows) or np.any(places<1) or np.any(places>len(rows)):
        raise ValueError('invalid Elo population')
    table,minimum=seed_table(ratings,scale)
    target=np.sqrt(places*(table[ratings-minimum]-0.5))
    low=np.zeros(len(rows),dtype=int)
    high=np.full(len(rows),8000,dtype=int)
    for _ in range(13):
        active=high-low>1
        mid=(low+high)//2
        self_probability=1/(1+np.exp(np.clip(math.log(10)*(mid-ratings)/scale,-700,700)))
        above=table[mid-minimum]-self_probability<target
        high=np.where(active & above,mid,high)
        low=np.where(active & ~above,mid,low)
    changes=np.trunc((low-ratings)*rate).astype(int)
    changes+=int(-int(changes.sum())/len(rows))-1
    strongest=sorted(range(len(rows)),key=lambda i:(-int(ratings[i]),rows[i]['uid']))
    count=min(len(rows),math.floor(4*math.sqrt(len(rows))+0.5))
    correction=min(0,max(-10,int(-int(changes[strongest[:count]].sum())/count)))
    return {row['uid']:int(value)+correction for row,value in zip(rows,changes)}


def canonical_places(rows):
    ordered=sorted(rows,key=lambda row:(row['official_rank'],row['uid']))
    groups=defaultdict(list)
    for row in ordered:groups[row['official_rank']].append(row)
    result=[]
    offset=0
    for tied in groups.values():
        place=(offset+1+offset+len(tied))/2
        result.extend({**row,'place':place} for row in tied)
        offset+=len(tied)
    return result


def causal_replay(people,scale,rate,evaluated_ids,max_pairs=5000):
    grouped=defaultdict(list)
    for row in people:grouped[row['cid']].append(row)
    ordered=sorted(grouped,key=lambda cid:(timestamp(grouped[cid][0]['started_at']),cid))
    ratings={}
    scores=[]
    snapshots=[]
    for cid in ordered:
        rows=canonical_places(grouped[cid])
        for row in rows:
            # External anchor is read once, at the user's first observed start.
            # Later oldRating is intentionally not substituted into a replay.
            if row['uid'] not in ratings:ratings[row['uid']]=row['old_rating']
        players=[{**row,'rating':ratings[row['uid']]} for row in rows]
        if cid in evaluated_ids:
            predictions=[{**row,'old_rating':row['rating']} for row in players]
            score=sample_pair_scores(predictions,scale,max_pairs)
            scores.append(score['per_contest'][0])
            snapshots.extend({'cid':cid,'uid':row['uid'],'rating_before':row['rating'],'place':row['place']} for row in players)
        if rate:
            delta=fast_contest_delta(players,scale,rate)
            for uid,value in delta.items():ratings[uid]+=value
    if not scores:raise ValueError('no replay evaluation contests')
    calibration_error=float(np.mean([sum(bin['count']*abs(bin['predicted']-bin['observed']) for bin in row['calibration'])/row['count'] for row in scores]))
    return {'contest_count':len(scores),'count':sum(row['count'] for row in scores),
        'mean_contest_log_loss':float(np.mean([row['log_loss'] for row in scores])),
        'mean_contest_brier':float(np.mean([row['brier'] for row in scores])),
        'mean_contest_calibration_error':calibration_error,
        'per_contest':scores,'snapshots':snapshots,
        'initialization':'first observed positive official oldRating at start; no subsequent official rating substituted',
        'history_scope':'only selected Div.2 contests; other official rating events omitted',
        'newcomer_multiplier':1,'newcomer_counts_trained':False}


def cluster_interval(values,seed=817,repeats=4000,block_length=2):
    values=np.asarray(values,dtype=float)
    rng=np.random.default_rng(seed)
    # Resample adjacent contest blocks, not dependent player pairs.
    starts=rng.integers(0,len(values),(repeats,math.ceil(len(values)/block_length)))
    indices=(starts[:,:,None]+np.arange(block_length))%len(values)
    samples=values[indices.reshape(repeats,-1)[:,:len(values)]].mean(axis=1)
    return [float(np.quantile(samples,0.025)),float(np.quantile(samples,0.975))]


def contest_training(people,training,validation,test,scales,rates,max_pairs):
    development=[row for row in people if row['cid'] not in test]
    candidates=[]
    for scale in scales:
        for rate in rates:
            report=causal_replay(development,scale,rate,set(validation),max_pairs)
            report.pop('snapshots')
            candidates.append({'scale':scale,'learning_rate':rate,'validation':report})
            print(f"Elo scale={scale:g} rate={rate:g}: validation {report['mean_contest_log_loss']:.6f}",flush=True)
    winner=min(candidates,key=lambda row:row['validation']['mean_contest_log_loss'])
    selected=causal_replay(people,winner['scale'],winner['learning_rate'],set(test),max_pairs)
    baseline=causal_replay(people,400,0.5,set(test),max_pairs)
    static=causal_replay(people,winner['scale'],0,set(test),max_pairs)
    published=sample_pair_scores([row for row in people if row['cid'] in test],400,max_pairs)
    baseline_byid={row['cid']:row for row in baseline['per_contest']}
    static_byid={row['cid']:row for row in static['per_contest']}
    improvements=[baseline_byid[row['cid']]['log_loss']-row['log_loss'] for row in selected['per_contest']]
    update_gains=[static_byid[row['cid']]['log_loss']-row['log_loss'] for row in selected['per_contest']]
    snapshots=selected.pop('snapshots')
    baseline.pop('snapshots');static.pop('snapshots')
    return {'algorithm':'CF-style-multiplayer-Elo','train_contests':training,'validation_contests':validation,'test_contests':test,
        'selected_scale':winner['scale'],'selected_learning_rate':winner['learning_rate'],'candidates':candidates,
        'test':selected,'default_400_rate_0_5_test':baseline,'same_scale_no_update_test':static,
        'published_old_rating_400_test':published,
        'test_loss_improvement_95':cluster_interval(improvements),
        'test_update_gain_95':cluster_interval(update_gains),
        'improved_test_contests':sum(value>0 for value in improvements),
        'selection_used_test':False,'snapshots':snapshots}


def unconstrained_difficulty(rows,scale=800):
    # Group by integer published ability; binomial gradient preserves every trial.
    by_rating=defaultdict(lambda:[0,0])
    for row in rows:
        by_rating[int(row.rating)][0]+=1
        by_rating[int(row.rating)][1]+=row.solved
    abilities=np.array(sorted(by_rating),dtype=float)
    counts=np.array([by_rating[r][0] for r in abilities])
    successes=sum(row.solved for row in rows)
    slope=math.log(10)/scale
    lo,hi=-4000.,8000.
    for _ in range(55):
        mid=(lo+hi)/2
        p=1/(1+np.exp(np.clip(slope*(mid-abilities),-700,700)))
        gradient=(mid-1400)/400**2+slope*(successes-float(counts@p))
        if gradient>0:hi=mid
        else:lo=mid
    difficulty=(lo+hi)/2
    p=1/(1+np.exp(np.clip(slope*(difficulty-abilities),-700,700)))
    sd=math.sqrt(1/(1/400**2+slope**2*float(counts@(p*(1-p)))))
    return difficulty,sd


def task_features(items,catalog,people=None):
    groups=defaultdict(list)
    for item in items:groups[item.pid].append(item)
    populations=defaultdict(list)
    for row in people or []:populations[row['cid']].append(row)
    result=[]
    for pid,rows in sorted(groups.items()):
        task=catalog[pid]
        difficulty,sd=unconstrained_difficulty(rows)
        ratings=np.array([row.rating for row in rows])
        index=task['index']
        index_number=ord(index[0])-ord('A')+1
        solved=sum(row.solved for row in rows)
        features={'difficulty':difficulty/1000,'index':float(index_number),
                'log_attempts':math.log1p(len(rows)),'ability_mean':float(ratings.mean())/1000,
                'ability_sd':float(ratings.std())/1000,'log_uncertainty':math.log1p(sd),
                'duration_hours':(rows[0].ended_at-rows[0].started_at).total_seconds()/3600}
        cohort=populations[str(task['contest_id'])]
        if cohort:
            solved_users={row.uid for row in rows if row.solved}
            # Different feature/target from attempt-conditioned AC: whether each
            # rated entrant had a eligible full AC by the deadline. No attempt
            # means no observed AC, not a claimed inability or failed attempt.
            cohort_rows=[replace(rows[0],uid=row['uid'],rating=row['old_rating'],solved=int(row['uid'] in solved_users)) for row in cohort]
            cohort_difficulty,_=unconstrained_difficulty(cohort_rows)
            features.update(cohort_difficulty=cohort_difficulty/1000,
                cohort_solve_fraction=solved/len(cohort),attempt_fraction=len(rows)/len(cohort))
        result.append({'pid':pid,'cid':str(task['contest_id']),'index':index,'title':task['title'],
            'reference_rating':task.get('reference_rating'),'difficulty':difficulty,'standard_error':sd,
            'attempts':len(rows),'solved':solved,'tags':task.get('tags',[]),
            'features':features})
    return result


def ridge_fit(rows,features,penalty):
    x=np.array([[row['features'].get(name,float(name[4:] in row['tags']) if name.startswith('tag:') else 0) for name in features] for row in rows])
    y=np.array([row['reference_rating'] for row in rows],dtype=float)
    mean=x.mean(axis=0);sd=x.std(axis=0);sd=np.where(sd>1e-8,sd,1)
    z=(x-mean)/sd
    intercept=float(y.mean())
    coefficients=np.linalg.solve(z.T@z+penalty*np.eye(len(features)),z.T@(y-intercept))
    return {'features':features,'mean':mean.tolist(),'sd':sd.tolist(),'coefficients':coefficients.tolist(),
        'intercept':intercept,'penalty':penalty,'minimum_rating':800,'maximum_rating':4000}


def task_predict(row,model):
    x=np.array([row['features'].get(name,float(name[4:] in row['tags']) if name.startswith('tag:') else 0) for name in model['features']])
    value=model['intercept']+float(((x-np.array(model['mean']))/np.array(model['sd']))@np.array(model['coefficients']))
    return max(800,min(4000,int(math.floor((value+50)/100))*100))


def task_metrics(rows,predictions):
    errors=[abs(row['reference_rating']-p) for row,p in zip(rows,predictions)]
    return {'count':len(rows),'mae':float(np.mean(errors)),
        'rmse':float(np.sqrt(np.mean(np.square(errors)))),'within_200':sum(e<=200 for e in errors)/len(errors),
        'within_300':sum(e<=300 for e in errors)/len(errors)}


def task_calibration(rows,training,validation,test,penalties):
    labeled=[row for row in rows if isinstance(row['reference_rating'],(int,float))]
    train=[row for row in labeled if row['cid'] in training]
    valid=[row for row in labeled if row['cid'] in validation]
    held=[row for row in labeled if row['cid'] in test]
    if min(len(train),len(valid),len(held))<10:raise ValueError('insufficient official task labels for chronological calibration')
    tag_counts=Counter(tag for row in train for tag in set(row['tags']))
    tags=sorted('tag:'+tag for tag,count in tag_counts.items() if count>=4)
    basic=['difficulty']
    rich=['difficulty','index','log_attempts','ability_mean','ability_sd','log_uncertainty','duration_hours']
    feature_sets=[basic,rich,rich+tags]
    if all('cohort_difficulty' in row['features'] for row in train):
        cohort_features=rich+['cohort_difficulty','cohort_solve_fraction','attempt_fraction']
        feature_sets.extend([['cohort_difficulty'],cohort_features,cohort_features+tags])
    candidates=[]
    for features in feature_sets:
        for penalty in penalties:
            model=ridge_fit(train,features,penalty)
            score=task_metrics(valid,[task_predict(row,model) for row in valid])
            candidates.append({'model':model,'validation':score})
    winner=min(candidates,key=lambda row:row['validation']['mae'])
    # Frozen model fitted on train only; validation labels select the candidate.
    model=winner['model']
    predictions=[task_predict(row,model) for row in held]
    by_index=defaultdict(list)
    for row in train:by_index[row['index'][0]].append(row['reference_rating'])
    median=float(np.median([row['reference_rating'] for row in train]))
    index_predictions=[float(np.median(by_index[row['index'][0]])) if row['index'][0] in by_index else median for row in held]
    affine=min([row for row in candidates if row['model']['features']==basic],key=lambda row:row['validation']['mae'])['model']
    test_metrics=task_metrics(held,predictions)
    groups=defaultdict(list)
    for row,prediction in zip(held,predictions):groups[row['cid']].append(abs(row['reference_rating']-prediction))
    # Equal contest weighting for uncertainty; point MAE above is task weighted.
    interval=cluster_interval([float(np.mean(groups[cid])) for cid in test if cid in groups])
    return {'model_type':'ridge-official-task-rating-calibration','feature_availability':'completed contest attempt outcomes and official problem metadata; no task text embedding',
        'train_tasks':len(train),'validation_tasks':len(valid),'test_tasks':len(held),'labeled_tasks':len(labeled),
        'test':test_metrics,'index_median_test':task_metrics(held,index_predictions),
        'difficulty_affine_test':task_metrics(held,[task_predict(row,affine) for row in held]),
        'index_baseline_model':{'by_index':{key:float(np.median(values)) for key,values in by_index.items()},'fallback':median},
        'contest_mean_mae_95':interval,'model':model,
        'candidates':[{'features':r['model']['features'],'penalty':r['model']['penalty'],'validation':r['validation']} for r in candidates],
        'selection_used_test':False,'official_test_labels_used_for_features':False,
        'predictions':[{'pid':row['pid'],'cid':row['cid'],'estimate':p,'reference_rating':row['reference_rating'],'absolute_error':abs(p-row['reference_rating'])} for row,p in zip(held,predictions)]}


def readiness(problem,contest):
    loss=contest['test']['mean_contest_log_loss']
    baseline=contest['default_400_rate_0_5_test']['mean_contest_log_loss']
    checks={'task_test_count_at_least_40':problem['test_tasks']>=40,
        'task_mae_at_most_200':problem['test']['mae']<=200,
        'task_within_300_at_least_80_percent':problem['test']['within_300']>=0.8,
        'task_contest_mae_upper_95_at_most_250':problem['contest_mean_mae_95'][1]<=250,
        'task_beats_index_baseline_by_20_percent':problem['test']['mae']<=0.8*problem['index_median_test']['mae'],
        'contest_at_least_8_test_contests':contest['test']['contest_count']>=8,
        'contest_log_loss_improves_by_2_percent':loss<=0.98*baseline,
        'contest_improvement_lower_95_positive':contest['test_loss_improvement_95'][0]>0,
        'contest_update_gain_lower_95_positive':contest['test_update_gain_95'][0]>0,
        'contest_selected_nonzero_update':contest['selected_learning_rate']>0,
        'contest_calibration_error_at_most_0_05':contest['test']['mean_contest_calibration_error']<=0.05,
        'contest_improves_at_least_6_of_8':contest['improved_test_contests']>=math.ceil(0.75*contest['test']['contest_count'])}
    return {'checks':checks,'offline_criteria_met':all(checks.values()),
        'scope':'rated individual CF Div.2 after-contest difficulty and within-dataset rating replay',
        'school_transfer_validated':False,'deployment_applied':False,
        'next_action':'frozen independent replication if all checks pass; otherwise further development on validation data and a new untouched test batch'}


def write_review(out,metadata,summary,task,contest):
    lines=['# Rating 精确化训练', '',
        f"本批 {summary['contests']} 场已评级 Div.2，{summary['players']:,} 名选手，{summary['attempts']:,} 条独立作答，{summary['tasks']} 道题。学校数据未混入。", '',
        f"本批离线门槛：{'全部通过' if summary['ready']['offline_criteria_met'] else '尚未全部通过'}。这是当前 CF Div.2 适用范围内的评估结论。", '',
        '## 题目难度校准', '',
        f"训练 {task['train_tasks']} 题、验证 {task['validation_tasks']} 题、测试 {task['test_tasks']} 题；按比赛时间整体划分，测试比赛的官方题目分值不进入训练或模型选择。", '',
        '| 测试指标 | 训练题目序号中位分基线 | 选定模型 |','| --- | --- | --- |',
        f"| 平均绝对误差（分） | {task['index_median_test']['mae']:.2f} | {task['test']['mae']:.2f} |",
        f"| 均方根误差（分） | {task['index_median_test']['rmse']:.2f} | {task['test']['rmse']:.2f} |",
        f"| 误差在 200 分内 | {task['index_median_test']['within_200']:.1%} | {task['test']['within_200']:.1%} |",
        f"| 误差在 300 分内 | {task['index_median_test']['within_300']:.1%} | {task['test']['within_300']:.1%} |", '',
        f"各比赛平均 MAE 的分块重采样 95% 区间：{task['contest_mean_mae_95'][0]:.2f}–{task['contest_mean_mae_95'][1]:.2f} 分。", '',
        '模型先从完整比赛结果提取尝试条件难度、全体已评级选手在截止前是否完整 AC 的群体特征、题目位置、时限与选手能力分布，再用训练比赛的官方难度分拟合带正则化的回归。未提交在群体特征中表示“未观察到截止前 AC”，不声称是一次失败的作答。', '',
        '输出以 100 分取整，当前范围 800–4000。特征需要比赛结束后的提交和排名；新题只有题面、没有作答时的文本难度预测：未执行。官方参考分仅在模型校准的训练/验证阶段使用，未在测试特征里使用。', '',
        '## 完整比赛积分更新回测', '',
        f"验证选定 scale={contest['selected_scale']:g}、learning_rate={contest['selected_learning_rate']:g}；新人系数固定为 1，历史总参赛次数不在本快照中，未训练新人机制。", '',
        '| 测试指标 | 默认 scale=400, rate=0.5 | 选定模型 | 同尺度不更新积分 |','| --- | --- | --- | --- |',
        f"| 场均 Log Loss | {contest['default_400_rate_0_5_test']['mean_contest_log_loss']:.6f} | {contest['test']['mean_contest_log_loss']:.6f} | {contest['same_scale_no_update_test']['mean_contest_log_loss']:.6f} |",
        f"| 场均 Brier | {contest['default_400_rate_0_5_test']['mean_contest_brier']:.6f} | {contest['test']['mean_contest_brier']:.6f} | {contest['same_scale_no_update_test']['mean_contest_brier']:.6f} |", '',
        f"平均分桶概率校准误差：{contest['test']['mean_contest_calibration_error']:.4f}。优于默认参数的比赛：{contest['improved_test_contests']}/{contest['test']['contest_count']}。", '',
        f"默认减模型的 Log Loss 改善 95% 区间：{contest['test_loss_improvement_95'][0]:.6f}–{contest['test_loss_improvement_95'][1]:.6f}；同尺度静态模型减更新模型的改善区间：{contest['test_update_gain_95'][0]:.6f}–{contest['test_update_gain_95'][1]:.6f}。", '',
        '| 测试比赛 | 默认 Log Loss | 模型 Log Loss |','| --- | --- | --- |']
    baseline={row['cid']:row for row in contest['default_400_rate_0_5_test']['per_contest']}
    for row in contest['test']['per_contest']:
        lines.append(f"| [{row['cid']}](https://codeforces.com/contest/{row['cid']}) | {baseline[row['cid']]['log_loss']:.6f} | {row['log_loss']:.6f} |")
    lines.extend(['', '每位选手首次出现在本批时，用其当场真实 oldRating 初始化；之后只用本批前序已结束比赛更新积分，不将后续官方分数代入。该数据集只含所选 Div.2，未恢复其他赛制的完整官方历史；这是局部历史上的因果回测，不是复刻 CF 官方积分。', '',
        '比赛测试每场固定抽样最多 5,000 个配对，所有模型使用相同配对。区间采用相邻两场为块的重采样，场次数仍有限，需独立时段复核。', '',
        '## 预设停训检查', '', '| 检查 | 通过 |','| --- | --- |'])
    lines.extend(f"| {name} | {'是' if passed else '否'} |" for name,passed in summary['ready']['checks'].items())
    lines.extend(['', 'experiment-plan.json 在拟合前记录范围、划分、门槛和哈希。门槛通过代表本批离线标准达标；独立时段固定参数复核后再决定停止。学校人群迁移验证、生产部署：未执行。', '',
        '## 数据覆盖', '', '| 比赛 | 开赛时间（UTC） | 已知 Rating 人数 | 独立作答 |','| --- | --- | --- | --- |'])
    lines.extend(f"| [{row['contest_id']}](https://codeforces.com/contest/{row['contest_id']}) | {row['start']} | {row['participants_with_known_old_rating']} | {row['attempted_trials']} |" for row in metadata['contests'])
    excluded=metadata.get('excluded_contests',[])
    if excluded:lines.extend(['', '官方未发布 Rating 变化而排除的场次：'+', '.join(str(row['contest_id']) for row in excluded)+'。'])
    lines.extend(['', '原始 API 响应和排除统计保存在数据目录。test-rating-snapshots.csv 提供实际测试前积分；task-rating-evaluation.json 提供逐题误差；elo-update-evaluation.json 提供候选、逐场分数和初始化定义。', ''])
    (out/'review.md').write_text('\n'.join(lines),encoding='utf-8')


def run(args):
    metadata=json.loads((args.data/'export-metadata.json').read_text(encoding='utf-8'))
    if metadata.get('data_origin')!='codeforces-public-api' or metadata.get('rating_assumed') is not False:
        raise ValueError('positive published Codeforces historical abilities required')
    raw=read_csv(args.data/'rated-contestants.csv',{'cid','uid','official_rank','old_rating','started_at','ended_at'})
    people=[{**row,'official_rank':int(row['official_rank']),'old_rating':int(row['old_rating'])} for row in raw]
    training,validation,test=chronological_contest_split(people,args.test_contests,args.validation_contests)
    args.out.mkdir(parents=True,exist_ok=True)
    plan={'created_at':datetime.now(timezone.utc).isoformat(),'training':training,'validation':validation,'test':test,
        'scales':args.scales,'rates':args.rates,'ridge_penalties':args.penalties,'max_pairs':args.max_pairs,
        'task_feature_scale_fixed_before_test':800,'task_rounding':100,'task_minimum':800,
        'thresholds':{'task_mae':200,'task_within_300':0.8,'task_contest_mae_upper_95':250,'task_baseline_reduction':0.2,
            'test_tasks':40,'test_contests':8,'contest_loss_reduction':0.02,'contest_positive_ci':True,'update_positive_ci':True,'contest_win_fraction':0.75,'contest_calibration_error':0.05},
        'input_hashes':{name:digest(args.data/name) for name in ('export-metadata.json','events.csv','rated-contestants.csv','problems.json')},
        'code_hashes':{name:digest(Path(__file__).parent/name) for name in ('codeforces_precision.py','codeforces_data.py','train_codeforces.py','rating_model.py')},
        'numpy_version':np.__version__}
    write_json(args.out/'experiment-plan.json',plan)
    items,_=load_observations(args.data/'events.csv','contest')
    catalog=json.loads((args.data/'problems.json').read_text(encoding='utf-8'))
    print(f'Extracting completed-task features: {len(items)} attempts',flush=True)
    features=task_features(items,catalog,people)
    write_json(args.out/'task-features.json',{'rows':features,'official_rating_not_used_for_features':True})
    task=task_calibration(features,training,validation,test,args.penalties)
    write_json(args.out/'task-rating-evaluation.json',task)
    print(f"Task chronological test: MAE {task['test']['mae']:.2f}; now training full Elo updates.",flush=True)
    contest=contest_training(people,training,validation,test,args.scales,args.rates,args.max_pairs)
    snapshots=contest.pop('snapshots')
    write_csv(args.out/'test-rating-snapshots.csv',['cid','uid','rating_before','place'],snapshots)
    write_json(args.out/'elo-update-evaluation.json',contest)
    ready=readiness(task,contest)
    write_json(args.out/'readiness.json',ready)
    # Preserve the evaluated train-only model; no hidden refit on test labels.
    write_json(args.out/'task-rating-calibrator.json',{'model':task['model'],'training_contests':training,
        'feature_definition':'codeforces_precision.task_features','difficulty_scale':800,'publication_applied':False})
    parameters={'scale':contest['selected_scale'],'learning_rate':contest['selected_learning_rate'],'newcomer_multiplier':1}
    write_json(args.out/'contest-parameters.json',{'parameters':parameters,'training_scope':contest['test']['history_scope'],'publication_applied':False})
    summary={'contests':len(metadata['contests']),'players':metadata['unique_players'],'attempts':len(items),'tasks':len(features),
        'task_test':task['test'],'task_index_baseline':task['index_median_test'],
        'contest_parameters':parameters,'contest_test_loss':contest['test']['mean_contest_log_loss'],
        'contest_baseline_loss':contest['default_400_rate_0_5_test']['mean_contest_log_loss'],
        'contest_improvement_95':contest['test_loss_improvement_95'],'update_gain_95':contest['test_update_gain_95'],
        'ready':ready}
    write_json(args.out/'summary.json',summary)
    write_review(args.out,metadata,summary,task,contest)
    return summary


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--data',type=Path,required=True)
    parser.add_argument('--out',type=Path,required=True)
    parser.add_argument('--validation-contests',type=int,default=8)
    parser.add_argument('--test-contests',type=int,default=8)
    parser.add_argument('--scales',nargs='+',type=float,default=[400,600,800,1000])
    parser.add_argument('--rates',nargs='+',type=float,default=[0.125,0.25,0.5,0.75,1])
    parser.add_argument('--penalties',nargs='+',type=float,default=[0.1,1,10,100])
    parser.add_argument('--max-pairs',type=int,default=5000)
    args=parser.parse_args()
    if any(not math.isfinite(s) or s<100 or s>2000 for s in args.scales):parser.error('invalid scales')
    if any(not math.isfinite(r) or r<=0 or r>1 for r in args.rates):parser.error('invalid update rates')
    if any(not math.isfinite(p) or p<=0 for p in args.penalties) or args.max_pairs<1:parser.error('invalid penalties or pair budget')
    try:print(json.dumps(run(args),ensure_ascii=False,indent=2))
    except (ValueError,OSError,KeyError,TypeError) as error:parser.exit(2,f'CF precision training: {error}\n')
