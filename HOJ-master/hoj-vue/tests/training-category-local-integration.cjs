// Local opt-in: real admin APIs and Vue, scoped temporary accounts/categories/trainings.
const assert=require('assert').strict,crypto=require('crypto'),fs=require('fs'),path=require('path'),{execFileSync}=require('child_process');
if(process.env.HOJ_LOCAL_TRAINING_CATEGORY_TEST!=='1')throw Error('Set HOJ_LOCAL_TRAINING_CATEGORY_TEST=1');
const output=process.env.PAPER_REVIEW_OUTPUT||path.join(require('os').tmpdir(),'hoj-training-category-http');fs.mkdirSync(output,{recursive:true});
const suffix=crypto.randomBytes(5).toString('hex'),users=['root','default_user'].map(role=>({role,uid:crypto.randomBytes(16).toString('hex'),username:'trcat_'+role.slice(0,2)+suffix,password:crypto.randomBytes(8).toString('hex')})),[root,student]=users;
const q=v=>"'"+String(v).replace(/'/g,"''")+"'",uids=users.map(user=>q(user.uid)).join(','),authors=users.map(user=>q(user.username)).join(','),categories=[],groups=[],tags=[],problemIds=[];
const report={checks:[],validated:false,cleaned:false,realSourceCalled:false,realModelCalled:false,judgingDispatched:false};let baseline;
function sql(input){return execFileSync('docker',['exec','-i','hoj-master-hoj-mysql-1','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --database=hoj --batch --skip-column-names --default-character-set=utf8mb4'],{input,encoding:'utf8',windowsHide:true,timeout:30000}).trim();}
function counts(){return sql('SELECT (SELECT COUNT(*) FROM problem),(SELECT COUNT(*) FROM objective_question),(SELECT COUNT(*) FROM judge),(SELECT COUNT(*) FROM training),(SELECT COUNT(*) FROM training_category),(SELECT COUNT(*) FROM mapping_training_category),(SELECT COUNT(*) FROM tag),(SELECT COUNT(*) FROM tag_classification),(SELECT COUNT(*) FROM user_info);');}
async function request(user,url,method='GET',data,status=200){const response=await fetch('http://127.0.0.1:6688'+url,{method,headers:{'Content-Type':'application/json',...(user?.token?{Authorization:user.token}:{})},...(data===undefined?{}:{body:JSON.stringify(data)}),signal:AbortSignal.timeout(30000)}),body=await response.json();if(user&&response.headers.get('Authorization'))user.token=response.headers.get('Authorization');if(status==='preset'){assert.notEqual(body.status,200);assert(body.msg.includes('固定保留'));}else assert.equal(body.status,status,url+': '+body.msg);return body.data;}
async function category(name){const value=await request(root,'/api/admin/training/category','POST',{name:'临时分类_'+suffix+'_'+name,color:'#217e9d'});categories.push(value.id);return value;}
async function training(name,categoryId,fields={}){const title='临时训练_'+suffix+'_'+name;await request(root,'/api/admin/training','POST',{training:{title,description:'真实接口临时训练，完成后清理。',rank:1000,auth:'Public',author:root.username,status:false,isGroup:false,...fields},trainingCategory:{id:categoryId}});const id=Number(sql(`SELECT id FROM training WHERE author=${q(root.username)} AND title=${q(title)};`));assert(id>0);return{id,title};}

function addTaggedProblem(trainingId, tagId, name) {
  const problemId = 'CATALOGUE-' + suffix + '-' + name;
  problemIds.push(problemId);
  sql('INSERT INTO problem(problem_id,title,author,auth) VALUES (' + q(problemId) + ',' + q(problemId) + ',' + q(root.username) + ',1);'
    + 'SET @fixture_problem = LAST_INSERT_ID();'
    + 'INSERT INTO problem_tag(pid,tid) VALUES (@fixture_problem,' + tagId + ');'
    + 'INSERT INTO training_problem(tid,pid,display_id) VALUES (' + trainingId + ',@fixture_problem,' + q(problemId) + ');');
}

async function verifyCatalogue(basicCategoryId, publicTag) {
  const filters = await request(null, '/api/get-training-filters');
  for (const code of ['HOJ', 'CODEFORCES', 'ATCODER', 'NOWCODER']) {
    assert(filters.sources.some(source => source.code === code));
  }
  assert(filters.courses.some(course => course.name === '基础算法'));
  assert(!filters.courses.some(course => course.name === '二分'));
  const syntax = filters.categories.find(category => category.course === 'syntax');
  const general = filters.categories.find(category => category.course === 'general');
  assert.equal(syntax.name, '基础语法');
  assert.equal(general.name, '综合训练');

  const normal = await training('基础算法', basicCategoryId, {status: true});
  const cf = await training('CF', basicCategoryId, {status: true, sourcePlatform: 'CODEFORCES'});
  const atcoder = await training('AtCoder', syntax.id, {status: true, sourcePlatform: 'ATCODER'});
  const nowcoder = await training('牛客', general.id, {status: true, sourcePlatform: 'NOWCODER'});
  const privateTraining = await training('私有训练', general.id, {status: true, auth: 'Private', privatePwd: 'catalogue-fixture'});
  const privateTag = await request(root, '/api/admin/tag', 'POST', {name: '私有标签_' + suffix, oj: 'ME'});
  tags.push(privateTag.id);
  addTaggedProblem(normal.id, publicTag.id, 'public');
  addTaggedProblem(privateTraining.id, privateTag.id, 'private');

  const list = filters => request(null, '/api/get-training-list?' + new URLSearchParams({keyword: suffix, ...filters}));
  const page = await list({course: 'basics', limit: 1});
  const pageTwo = await list({course: 'basics', limit: 1, currentPage: 2});
  assert.equal(page.total, 2);
  assert.deepEqual([page.records[0].id, pageTwo.records[0].id], [normal.id, cf.id]);
  assert.deepEqual((await list({categoryId: basicCategoryId})).records.map(record => record.id), [normal.id, cf.id]);
  for (const [sourcePlatform, fixture] of [['CODEFORCES', cf], ['ATCODER', atcoder], ['NOWCODER', nowcoder]]) {
    assert.deepEqual((await list({sourcePlatform})).records.map(record => record.id), [fixture.id]);
  }
  const tagsInCatalogue = (await request(null, '/api/get-training-filters')).tags;
  assert(tagsInCatalogue.some(tag => tag.id === publicTag.id));
  assert(!tagsInCatalogue.some(tag => tag.id === privateTag.id));
  const tagged = await list({tagId: publicTag.id, sourcePlatform: 'HOJ', course: 'basics'});
  assert.equal(tagged.total, 1);
  assert.equal(tagged.records[0].id, normal.id);
  assert.deepEqual(tagged.records[0].algorithmTags.map(tag => tag.id), [publicTag.id]);
  assert.equal((await list({tagId: privateTag.id})).total, 0);
  const privateRecords = (await list({auth: 'Private'})).records;
  assert.equal(privateRecords[0].id, privateTraining.id);
  assert.deepEqual(privateRecords[0].algorithmTags, []);
  report.checks.push('Training catalogue groups legacy courses, preserves direct category links, filters platform and problem tags before pagination, and leaves private problem tags out of the public catalogue.');
  return {cf, normal, publicTagId: publicTag.id};
}
(async()=>{
 baseline=counts();const topics=await request(null,'/api/learning/topics');assert.equal(topics.topics.length,94);const preset=topics.topics.find(topic=>topic.groupCode==='dp');
 for(const user of users){sql(`INSERT INTO user_info(uuid,username,password) VALUES(${q(user.uid)},${q(user.username)},${q(crypto.createHash('md5').update(user.password).digest('hex'))});INSERT INTO user_record(uid) VALUES(${q(user.uid)});INSERT INTO user_role(uid,role_id) SELECT ${q(user.uid)},id FROM role WHERE role IN ('default_user',${q(user.role)});`);await request(user,'/api/login','POST',{username:user.username,password:user.password});}
 await request(null,'/api/admin/tag/classification','POST',{name:'Denied',oj:'ME',rank:1},401);await request(student,'/api/admin/training/category','POST',{name:'Denied'},403);
 for(const [endpoint,id,param]of [['/api/admin/tag',preset.tagId,'tid'],['/api/admin/tag/classification',preset.classificationId,'tcid'],['/api/admin/training/category',preset.categoryId,'cid']]){await request(root,endpoint,'PUT',{id,name:'Never rename preset'},'preset');await request(root,endpoint+'?'+param+'='+id,'DELETE',undefined,'preset');}
 const customGroup=await request(root,'/api/admin/tag/classification','POST',{name:'临时标签组_'+suffix,oj:'ME',rank:900});groups.push(customGroup.id);
 await request(root,'/api/admin/tag/classification','PUT',{...customGroup,name:'临时标签组更新_'+suffix,rank:901});const groupList=await request(root,'/api/admin/tag/classification?oj=ME');assert(groupList.some(group=>group.id===customGroup.id&&group.name==='临时标签组更新_'+suffix));
 const customTag=await request(root,'/api/admin/tag','POST',{name:'临时标签_'+suffix,oj:'ME',tcid:customGroup.id,color:'#217e9d'});tags.push(customTag.id);await request(root,'/api/admin/tag','PUT',{...customTag,name:'临时标签更新_'+suffix});
 await request(root,'/api/admin/tag/classification?tcid='+customGroup.id,'DELETE');assert.equal(sql(`SELECT IFNULL(tcid,'NULL') FROM tag WHERE id=${customTag.id};`),'NULL');
 report.checks.push('Real HTTP denies anonymous/student mutations, protects preset tag/group/training-category rename/delete, and allows custom group/tag CRUD; deleting a custom group preserves its tag with a null group.');
 const a=await category('A'),b=await category('B');await request(root,'/api/admin/training/category','PUT',{...a,name:a.name+'_更新'});
 const first=await training('A',a.id),second=await training('B',b.id),fixed=await training('预置分类',preset.categoryId);
 assert.equal((await request(root,'/api/admin/training?tid='+first.id)).trainingCategory.id,a.id);assert.equal((await request(root,'/api/admin/training?tid='+fixed.id)).trainingCategory.id,preset.categoryId);
 await request(root,'/api/admin/training/category?cid='+b.id,'DELETE');assert.equal((await request(root,'/api/admin/training?tid='+second.id)).trainingCategory,null);
 report.checks.push('Real admin creation and readback bind both custom and fixed XCPC categories; deleting a referenced custom category preserves the training and returns trainingCategory=null.');
 const basic = topics.topics.find(topic => topic.code === 'basics.binary-search');
 const catalogue = await verifyCatalogue(basic.categoryId, customTag);
 report.browser=await require('./training-category-live-browser.cjs')({account:root,output,first,second,categoryId:a.id,presetId:preset.categoryId,catalogue});assert(report.browser.validated);
 const updated = await request(root,'/api/admin/training?tid='+second.id);
 assert.equal(updated.trainingCategory.id,preset.categoryId);
 assert.equal(updated.training.sourcePlatform,'NOWCODER');
 assert.deepEqual((await request(null,'/api/learning/topics')).topics,topics.topics);report.validated=true;
})().catch(error=>{report.failure=error.stack;process.exitCode=1;}).finally(async()=>{
 try{sql(`DELETE FROM training WHERE author IN (${authors});`);for(const problemId of problemIds)sql('DELETE FROM problem WHERE problem_id='+q(problemId));for(const id of tags)sql(`DELETE FROM tag WHERE id=${id};`);for(const id of groups)sql(`DELETE FROM tag_classification WHERE id=${id};`);for(const id of categories)sql(`DELETE FROM training_category WHERE id=${id};`);for(const user of users)if(user.token)await request(user,'/api/logout').catch(()=>{});sql(`DELETE FROM session WHERE uid IN (${uids});DELETE FROM user_info WHERE uuid IN (${uids});`);assert.equal(counts(),baseline);report.originalCounts=baseline;report.cleaned=true;}catch(error){report.cleanupFailure=error.stack;process.exitCode=1;}
 fs.writeFileSync(path.join(output,'training-category-http.json'),JSON.stringify(report,null,2));console.log(JSON.stringify(report,null,2));
});
