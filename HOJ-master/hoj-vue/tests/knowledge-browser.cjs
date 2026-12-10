// Isolated browser verification: all API calls use fixtures, no model is called.
const fs=require('fs'),path=require('path'),os=require('os'),assert=require('assert').strict,{spawn}=require('child_process');
const output=process.env.UI_REVIEW_OUTPUT||path.join(os.tmpdir(),'hoj-knowledge-browser');fs.mkdirSync(output,{recursive:true});
const profile=fs.mkdtempSync(path.join(os.tmpdir(),'hoj-knowledge-chrome-'));
const browser=spawn(process.env.CHROME_PATH||'C:/Program Files/Google/Chrome/Application/chrome.exe',['--headless=new','--disable-gpu','--no-first-run','--disable-extensions','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],{windowsHide:true,stdio:['ignore','ignore','pipe']});
const timer=setTimeout(()=>{browser.kill();process.exit(1);},300000);const sleep=ms=>new Promise(r=>setTimeout(r,ms));let stderr='';browser.stderr.on('data',data=>stderr+=data);
const A='a'.repeat(32),B='b'.repeat(32),C='c'.repeat(64);
let providerDenied=false;
let modelConfigured=true;
const REVIEWED='2'.repeat(32);
const course=JSON.parse(fs.readFileSync(path.resolve(__dirname,'../../hoj-springboot/DataBackup/src/main/resources/knowledge-learning-path.json'),'utf8'));
const learningProgress=new Map();
const searchPage='/knowledge?view=search';
let exercisePassed=false;
let actor='alice',role='default_user',blocked=false,held=[],hold='',indexReady=true,directoryDenied=false,pdfDownloadDenied=false,answerError=false,answerMode='complete';
function makePreviewPdf(){
 const objects=['<< /Type /Catalog /Pages 2 0 R >>','<< /Type /Pages /Kids [3 0 R 5 0 R 7 0 R] /Count 3 >>'];
 for(let page=1;page<=3;page++){
  const content=page===2?'':`BT /F1 18 Tf 50 730 Td (Original page ${page}: S\\(r\\) - S\\(l-1\\)) Tj ET`;
  objects.push(`<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 9 0 R >> >> /Contents ${objects.length+2} 0 R >>`,`<< /Length ${Buffer.byteLength(content)} >>\nstream\n${content}\nendstream`);
 }
 objects.push('<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>');
 let body='%PDF-1.4\n',offsets=[0];objects.forEach((o,i)=>{offsets.push(Buffer.byteLength(body));body+=`${i+1} 0 obj\n${o}\nendobj\n`;});
 const xref=Buffer.byteLength(body);body+=`xref\n0 ${objects.length+1}\n0000000000 65535 f \n`+offsets.slice(1).map(n=>String(n).padStart(10,'0')+' 00000 n \n').join('')+`trailer\n<< /Size ${objects.length+1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;return Buffer.from(body);
}
const PDF='e'.repeat(32),pdfBytes=makePreviewPdf(),pdfContent='第一页：前缀和的定义。\n\f\n\n\f\n# PDF 字面文字\n第三页：区间和公式。';
const pdfSource={name:'中文讲义.pdf',pages:3,emptyPages:[2],byteLength:pdfBytes.length,hash:'f'.repeat(64)};
const requests=[],external=[],errors=[],checks=[];
const VIDEO='7'.repeat(32),VIDEO_TASK='6'.repeat(32),VIDEO_UPLOAD='8'.repeat(32);
const videoTimeline={schema:1,durationMs:80000,segments:Array.from({length:85},(_,i)=>({startMs:i*900,endMs:i*900+600,text:i===0?'前缀和用于静态区间求和。 <img src=x onerror="window.videoXss=1">':'第 '+(i+1)+' 段：Dijkstra 要求边权非负。'}))};
const videoSource={name:'算法课堂.mp4',durationMs:80000,mime:'video/mp4',language:'zh',byteLength:224038,hash:'9'.repeat(64),extractionMode:'ASR'};
const videoTasks=new Map();let videoReady=false;
const videoBytes=process.env.HOJ_VIDEO_BROWSER_FIXTURE?fs.readFileSync(process.env.HOJ_VIDEO_BROWSER_FIXTURE):Buffer.alloc(0);
const user=()=>({uid:actor,username:role==='root'?'资料管理员':'学习者',roleList:[role],avatar:'',gender:'secrecy',solvedList:[],scoreList:[]});
const docs=new Map([[A,{id:A,title:'前缀和与差分讲义',visibility:'PUBLIC',revision:2,latestVersion:1,publishedVersion:1,versions:[{version:1,title:'前缀和与差分讲义',format:'markdown',state:'INDEXED',jobState:'DONE',attempts:1,content:'# 算法基础\n\n课程资料。\n\n## 前缀和\n\n区间和可由两个前缀和之差计算。\n\n```cpp\nsum = prefix[r] - prefix[l - 1];\n```\n\n<img src=x onerror="window.knowledgeXss=1">\n\n![外部图片](https://private-leak.invalid/image)\n\n[恶意链接](javascript:alert(1))'}]}],[B,{id:B,title:'单调性与二分答案',visibility:'PUBLIC',revision:1,latestVersion:1,publishedVersion:1,versions:[{version:1,title:'单调性与二分答案',format:'text',state:'INDEXED',jobState:'DONE',attempts:1,content:'只有判定条件满足单调性，才能使用二分答案。'}]}]]);
const citation=()=>({citationId:'K1',documentId:A,version:1,chunkId:C,title:'前缀和与差分讲义',headingPath:'算法基础 / 前缀和',excerpt:'区间和可由两个前缀和之差计算。',score:.82,url:'https://untrusted-link.invalid/ignored'});
const unansweredFixture=['数组修改后如何维护区间和？','动态查询的复杂度是多少？ <img src=x onerror="window.partialQuestionXss=1">'];
const answerFixture=consent=>({evidenceFingerprint:C,modelFingerprint:consent?C:undefined,items:[citation()],modelUsed:!!consent,answerable:consent?answerMode!=='insufficient':undefined,answerCoverage:consent?answerMode:undefined,unansweredQuestions:consent&&answerMode!=='complete'?unansweredFixture:[],
  content:consent?(answerMode==='insufficient'?'当前知识库没有足够依据，无法给出有资料支持的回答。':'先建立前缀和数组，再用两个位置的前缀值相减。 <script>window.knowledgeXss=2</script>'):null,
  claims:consent&&answerMode!=='insufficient'?[
    {content:'先建立前缀和数组。 <script>window.knowledgeXss=2</script>',evidence:[{citationId:'K1',quote:'两个前缀和之差'}]},
    {content:'查询区间时，用两个端点对应的前缀值相减。',evidence:[{citationId:'K1',quote:'区间和可由两个前缀和之差计算。'}]}
  ]:undefined,citations:consent&&answerMode!=='insufficient'?[citation()]:[],excerptsSent:!!consent});
const directory=()=>({items:[...docs.values()].filter(d=>d.publishedVersion && (d.id!==REVIEWED || d.visibility==='PUBLIC')).map(d=>({...d.id===REVIEWED && {reviewedLecture:true,sourceUploaderName:'原资料老师'},uploaderName:'讲义管理员',id:d.id,title:d.versions.find(v=>v.version===d.publishedVersion).title,version:d.publishedVersion})),total:[...docs.values()].filter(d=>d.publishedVersion && (d.id!==REVIEWED || d.visibility==='PUBLIC')).length,indexConfigured:indexReady});
function fixture(r){const u=new URL(r.url),p=u.pathname;let data={};if(r.postData&&!(p==='/api/admin/knowledge/video-imports'&&r.method==='POST')){try{data=JSON.parse(r.postData);}catch(_){data={raw:r.postData};}}requests.push({path:p,method:r.method,data});
  if(p.endsWith('/video/access'))return r.method==='DELETE'?{}:{url:p.replace(/\/access$/,'')+(p.startsWith('/api/knowledge/')?'?version='+u.searchParams.get('version'):''),expiresIn:120};
  if(p.endsWith('/video')&&r.method==='GET')return {videoBinary:true};
  if(p==='/api/admin/knowledge/video-imports'){
    if(r.method==='POST'){assert.equal(u.searchParams.get('fileName'),'算法课堂.mp4');assert(!u.searchParams.has('content'));const task={...videoTasks.get(VIDEO_TASK),id:VIDEO_UPLOAD,state:'QUEUED',stage:'PROBE',revision:1,content:undefined};videoTasks.set(VIDEO_UPLOAD,task);return task;}
    return {configured:true,items:[...videoTasks.values()].map(task=>({...task,content:undefined}))};
  }
  if(p.startsWith('/api/admin/knowledge/video-imports/')){const bits=p.split('/'),task=videoTasks.get(bits[5]);if(r.method==='GET')return task;
    if(bits[6]==='save'){assert.equal(data.reviewedVideo,true);assert(JSON.parse(data.content).segments[0].text.includes('校订'));assert.deepEqual(JSON.parse(data.content).segments.map(s=>[s.startMs,s.endMs]),videoTimeline.segments.map(s=>[s.startMs,s.endMs]));const doc=docs.get(VIDEO);doc.latestVersion++;doc.revision++;doc.versions.push({...doc.versions[0],content:data.content,title:data.title,version:doc.latestVersion,source:{...videoSource,extractionMode:'ASR_REVIEWED'},state:'QUEUED',jobState:'QUEUED'});task.state='SAVED';task.revision++;task.documentId=VIDEO;task.version=doc.latestVersion;return {...doc,requestedVersion:doc.latestVersion};}
  }
  if(p==='/api/admin/config/get-service-info')return {backupService:[{metadata:{'nacos.healthy':'true'}}],nacosService:[],backupCores:4,backupPercentCpuLoad:0,backupPercentMemoryLoad:0};
  if(p==='/api/get-website-config')return {name:'CDUTETC',shortName:'CDUTETC',openPublicDiscussion:true,register:true};
  if(p==='/api/get-user-auth-info')return {roles:[role]};if(p==='/api/msg/unread')return {};
  if(p==='/api/ai/chat')return providerDenied?{status:400,msg:'模型服务未接受 API Key（服务商 HTTP 401）'}:{content:'OK',modelFingerprint:'c'.repeat(64)};
  if(p===`/api/admin/knowledge/documents/${A}/versions/1/lecture-excerpt`)
    return {section:1,total:1,label:'正文 · 第 1 段',excerpt:'只在后台预览的示例原文'};
  if(p===`/api/admin/knowledge/documents/${A}/versions/1/lecture-draft`&&r.method==='POST'){
    assert.equal(data.allowModelExcerpts,true);
    assert.deepEqual(data.sections,[1]);
    assert.match(data.requestId,/^obj_[a-f0-9]{32}$/);
    const v={version:1,title:data.title,format:'markdown',content:'# 自动生成的草稿',state:'INDEXED',jobState:'DONE',attempts:1,
      lecture:{sourceId:A,sourceVersion:1,sourceTitle:'后台原资料',sourceUploaderName:'原资料老师'}};
    const doc={id:REVIEWED,title:data.title,visibility:'ADMIN',revision:1,latestVersion:1,publishedVersion:null,versions:[v]};
    docs.set(REVIEWED,doc);return {...doc,indexConfigured:indexReady};
  }
  if(p==='/api/ai/settings')return {configured:modelConfigured&&actor!=='lecture-student',model:'本人模型',baseUrl:'https://model.invalid/v1',hasKey:true,fingerprint:C,contestBlocked:blocked};
  if(p==='/api/knowledge/learning-path' || p==='/api/knowledge/learning-path/progress'){
    if(blocked)return {status:403,msg:'比赛结束后恢复学习路线'};
    const progress=learningProgress.get(actor)||{resumeLesson:null,readLessons:[]};
    if(r.method==='POST'){
      progress.resumeLesson=data.lessonId;
      if(data.read && !progress.readLessons.includes(data.lessonId)) progress.readLessons.push(data.lessonId);
      learningProgress.set(actor,progress);
      return progress;
    }
    return {...progress,stages:course.map(stage=>({...stage,lessons:stage.lessons.map(lesson=>({
      id:lesson.id,title:lesson.title,goal:lesson.goal,content:lesson.notes.join('\n'),materials:[],
      exercises:(lesson.problems||[]).map(id=>({id,title:'A+B',solved:exercisePassed})),
    }))}))};
  }
  if(p==='/api/knowledge/documents')return directoryDenied?{status:403,msg:'当前账号没有知识库访问权限'}:directory();
  if(p==='/api/knowledge/answer'){
    if(data.allowModelExcerpts)assert.equal(data.evidenceFingerprint,C);
    return answerError&&data.allowModelExcerpts?{...answerFixture(false),modelFingerprint:C,answerable:undefined,content:null,claims:[],citations:[],generationFailed:true,generationError:'模型返回的回答或原文依据无效，请重试或仅检索资料',modelAttempted:true,excerptsSent:true}:answerFixture(data.allowModelExcerpts);
  }

  if(p.endsWith('/index-progress'))return {state:'RUNNING',stage:'EMBEDDING',done:3,total:8,elapsedSeconds:65};
  if(p===`/api/admin/knowledge/documents/${'5'.repeat(32)}/versions/1/lecture-excerpt`){
    const selected=u.searchParams.get('topic')==='2';
    return {section:selected?4:1,position:1,total:1,label:selected?'第 3 页 · 第 1 段':'第 1 页 · 第 1 段',
      excerpt:selected?'原件第 3 页含公式，请核对':'第一章正文',page:selected?3:1,needsOriginal:selected};
  }
  if(p.endsWith('/original'))return pdfDownloadDenied?{status:403,msg:'资料已撤回，无法下载原件'}:{pdfBinary:true};
  if(p===`/api/knowledge/documents/${REVIEWED}`){
    const doc=docs.get(REVIEWED);
    if(!doc.publishedVersion || doc.visibility!=='PUBLIC')return {status:404,msg:'资料不存在或已撤回'};
    const {version,title,format,content}=doc.versions.find(v=>v.version===doc.publishedVersion);
    return {version,title,format,content,id:REVIEWED,reviewedLecture:true,sourceUploaderName:'原资料老师'};
  }
  if(p.startsWith('/api/knowledge/documents/')){const doc=docs.get(p.split('/').pop());const version=Number(u.searchParams.get('version')||doc.publishedVersion);if(version!==doc.publishedVersion)return {status:404,msg:'资料不存在或已撤回'};return {...doc.versions.find(v=>v.version===version),id:doc.id};}
  if(p==='/api/admin/knowledge')return {items:[...docs.values()].map(d=>({...d,versions:undefined})),total:docs.size,indexConfigured:indexReady,videoConfigured:videoReady};
  if(p==='/api/admin/knowledge/documents/pdf'&&r.method==='POST'){
    assert(Object.entries(r.headers).some(([k,v])=>k.toLowerCase()==='content-type'&&v==='application/pdf'));assert.equal(u.searchParams.get('fileName'),pdfSource.name);assert(!u.searchParams.has('content'));
    assert.equal(u.searchParams.get('ocr'),'true');pdfSource.extractionMode='OCR';
    const title=u.searchParams.get('title'),doc={id:PDF,title,visibility:u.searchParams.get('visibility'),revision:1,latestVersion:1,publishedVersion:null,versions:[{version:1,title,format:'pdf',content:pdfContent,source:pdfSource,state:'QUEUED',jobState:'QUEUED',attempts:0}]};docs.set(PDF,doc);return {...doc,indexConfigured:indexReady};
  }
  if(p==='/api/admin/knowledge/documents'&&r.method==='POST'){const id='d'.repeat(32);const doc={id,title:data.title,visibility:data.visibility,revision:1,latestVersion:1,publishedVersion:null,versions:[{...data,version:1,state:'QUEUED',jobState:'QUEUED',attempts:0}]};docs.set(id,doc);return {...doc,indexConfigured:indexReady};}
  if(p.startsWith('/api/admin/knowledge/documents/')){const bits=p.split('/'),id=bits[5],doc=docs.get(id);if(bits[6]==='versions'&&r.method==='GET')return doc.versions.find(v=>v.version===Number(bits[7]));
    if(id===REVIEWED&&bits[6]==='versions'&&r.method==='POST'){
      const old=doc.versions.find(v=>v.version===doc.latestVersion);
      doc.latestVersion++;doc.revision++;
      doc.versions.push({...old,title:data.title,content:data.content,version:doc.latestVersion});
      return {...doc,requestedVersion:doc.latestVersion,indexConfigured:indexReady};
    }
    if(id===B&&bits[6]==='versions'&&r.method==='POST'){
      assert.equal(data.format,'markdown');
      doc.latestVersion++;doc.revision++;
      doc.versions.push({title:data.title,content:data.content,format:data.format,version:doc.latestVersion,state:'QUEUED',jobState:'QUEUED'});
      return {...doc,requestedVersion:doc.latestVersion,indexConfigured:indexReady};
    }
    if(id===REVIEWED&&bits[6]==='publish'){assert.equal(data.reviewedLecture,true);}
    if(id===VIDEO&&bits[6]==='versions'&&r.method==='POST'){assert(!Object.hasOwn(data,'content'));const original=doc.versions.find(v=>v.version===data.sourceVersion);assert(original);doc.latestVersion++;doc.revision++;doc.title=data.title;doc.versions.push({...original,title:data.title,version:doc.latestVersion});return {...doc,requestedVersion:doc.latestVersion,indexConfigured:true};}
    if(id===PDF&&bits[6]==='versions'&&r.method==='POST'){const original=doc.versions.find(v=>v.version===data.sourceVersion);assert(original);const correction=data.reviewedPdf||data.reviewedOcr;if(correction){assert.equal(data.content.split('\n\f\n').length,3);assert(data.reviewedPdf);assert(!data.reviewedOcr);}else assert(!Object.hasOwn(data,'content'));doc.latestVersion++;doc.revision++;doc.title=data.title;doc.versions.push({...original,title:data.title,version:doc.latestVersion,...(correction?{content:data.content,source:{...original.source,extractionMode:original.source.extractionMode.startsWith('OCR')?'OCR_REVIEWED':'NATIVE_REVIEWED'}}:{})});return {...doc,requestedVersion:doc.latestVersion,indexConfigured:indexReady};}
    if(r.method==='GET')return {...doc,indexConfigured:indexReady};
    if(bits[6]==='publish'){doc.publishedVersion=data.version;doc.revision++;}
    if(bits[6]==='unpublish'){doc.publishedVersion=null;doc.revision++;}
    if(bits[6]==='visibility'){doc.visibility=data.visibility;doc.revision++;}
    return {...doc,indexConfigured:indexReady};}
  if(p.includes('list')||p.includes('announcement'))return {records:[],total:0};return [];
}
(async()=>{let port;for(let i=0;i<100;i++){const file=path.join(profile,'DevToolsActivePort');if(fs.existsSync(file)){port=fs.readFileSync(file,'utf8').split('\n')[0];break;}if(browser.exitCode!==null)throw Error(stderr.slice(-500));await sleep(100);}assert(port);
const pages=await(await fetch('http://127.0.0.1:'+port+'/json/list')).json();const ws=new WebSocket(pages.find(p=>p.type==='page').webSocketDebuggerUrl);await new Promise((r,j)=>{ws.onopen=r;ws.onerror=j;});let sequence=0;const pending=new Map();
const cdp=(method,params={})=>new Promise((resolve,reject)=>{const id=++sequence;pending.set(id,{resolve,reject});ws.send(JSON.stringify({id,method,params}));});
async function fulfill(request,result,headers=[],responseCode=200){if(result.videoBinary){assert(videoBytes.length);const header=Object.entries(request.request.headers).find(([key])=>key.toLowerCase()==='range');const match=header&&/^bytes=([0-9]+)-([0-9]*)$/.exec(header[1]);const start=match?Number(match[1]):0,end=match&&match[2]?Math.min(videoBytes.length-1,Number(match[2])):videoBytes.length-1;const selected=videoBytes.subarray(start,end+1);await cdp('Fetch.fulfillRequest',{requestId:request.requestId,responseCode:match?206:200,responseHeaders:[{name:'Content-Type',value:'video/mp4'},{name:'Accept-Ranges',value:'bytes'},{name:'Content-Length',value:String(selected.length)},...(match?[{name:'Content-Range',value:'bytes '+start+'-'+end+'/'+videoBytes.length}]:[])],body:selected.toString('base64')});return;}if(result.pdfBinary){await cdp('Fetch.fulfillRequest',{requestId:request.requestId,responseCode:200,responseHeaders:[{name:'Content-Type',value:'application/pdf'}],body:pdfBytes.toString('base64')});return;}const body=result&&result.status?result:{status:200,data:result};await cdp('Fetch.fulfillRequest',{requestId:request.requestId,responseCode:result.status===403?403:responseCode,responseHeaders:[{name:'Content-Type',value:'application/json'},...headers],body:Buffer.from(JSON.stringify(body)).toString('base64')});}
ws.onmessage=async event=>{const m=JSON.parse(event.data);if(m.id){const p=pending.get(m.id);if(p){pending.delete(m.id);m.error?p.reject(m.error):p.resolve(m.result);}}else if(m.method==='Runtime.exceptionThrown')errors.push(m.params.exceptionDetails.text+': '+(m.params.exceptionDetails.exception?.description||''));else if(m.method==='Fetch.requestPaused'){const r=m.params;try{const url=new URL(r.request.url);if(!url.pathname.startsWith('/api/')){if(url.origin===new URL(process.env.UI_REVIEW_URL||'http://127.0.0.1:8080').origin||url.protocol==='data:')await cdp('Fetch.continueRequest',{requestId:r.requestId});else{external.push(r.request.url);await cdp('Fetch.failRequest',{requestId:r.requestId,errorReason:'BlockedByClient'});}return;}const result=fixture(r.request);if(hold&&r.request.url.includes(hold)){held.push({request:r,result});return;}await fulfill(r,result);}catch(e){errors.push(e.stack);await cdp('Fetch.failRequest',{requestId:r.requestId,errorReason:'Failed'});}}};
const ev=async expression=>{const r=await cdp('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error(r.exceptionDetails.exception?.description||JSON.stringify(r.exceptionDetails));return r.result.value;};
const app="(document.getElementById('app') && document.getElementById('app').__vue__)";
const vm=name=>`(function find(v){if(!v)return null;if(v.$options.name===${JSON.stringify(name)})return v;for(const c of v.$children){const r=find(c);if(r)return r}})(${app})`;
const wait=async(expression,message)=>{for(let i=0;i<300;i++){if(await ev(expression))return;await sleep(100);}errors.push(await ev(`JSON.stringify({url:location.href,ready:document.readyState,mounted:!!document.querySelector('#app')?.__vue__,scripts:document.scripts.length,body:document.body?.textContent.slice(0,300)})`));throw Error('Timed out: '+message);};
const route=async target=>{await ev(`${app}.$router.push(${JSON.stringify(target)}).then(()=>true)`);await sleep(300);};
const shot=async name=>{await ev(`(function(v){if(v.$notify&&v.$notify.closeAll)v.$notify.closeAll();if(v.$message&&v.$message.closeAll)v.$message.closeAll();})(${app})`);await sleep(5300);const png=await cdp('Page.captureScreenshot',{format:'png'});fs.writeFileSync(path.join(output,name+'.png'),Buffer.from(png.data,'base64'));};
const actorChange=async(uid,nextRole)=>{actor=uid;role=nextRole;await ev(`${app}.$store.commit('changeUserToken',${JSON.stringify('session-'+uid)});${app}.$store.commit('changeUserInfo',{userInfo:${JSON.stringify(user())}});true`);await sleep(150);};
const release=async(headers=[],status=200)=>{hold='';for(const item of held.splice(0))await fulfill(item.request,item.result,headers,status);await sleep(250);};
await cdp('Runtime.enable');await cdp('Page.enable');await cdp('Fetch.enable',{patterns:[{urlPattern:'*'}]});await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await cdp('Page.addScriptToEvaluateOnNewDocument',{source:`localStorage.setItem('Web_Language','"zh-CN"');localStorage.setItem('token','session-alice');localStorage.setItem('userInfo',${JSON.stringify(JSON.stringify(user()))});`});
await cdp('Page.navigate',{url:(process.env.UI_REVIEW_URL||'http://127.0.0.1:8080')+'/knowledge'});
await wait(`document.querySelectorAll('.route-stages a').length===3 && !!document.querySelector('.route-reader pre')`,'default learning route');
assert.deepEqual(await ev(`[...document.querySelectorAll('.route-stages strong')].map(item=>item.textContent)`),course.map(stage=>stage.title));
assert.equal(requests.filter(request=>request.path==='/api/knowledge/documents').length,0);
assert(await ev(`document.querySelector('.lesson-resources a').getAttribute('href')==='/problem/1?learningLesson=c-input-output'`));
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1360,deviceScaleFactor:1,mobile:false});
await shot('learning-route-desktop');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
assert(await ev(`document.documentElement.scrollWidth<=innerWidth && getComputedStyle(document.querySelector('#learning-chapters')).display==='none'`));
await ev(`window.scrollTo(0,0);true`);await shot('learning-route-mobile');
await ev(`document.querySelector('.chapter-toggle').click();true`);
assert(await ev(`document.querySelector('#learning-chapters').classList.contains('chapters-open')`));
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});
await ev(`document.querySelector('.route-overview button').click();true`);
await wait(`location.search==='?lesson=c-input-output'`,'start first lesson');
await ev(`document.querySelector('.lesson-footer button').click();true`);
await wait(`document.querySelector('.lesson-footer').textContent.includes('已读')`,'reading state');
assert(await ev(`document.querySelector('.route-progress progress').value===0 && document.querySelector('.lesson-resources small').textContent==='待通过'`));
exercisePassed=true;
await route('/knowledge?view=library');
await route('/knowledge');
await wait(`!!document.querySelector('.route-progress progress') && document.querySelector('.route-progress progress').value===1`,'accepted exercise progress');
await ev(`document.querySelector('.route-stages a:nth-child(2)').click();true`);
await wait(`document.querySelector('.active-stage').textContent.includes('C++') && ${vm('KnowledgeLearningRoute')}.resumeLesson==='cpp-streams'`,'stage jump and save');
await ev(`[...document.querySelectorAll('.knowledge-tabs a')].find(tab=>tab.textContent==='资料库').click();true`);
await wait(`!!document.querySelector('.directory-only .knowledge-documents')`,'standalone library');
assert(await ev(`!document.querySelector('.knowledge-query')`));
await ev(`[...document.querySelectorAll('.knowledge-tabs a')].find(tab=>tab.textContent==='学习路线').click();true`);
await wait(`document.querySelector('.active-stage')?.textContent.includes('C++')`,'continue saved lesson');
await route(searchPage);await wait(`!!(${vm('Knowledge')} && ${vm('Knowledge')}.documents.length===2)`,'knowledge directory');
checks.push('The default screen orders all three stages, fits mobile, saves the next visit, and counts a lesson with an exercise only after reading and passing. Library and search remain reachable.');
{
  const assistant=vm('AiAssistant');
  assert(await ev(`document.querySelector('.knowledge-documents').textContent.includes('讲义管理员')`));
  await ev(`${vm('Knowledge')}.openModelSettings();true`);
  await wait(`${assistant}.open && ${assistant}.ready && ${assistant}.tab==='settings'`,'open saved settings');
  assert.equal(requests.filter(r=>r.path==='/api/ai/chat').length,0);
  const clickTest=()=>ev(`[...document.querySelectorAll('.ai-settings button')].find(b=>b.textContent.includes('测试连接')).click();true`);
  await clickTest(); await wait(`${assistant}.diagnostic?.ok===true`,'successful configuration test');
  providerDenied=true;await clickTest();await wait(`${assistant}.diagnostic?.ok===false`,'invalid model credential');
  assert(await ev(`document.querySelector('.ai-settings').textContent.includes('HTTP 401')`));
  providerDenied=false;
  await ev(`${assistant}.tab='chat';true`);
  await wait(`!!document.querySelector('.ai-knowledge-toggle')`,'chat knowledge switch');
  assert(await ev(`!${assistant}.knowledgeOnly`));
  await ev(`document.querySelector('.ai-knowledge-toggle').click();true`);
  await ev(`${assistant}.question='怎么计算区间和';${assistant}.send()`);
  assert.equal(requests.filter(r=>r.path==='/api/knowledge/answer').at(-1).data.allowModelExcerpts,false);
  assert(await ev(`!!document.querySelector('.ai-history .ai-reply-sources')`));
  await ev(`document.querySelector('.ai-source-actions button').click();true`);
  await wait(`!!document.querySelector('.ai-history .knowledge-answer-claim')`,'optional chat explanation');
  assert(await ev(`location.pathname==='/knowledge' && !!document.querySelector('.ai-history .knowledge-answer-claim')`));
  assert.equal(requests.filter(r=>r.path==='/api/knowledge/answer').at(-1).data.allowModelExcerpts,true);
  await ev(`document.querySelector('.ai-knowledge-toggle').click();true`);
  await ev(`${assistant}.question='普通问题';${assistant}.send()`);
  assert.deepEqual(requests.filter(r=>r.path==='/api/ai/chat').at(-1).data.messages,[{role:'user',content:'普通问题'}]);
  await ev(`${assistant}.clearChat();${assistant}.close();true`);
  modelConfigured=false;
  await ev(`${assistant}.show()`);
  assert(await ev(`${assistant}.knowledgeOnly && ${assistant}.tab==='chat'`));
  await ev(`${assistant}.question='前缀和是什么';${assistant}.send()`);
  assert.equal(requests.filter(r=>r.path==='/api/knowledge/answer').at(-1).data.allowModelExcerpts,false);
  const answerCount=requests.filter(r=>r.path==='/api/knowledge/answer').length;
  await ev(`document.querySelector('.ai-source-actions button').click();true`);
  assert(await ev(`${assistant}.tab==='settings'`));
  assert.equal(requests.filter(r=>r.path==='/api/knowledge/answer').length,answerCount);
  await ev(`${assistant}.close();true`);
  modelConfigured=true;
  checks.push('Assistant tests saved credentials only on click, distinguishes rejected credentials, shows grounded sources in chat and does not forward source history after opt-out. Published lectures identify their uploader.');
}
const knowledge = vm('Knowledge');
const lookup = () => ev(`${knowledge}.submit()`);
const explain = () => ev(`${knowledge}.explain()`);
const lookupThenExplain = async () => { await lookup(); await explain(); };
assert(await ev(`!document.querySelector('.knowledge-documents input[type=checkbox]')`));
const beforeEmptySelection = requests.filter(r=>r.path==='/api/knowledge/answer').length;
await ev(`${knowledge}.toggleFilter();${knowledge}.question='空选择测试';${knowledge}.submit()`);
assert.equal(requests.filter(r=>r.path==='/api/knowledge/answer').length,beforeEmptySelection);
await ev(`${knowledge}.toggleFilter();${knowledge}.question='怎么求区间和';true`);
modelConfigured=false;
const settingsCount=requests.filter(r=>r.path==='/api/ai/settings').length;
await lookup();
const localRequest = requests.filter(r=>r.path==='/api/knowledge/answer').at(-1).data;
assert.deepEqual(localRequest,{search:{query:'怎么求区间和',topK:5},allowModelExcerpts:false});
assert.equal(requests.filter(r=>r.path==='/api/ai/settings').length,settingsCount);
assert(await ev(`!${knowledge}.result.modelUsed && !${knowledge}.result.content`));
await explain();
assert(await ev(`${knowledge}.modelSettingsError && ${knowledge}.result.items.length===1`));
await ev(`document.querySelector('.knowledge-error button').click();true`);
await wait(`${vm('AiAssistant')}.open && ${vm('AiAssistant')}.tab==='settings' && ${vm('AiAssistant')}.ready`,'optional model settings');
await ev(`${vm('AiAssistant')}.close();true`);
modelConfigured=true;
await ev(`${knowledge}.question='尚未提交的新问题';true`);
await explain();
assert.deepEqual(requests.filter(r=>r.path==='/api/knowledge/answer').at(-1).data,{...localRequest,allowModelExcerpts:true,modelFingerprint:C,evidenceFingerprint:C});
assert(await ev(`!window.knowledgeXss && !document.querySelector('.knowledge-results script')`));
await ev(`${knowledge}.question='怎么求区间和';${knowledge}.result.content='先建立前缀和数组，再用两个位置的前缀值相减。';${knowledge}.result.claims[0].content='先建立前缀和数组。';true`);
await shot('knowledge-desktop');
checks.push('Knowledge questions search all visible material without reading model settings. An explicitly empty filter stays empty. Explanation uses the submitted question and evidence after explicit opt-in.');
assert.equal(await ev(`document.querySelectorAll('.knowledge-answer-claim').length`),2);await ev(`document.querySelector('.knowledge-answer-evidence summary').focus();true`);assert(await ev(`document.activeElement===document.querySelector('.knowledge-answer-evidence summary')`));await cdp('Input.dispatchKeyEvent',{type:'keyDown',key:'Enter',code:'Enter',text:'\r',unmodifiedText:'\r',windowsVirtualKeyCode:13});await cdp('Input.dispatchKeyEvent',{type:'keyUp',key:'Enter',code:'Enter',windowsVirtualKeyCode:13});await wait(`document.querySelector('.knowledge-answer-evidence').open`,'keyboard evidence expansion');assert(await ev(`document.querySelector('.knowledge-answer-evidence blockquote').textContent.includes('两个前缀和之差') && document.querySelector('.knowledge-answer-evidence a').getAttribute('href').startsWith('/knowledge/')`));await ev(`window.scrollTo(0,document.querySelector('.knowledge-results').getBoundingClientRect().top+scrollY-115);true`);await shot('knowledge-answer-evidence-desktop');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';true`);assert(await ev(`document.documentElement.scrollWidth<=innerWidth`));await shot('knowledge-answer-evidence-mobile-dark');await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';window.scrollTo(0,0);true`);checks.push('Each answer paragraph exposes its own exact quote through keyboard-accessible details and local source links; desktop and mobile dark evidence layouts fit without overflow.');
assert(await ev(`!document.querySelector('.knowledge-unanswered')`));
answerMode='partial';await lookupThenExplain();
assert(await ev(`document.querySelector('.knowledge-results h2').textContent==='部分问题的回答' && document.querySelectorAll('.knowledge-answer-claim').length===2 && document.querySelectorAll('.knowledge-unanswered li').length===2 && document.querySelector('.knowledge-unanswered').textContent.includes('数组修改后') && !document.querySelector('.knowledge-unanswered img') && !window.partialQuestionXss`));
await ev(`document.querySelector('.knowledge-unanswered').scrollIntoView({block:'center'});true`);await shot('knowledge-partial-answer-desktop');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';true`);
assert(await ev(`document.documentElement.scrollWidth<=innerWidth && document.querySelector('.knowledge-unanswered').getBoundingClientRect().width<=innerWidth`));await shot('knowledge-partial-answer-mobile-dark');
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';true`);
answerMode='insufficient';await lookupThenExplain();assert(await ev(`document.querySelector('.knowledge-results h2').textContent==='资料依据不足' && !document.querySelector('.knowledge-answer-claim') && document.querySelectorAll('.knowledge-unanswered li').length===2`));
answerMode='complete';await lookupThenExplain();assert(await ev(`document.querySelector('.knowledge-results h2').textContent==='结合资料的回答' && !document.querySelector('.knowledge-unanswered')`));
checks.push('Supported partial answers retain paragraph evidence and list missing subquestions as inert text; complete and wholly unsupported states remain distinct, with desktop/mobile dark layouts fitting the viewport.');
await ev(`${knowledge}.result.claims[0].evidence[0].quote='不属于已检索片段的文字';true`);
assert(await ev(`!document.querySelector('.knowledge-answer-claim') && document.querySelector('.knowledge-answer').textContent.includes('重新检索')`));
answerError=true;await lookupThenExplain();
assert(await ev(`${knowledge}.result.generationFailed && !${knowledge}.result.modelUsed && ${knowledge}.result.items.length===1 && !${knowledge}.result.content && !document.querySelector('.knowledge-answer-claim') && !document.querySelector('.knowledge-unanswered') && document.querySelector('.knowledge-results').textContent.includes('已尝试向你选择的模型发送') && document.querySelector('.knowledge-results').textContent.includes('原文依据无效') && !${knowledge}.error`));
await shot('knowledge-generation-failure-sources');
answerError=false;await lookup();
assert(await ev(`!${knowledge}.result.modelUsed && ${knowledge}.result.items.length===1`));
checks.push('A mismatched source quote is not rendered and a provider/validation error preserves the retrieved sources with an explicit failure notice.');
hold='/api/knowledge/answer';await ev(`void ${knowledge}.explain();true`);await wait(`!!${knowledge}.pending`,'pending explanation');for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);await ev(`${knowledge}.clearResult();true`);await release();assert(await ev(`!${knowledge}.result && !${knowledge}.pending`));
await lookup();
hold='/api/knowledge/answer';await ev(`void ${knowledge}.explain();true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);await actorChange('bob','default_user');await release([{name:'refresh-token',value:'true'},{name:'authorization',value:'old-alice-refreshed'}]);await wait(`${knowledge}.accessReady`,'new owner access');assert(await ev(`localStorage.getItem('token')==='session-bob' && !${knowledge}.result`));checks.push('Resetting the result discards a pending explanation; changing account discards old excerpts and an old refresh header cannot restore the former login.');
hold='hold401=1';await ev(`window.oldSessionResult=${app}.$http.get('/api/knowledge/documents?hold401=1').then(()=>false).catch(e=>e.__CANCEL__===true);true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);await actorChange('charlie','default_user');held[0].result={status:401,msg:'old login expired'};await release([],401);assert(await ev(`window.oldSessionResult`));assert(await ev(`localStorage.getItem('token')==='session-charlie'`));
const epoch=await ev(`${app}.$store.getters.authEpoch`);hold='holdRefresh=1';await ev(`window.refreshResults=Promise.all([${app}.$http.get('/api/knowledge/documents?holdRefresh=1'),${app}.$http.get('/api/knowledge/documents?holdRefresh=1')]).then(r=>r.length);true`);for(let i=0;i<40&&held.length<2;i++)await sleep(50);assert.equal(held.length,2);await release([{name:'refresh-token',value:'true'},{name:'authorization',value:'same-owner-refreshed'}]);assert.equal(await ev('window.refreshResults'),2);assert.equal(await ev(`${app}.$store.getters.authEpoch`),epoch);checks.push('A late 401 cannot log out a newer session; ordinary concurrent token renewals preserve the session and both responses remain valid.');
await route('/knowledge/'+A+'?version=1&heading='+encodeURIComponent('算法基础 / 前缀和'));await wait(`!!(${vm('KnowledgeDocument')} && ${vm('KnowledgeDocument')}.document)`,'original');assert(await ev(`!window.knowledgeXss && !document.querySelector('.knowledge-prose img') && !document.querySelector('.knowledge-prose a[href^="javascript:"]')`));await shot('knowledge-original');await route('/knowledge/'+A+'?version=2');await wait(`${vm('KnowledgeDocument')}.error!==''`,'withdrawn version');assert(await ev(`!${vm('KnowledgeDocument')}.document`));checks.push('Original Markdown is escaped, remote images never load, headings locate actual sections, and a stale version displays an unavailable source instead of cached content.');

await route(searchPage);
await wait(vm('Knowledge') + '?.accessReady', 'citation position result');
const targetQuote = citation().excerpt;
const markdownStart = docs.get(A).versions[0].content.indexOf(targetQuote);
const located = { ...citation(), sourceStart: markdownStart, sourceEnd: markdownStart + targetQuote.length };
await ev(vm('Knowledge') + '.result=' + JSON.stringify({ items: [located], modelUsed: false, content: null }) + ';true');
const positionedLink = await ev('document.querySelector(".knowledge-excerpt .knowledge-original").href');
assert.equal(new URL(positionedLink).searchParams.get('from'), String(markdownStart));
assert(!positionedLink.includes(encodeURIComponent(targetQuote)));
await ev('document.querySelector(".knowledge-excerpt .knowledge-original").click();true');
const markdownFocused = 'document.activeElement.matches("p[data-knowledge-citation-target]")'
  + ' && document.activeElement.textContent === ' + JSON.stringify(targetQuote);
await wait(markdownFocused, 'Markdown citation focuses the matching paragraph');
const citationTimeOrigin = await ev('performance.timeOrigin');
await cdp('Page.reload', { ignoreCache: true });
await wait('performance.timeOrigin !== ' + citationTimeOrigin + ' && (' + markdownFocused + ')',
  'reloaded Markdown citation still focuses the matching paragraph');
await ev('document.activeElement.blur();true');
assert(await ev('getComputedStyle(document.querySelector(".knowledge-prose [data-knowledge-citation-target]")).boxShadow !== "none"'));
await shot('knowledge-positioned-markdown');

const plainDoc = docs.get(B).versions[0];
const plainQuote = '满足单调性，才能使用';
plainDoc.content = '先定义问题 🚀\n\n' + plainDoc.content;
const plainStart = plainDoc.content.indexOf(plainQuote);
await route('/knowledge/' + B + '?version=1&from=' + plainStart + '&to=' + (plainStart + plainQuote.length));
await wait('document.activeElement.matches("mark[data-knowledge-citation-target]")'
  + ' && document.activeElement.textContent === ' + JSON.stringify(plainQuote), 'plain citation marks the exact text');
assert.equal(await ev('document.querySelector(".knowledge-plain").textContent'), plainDoc.content);
await route('/knowledge/' + B + '?version=1&from=0&to=999999');
await wait(vm('KnowledgeDocument') + '?.document?.id === ' + JSON.stringify(B), 'invalid-range original');
assert(!await ev('document.querySelector("[data-knowledge-citation-target]") !== null'));
checks.push('Versioned citation links focus the matching Markdown block across reload, highlight exactly the cited plain text after non-BMP characters, and ignore invalid ranges.');

const MATH='d'.repeat(32),mathHeading='数学讲义 / 前缀和 $S_i$';
const mathContent=['# 数学讲义','','## 前缀和 $S_i$','',String.raw`行内区间和 $S_r-S_{l-1}$，复杂度 \(O(n\log n)\)。`,'','$$',String.raw`\sum_{i=1}^{n}a_i = S_n`,'$$','',String.raw`\[`,String.raw`\begin{pmatrix}1&2\\3&4\end{pmatrix}`,String.raw`\]`,'','代码里的 `$literal$` 保留。','','```cpp',String.raw`cost = "$not_math$"; // \(literal\)`,'```','','$$'+Array(35).fill('a_i').join('+')+'$$','',String.raw`$\href{javascript:alert(1)}{blocked}$ $\includegraphics{https://private-leak.invalid/math-image}$`,'',String.raw`$\unknown{<img src=x onerror="window.mathXss=1">}$`,'',String.raw`后续正常公式 $a+b$。`].join('\n');
docs.set(MATH,{id:MATH,title:'公式与代码原文',visibility:'PUBLIC',revision:1,latestVersion:1,publishedVersion:1,versions:[{version:1,title:'公式与代码原文',format:'markdown',state:'INDEXED',jobState:'DONE',content:mathContent}]});
await route('/knowledge/'+MATH+'?version=1&heading='+encodeURIComponent(mathHeading));await wait(`!!(${vm('KnowledgeDocument')} && ${vm('KnowledgeDocument')}.document?.id===${JSON.stringify(MATH)})`,'math original');
assert(await ev(`document.querySelectorAll('.knowledge-prose .katex').length>=6`),'Inline/display math in all four delimiter styles must render');
assert(await ev(`document.querySelector('.knowledge-prose pre code').textContent===${JSON.stringify(String.raw`cost = "$not_math$"; // \(literal\)`+'\n')} && !document.querySelector('.knowledge-prose pre .katex') && !document.querySelector('.knowledge-prose code .katex')`));
assert(await ev(`!window.mathXss && !document.querySelector('.knowledge-prose img,.knowledge-prose a,.knowledge-prose [onerror]')`));
const shortMath=await ev(`Array.from(document.querySelectorAll('.knowledge-math-inline')).filter(el=>el.scrollWidth<200).map(el=>({html:el.innerHTML.slice(-180),width:el.clientWidth,scrollWidth:el.scrollWidth,height:el.clientHeight,scrollHeight:el.scrollHeight,padding:getComputedStyle(el).padding}))`);assert(shortMath.every(el=>el.scrollWidth<=el.width+1),'Short inline formulas must not gain a spurious scrollbar: '+JSON.stringify(shortMath));
assert(await ev(`document.querySelector('h2[data-knowledge-heading="前缀和 $S_i$"]').style.scrollMarginTop==='120px'`),'Citation heading must retain its raw source identity after typesetting');await shot('knowledge-math-original-desktop');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';window.scrollTo(0,0);true`);await shot('knowledge-math-original-mobile-dark');assert(await ev('document.documentElement.scrollWidth<=innerWidth+2'));
assert(await ev(`Array.from(document.querySelectorAll('.knowledge-math-display')).some(el=>el.scrollWidth>el.clientWidth+10)`),'Wide math must scroll inside its own card');
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';true`);
checks.push('Knowledge math renders inline and display delimiters, preserves code literally, blocks formula links/images/HTML and locates source headings containing math; desktop and mobile dark layouts stay contained.');
docs.get(MATH).versions[0].format='text';await route('/knowledge/'+MATH+'?version=1');await wait(`!!document.querySelector('.knowledge-plain')`,'literal text with math delimiters');assert(await ev(`document.querySelector('.knowledge-plain').textContent===${JSON.stringify(mathContent)}&&!document.querySelector('.knowledge-plain .katex,.knowledge-plain img')`));checks.push('TXT containing formula delimiters and HTML keeps its exact literal body; PDF continues to use physical-page plain text.');
await route(searchPage);await wait(`!!${vm('Knowledge')}&&${vm('Knowledge')}.accessReady`,'math answer');const mathQuote=String.raw`原文公式 $S_r-S_{l-1}$ <img src=x onerror="window.mathXss=2">`,mathCitation={...citation(),documentId:MATH,headingPath:mathHeading,excerpt:mathQuote};await ev(`${vm('Knowledge')}.result=${JSON.stringify({items:[mathCitation],modelUsed:true,answerable:true,content:'区间和。',citations:[mathCitation],claims:[{content:String.raw`区间和用 $S_r-S_{l-1}$ 计算。`,evidence:[{citationId:'K1',quote:mathQuote}]}]})};true`);await wait(`!!document.querySelector('.knowledge-answer-claim .katex')`,'math answer typeset');await ev(`document.querySelector('.knowledge-answer-evidence summary').click();true`);assert(await ev(`document.querySelector('.knowledge-answer-evidence blockquote p').textContent===${JSON.stringify(mathQuote)}&&!document.querySelector('.knowledge-answer-evidence .katex,.knowledge-answer-evidence img')&&!window.mathXss`));await shot('knowledge-math-answer-desktop');checks.push('A controlled answer typesets math in the paragraph body while its expandable continuous source quote stays exact plain text; no model is called.');
const legacyMarkdown='$x^2$ and `$literal$`',legacyHtml=String.raw`<p>\(y+1\)</p><code>$literal$</code>`;
assert(await ev(`(function(app){const block=document.createElement('div');block.innerHTML=app.$markDown.render(${JSON.stringify(legacyMarkdown)});const parsed=block.querySelectorAll('.katex').length;const plain=document.createElement('div');plain.innerHTML=${JSON.stringify(legacyHtml)};app.$options.directives.katex.bind(plain,{});return parsed===1&&!!plain.querySelector('.katex')&&plain.querySelector('code').textContent==='$literal$'&&!plain.querySelector('code .katex');})(${app})`));checks.push('Existing OJ/editor Markdown math plugin and the global auto-render directive still render formulas with the upgraded shared KaTeX and leave code untouched.');
assert(await ev(`(async function(app){
  if(window.katex.version!=='0.18.2')return false;
  const matches=app.$router.resolve({name:'admin-create-problem'}).route.matched,loader=matches[matches.length-1].components.default;
  const loaded=typeof loader==='function'?await loader():loader,problem=loaded.default||loaded,editorModule=await problem.components.Editor();
  const Vue=app.$options._base,editor=new (Vue.extend(editorModule.default||editorModule))({parent:app,propsData:{value:${JSON.stringify(legacyMarkdown)}}});
  const vnode=editor._render().children.find(child=>child.componentOptions),props=vnode.componentOptions.propsData;
  if(!props.externalLink||props.externalLink.katex_js!==false||props.externalLink.katex_css!==false){editor.$destroy();return false;}
  const md=new vnode.componentOptions.Ctor({parent:app,propsData:{...props,externalLink:{...props.externalLink,markdown_css:false,hljs_js:false,hljs_css:false,hljs_lang:false}}});
  md.$mount();md.iRender(true);await Vue.nextTick();const ok=md.$el.querySelectorAll('.v-note-show .katex').length===1&&md.$el.querySelector('.v-note-edit textarea').value===${JSON.stringify(legacyMarkdown)};
  md.$destroy();editor.$destroy();return ok;
})(${app})`));checks.push('Actual admin Editor render disables both obsolete KaTeX CDN resources; its actual mavon preview renders a formula and literal code with the bundled browser global, with unrelated CDN loads disabled only in this isolated probe.');
docs.delete(MATH);
blocked=true;await route(searchPage);await wait(`!!(${vm('Knowledge')} && ${vm('Knowledge')}.contestBlocked)`,'contest blocked');assert(await ev(`!document.querySelector('.knowledge-query') && !${vm('Knowledge')}.result`));blocked=false;await ev(`${vm('Knowledge')}.loadKnowledgeAccess()`);await wait(`${vm('Knowledge')}.documents.length===2`,'contest restored');
directoryDenied=true;await ev(`${vm('Knowledge')}.loadDirectory()`);assert(await ev(`!!${vm('Knowledge')}.accessError && !${vm('Knowledge')}.accessReady`));const policyCalls=requests.filter(r=>r.path==='/api/ai/settings').length;await sleep(16000);assert.equal(requests.filter(r=>r.path==='/api/ai/settings').length,policyCalls);directoryDenied=false;await ev(`${vm('Knowledge')}.loadKnowledgeAccess()`);await wait(`${vm('Knowledge')}.documents.length===2`,'manual permission retry');checks.push('A server permission error clears sources and stops automatic retry notifications; the explicit retry restores access after permission recovery.');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';true`);await sleep(200);assert(await ev(`document.documentElement.scrollWidth<=innerWidth`));await shot('knowledge-mobile-dark');checks.push('Server-reported contest restriction removes the query/results; access restoration reloads sources. Mobile dark layout has no horizontal overflow.');
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';true`);await actorChange('teacher','root');await route('/admin/knowledge');await wait(`!!(${vm('KnowledgeAdmin')} && ${vm('KnowledgeAdmin')}.items.length)`,'admin list');await ev(`${vm('KnowledgeAdmin')}.newDocument()`);await ev(`${vm('KnowledgeAdmin')}.form.title='图的遍历讲义';${vm('KnowledgeAdmin')}.form.content=${JSON.stringify("# 图的遍历\n\n用队列实现广度优先遍历。")};true`);
await ev(`void ${app}.$router.push('/knowledge');true`);await wait(`!!document.querySelector('.el-message-box__wrapper')`,'discard confirmation');await ev(`document.querySelector('.el-message-box__btns .el-button').click();true`);await sleep(150);assert(await ev(`${app}.$route.path==='/admin/knowledge' && ${vm('KnowledgeAdmin')}.form.content.includes('广度优先')`));await ev(`${vm('KnowledgeAdmin')}.save()`);assert(await ev(`!${vm('KnowledgeAdmin')}.dirty && ${vm('KnowledgeAdmin')}.detail.publishedVersion===null`));const created=docs.get('d'.repeat(32));created.versions[0].state='INDEXED';created.versions[0].jobState='DONE';await ev(`${vm('KnowledgeAdmin')}.refreshDetail()`);await ev(`void ${vm('KnowledgeAdmin')}.command('publish',{version:1},'发布选中的版本？');true`);await wait(`!!document.querySelector('.el-message-box__wrapper')`,'publish confirmation');await ev(`document.querySelector('.el-message-box__btns .el-button--primary').click();true`);await wait(`${vm('KnowledgeAdmin')}.detail.publishedVersion===1`,'published');await shot('knowledge-admin-desktop');checks.push('Admin editor protects unsaved text, preserves a cancelled navigation, saves an unpublished queued version, and publishes only an explicitly selected indexed version.');
hold='/api/admin/knowledge/documents/'+'d'.repeat(32);await ev(`void ${vm('KnowledgeAdmin')}.refreshDetail();true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);await ev(`${vm('KnowledgeAdmin')}.openDocument(${JSON.stringify(B)})`);await release();assert(await ev(`${vm('KnowledgeAdmin')}.selectedId===${JSON.stringify(B)} && ${vm('KnowledgeAdmin')}.detail.id===${JSON.stringify(B)}`));
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';true`);await sleep(200);assert(await ev('document.documentElement.scrollWidth<=innerWidth'));await shot('knowledge-admin-mobile-dark');await actorChange('limited','problem_admin');assert(await ev(`!${vm('KnowledgeAdmin')}.canMaintain && !${vm('KnowledgeAdmin')}.formOpen`));await route('/admin/dashboard');await route('/admin/knowledge');await wait(`${app}.$route.path!=='/admin/knowledge'`,'role route denial');checks.push('A late poll cannot overwrite another selected document; the admin editor fits mobile dark mode, clears after role/account change, and problem administrators cannot enter the maintenance route.');
await actorChange('teacher','root');await route('/admin/knowledge');await wait(`!!${vm('KnowledgeAdmin')}`,'PDF editor');await ev(`${vm('KnowledgeAdmin')}.newDocument()`);
await ev(`${vm('KnowledgeAdmin')}.importFile({target:{files:[new File(['%PDF-ui-binary-fixture\\n'],${JSON.stringify(pdfSource.name)},{type:'application/pdf'})],value:'x'}})`);
assert(await ev(`${vm('KnowledgeAdmin')}.dirty && !!${vm('KnowledgeAdmin')}.pdfFile && !${vm('KnowledgeAdmin')}.form.content && ${vm('KnowledgeAdmin')}.hasBody`));
assert(await ev(`!${vm('KnowledgeAdmin')}.form.ocr`));await ev(`document.querySelector('.knowledge-source-panel input[type="checkbox"]').click();true`);assert(await ev(`${vm('KnowledgeAdmin')}.form.ocr && document.querySelector('.knowledge-source-panel').textContent.includes('对照原件校订')`));
await ev(`${vm('KnowledgeAdmin')}.save()`);assert(await ev(`!${vm('KnowledgeAdmin')}.pdfFile && !${vm('KnowledgeAdmin')}.dirty && ${vm('KnowledgeAdmin')}.form.sourceVersion===1 && document.querySelectorAll('.knowledge-ocr-review textarea').length===3`));
assert(await ev(`${vm('KnowledgeAdmin')}.form.ocr && document.querySelector('.knowledge-source-panel').textContent.includes('本地 OCR 识别')`));
await ev(`window.pdfPreviewRevoked=[];window.originalPdfRevoke=URL.revokeObjectURL;URL.revokeObjectURL=function(u){window.pdfPreviewRevoked.push(u);return window.originalPdfRevoke.call(URL,u);};document.querySelector('[data-pdf-edit-page="3"] button').click();true`);
await wait(`!!${vm('KnowledgePdfPreview')}.url`,'admin PDF preview');
assert(await ev(`${vm('KnowledgeAdmin')}.pdfReviewPage===3 && document.querySelector('.pdf-preview-frame').src.endsWith('#navpanes=0&page=3&zoom=page-width') && !${vm('KnowledgeAdmin')}.dirty`));
const adminUrl=await ev(`${vm('KnowledgePdfPreview')}.url`),readsBeforePage=requests.filter(r=>r.path.endsWith('/original')).length;
await ev(`window.previousPdfFrame=document.querySelector('.pdf-preview-frame');document.querySelector('[aria-label="上一页原件"]').click();true`);
assert(await ev(`${vm('KnowledgeAdmin')}.pdfReviewPage===2 && ${vm('KnowledgeAdmin')}.pdfPages[1]==='' && document.querySelector('.pdf-preview-frame').src.endsWith('#navpanes=0&page=2&zoom=page-width')`));
assert.equal(requests.filter(r=>r.path.endsWith('/original')).length,readsBeforePage);
assert(await ev(`window.previousPdfFrame!==document.querySelector('.pdf-preview-frame') && ${vm('KnowledgePdfPreview')}.url===${JSON.stringify(adminUrl)}`));
await cdp('Emulation.setDeviceMetricsOverride',{width:1600,height:1000,deviceScaleFactor:1,mobile:false});await ev(`document.querySelector('.pdf-preview-heading').scrollIntoView({block:'start'});true`);await shot('knowledge-pdf-comparison-admin');
await ev(`${vm('KnowledgePdfPreview')}.close()`);assert(await ev(`window.pdfPreviewRevoked.includes(${JSON.stringify(adminUrl)})&&!document.querySelector('.pdf-preview-frame')`));
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
checks.push('Admin opens the selected physical PDF page beside the editor, page changes reuse one protected Blob, blank page 2 stays numbered, and closing releases the URL without changing saved text.');
checks.push('OCR starts unchecked, actual checkbox selects whole-page local recognition, raw upload carries ocr=true, and the saved immutable version displays its OCR provenance.');
await ev(`${vm('KnowledgeAdmin')}.form.title='中文讲义（修订标题）';${vm('KnowledgeAdmin')}.save()`);assert(await ev(`${vm('KnowledgeAdmin')}.selectedVersion===2 && ${vm('KnowledgeAdmin')}.form.content===${JSON.stringify(pdfContent)}`));
await ev(`(function(t){t.value+='\\n管理员校订';t.dispatchEvent(new Event('input',{bubbles:true}));})(document.querySelector('.knowledge-ocr-review textarea'));true`);assert(await ev(`${vm('KnowledgeAdmin')}.form.reviewedPdf && !${vm('KnowledgeAdmin')}.form.reviewedOcr && ${vm('KnowledgeAdmin')}.dirty && ${vm('KnowledgeAdmin')}.pdfPages.length===3`));await ev(`${vm('KnowledgeAdmin')}.save()`);assert(await ev(`${vm('KnowledgeAdmin')}.selectedVersion===3 && ${vm('KnowledgeAdmin')}.sourceInfo.extractionMode==='OCR_REVIEWED' && !${vm('KnowledgeAdmin')}.dirty`));assert.equal(docs.get(PDF).versions[0].content,pdfContent);checks.push('Actual per-page OCR correction inputs preserve page count, send an explicit reviewedPdf command, create a separate labelled version, and leave the original extraction intact. Metadata-only edits omit browser text.');
await ev(`document.documentElement.dataset.theme='dark';document.querySelector('.knowledge-source-panel').scrollIntoView({block:'start'});true`);await shot('knowledge-pdf-admin-mobile-dark');assert.equal(await ev(`getComputedStyle(document.documentElement).getPropertyValue('--page').trim()`),'#101f29');
docs.get(PDF).publishedVersion=3;await actorChange('pdf-reader','default_user');await route('/knowledge/'+PDF+'?version=3&page=3');await wait(`!!(${vm('KnowledgeDocument')}&&${vm('KnowledgeDocument')}.document)`,'PDF original');
await ev(`${app}.$router.push({name:'KnowledgeDocument',params:{documentID:${JSON.stringify(PDF)}},query:{version:3,page:1}}).then(()=>true)`);await wait(`document.querySelector('.pdf-preview-frame')?.src.includes('page=1')`,'numeric citation page 1');
await ev(`${app}.$router.push({name:'KnowledgeDocument',params:{documentID:${JSON.stringify(PDF)}},query:{version:3,page:3}}).then(()=>true)`);await wait(`document.querySelector('.pdf-preview-frame')?.src.includes('page=3')`,'numeric citation page 3');
assert(await ev(`!document.querySelector('.pdf-text').open && !document.querySelector('[data-pdf-page]')`));
await ev(`document.querySelector('.pdf-text summary').click();true`);await wait(`document.activeElement.dataset.pdfPage==='3'`,'extracted text opens at citation');
assert(await ev(`document.querySelectorAll('[data-pdf-page]').length===3 && !document.querySelector('[data-pdf-page="3"] h1') && document.querySelector('[data-pdf-page="2"]').textContent.includes('没有可提取文字')`));
await ev(`document.querySelector('.pdf-text').open=false;document.documentElement.dataset.theme='dark';window.scrollTo(0,0);true`);
assert(await ev('document.documentElement.scrollWidth<=innerWidth'));await shot('knowledge-pdf-reader-mobile-dark');assert.equal(await ev(`getComputedStyle(document.documentElement).getPropertyValue('--page').trim()`),'#101f29');

await wait(`!!${vm('KnowledgePdfPreview')}.url`,'reader PDF page 3');
assert(await ev(`${vm('KnowledgeDocument')}.pdfPage===3 && document.querySelector('.pdf-preview-frame').src.endsWith('#navpanes=0&page=3&zoom=page-width') && document.documentElement.scrollWidth<=innerWidth`));
await shot('knowledge-pdf-comparison-reader-mobile');
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';window.scrollTo(0,0);true`);await shot('knowledge-pdf-comparison-reader');
const readerUrl=await ev(`${vm('KnowledgePdfPreview')}.url`);blocked=true;await ev(`${vm('KnowledgeDocument')}.loadKnowledgeAccess()`);
assert(await ev(`!document.querySelector('.pdf-preview-frame') && window.pdfPreviewRevoked.includes(${JSON.stringify(readerUrl)})`));
blocked=false;pdfDownloadDenied=true;await ev(`${vm('KnowledgeDocument')}.loadKnowledgeAccess()`);
await wait(`!!${vm('KnowledgePdfPreview')}?.error`,'restored reader handles preview permission failure');
assert(await ev(`!document.querySelector('.pdf-preview-frame') && ${vm('KnowledgePdfPreview')}.error.includes('已撤回')`));pdfDownloadDenied=false;
await ev(`${vm('KnowledgePdfPreview')}.load()`);await wait(`!!${vm('KnowledgePdfPreview')}.url`,'retry PDF preview');
await ev(`window.previousPdf=${vm('KnowledgePdfPreview')};window.previousPdf.close();true`);hold='/original';await ev(`void window.previousPdf.open();true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);
await actorChange('pdf-preview-new-reader','default_user');await release();await wait(`!!${vm('KnowledgePdfPreview')}?.url`,'own PDF after account change');
assert(await ev(`!window.previousPdf.url && ${vm('KnowledgePdfPreview')}!==window.previousPdf`));
checks.push('Reader citation page opens the same original page on desktop/mobile; contest restriction releases it, errors allow retry, and a late original from an older account cannot create a preview.');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
await ev(`window.pdfDownloads=[];document.addEventListener('click',e=>{if(e.target.tagName==='A'&&e.target.download){e.preventDefault();window.pdfDownloads.push(e.target.download);}},true);true`);
await ev(`${vm('KnowledgeDocument')}.downloadOriginal()`);assert.deepEqual(await ev('window.pdfDownloads'),[pdfSource.name]);
pdfDownloadDenied=true;await ev(`${vm('KnowledgeDocument')}.downloadOriginal()`);assert(await ev(`${vm('KnowledgeDocument')}.downloadError.includes('已撤回') && window.pdfDownloads.length===1`));pdfDownloadDenied=false;
hold='/original';await ev(`void ${vm('KnowledgeDocument')}.downloadOriginal();true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);await actorChange('pdf-next','default_user');await release();assert.equal((await ev('window.pdfDownloads')).length,1);
checks.push('PDF reader preserves empty physical pages, focuses a page-3 citation, treats # as literal text, fits mobile dark mode, downloads only validated PDF blobs, displays JSON blob permission errors, and discards an old-account download.');
const nativeDoc=docs.get(PDF);nativeDoc.latestVersion=4;nativeDoc.revision++;nativeDoc.versions.push({...nativeDoc.versions[0],version:4,source:{...pdfSource,extractionMode:'NATIVE'}});
await actorChange('teacher','root');await route('/admin/knowledge');await wait(`!!${vm('KnowledgeAdmin')}`,'native PDF editor');await ev(`${vm('KnowledgeAdmin')}.openDocument(${JSON.stringify(PDF)},4)`);
assert(await ev(`${vm('KnowledgeAdmin')}.canReviewPdf && !${vm('KnowledgeAdmin')}.form.ocr && !${vm('KnowledgeAdmin')}.form.reviewedPdf && document.querySelectorAll('.knowledge-ocr-review textarea').length===3`));
const nativeBefore=await ev(`${vm('KnowledgeAdmin')}.form.content`);await ev(`${vm('KnowledgeAdmin')}.updatePdfPage(0,'invalid\\fpage');true`);assert(await ev(`${vm('KnowledgeAdmin')}.form.content===${JSON.stringify(nativeBefore)} && ${vm('KnowledgeAdmin')}.error.includes('换页符')`));
await ev(`(function(t){t.value+='\\n区间公式 S[r]-S[l-1]';t.dispatchEvent(new Event('input',{bubbles:true}));})(document.querySelector('.knowledge-ocr-review textarea'));true`);assert(await ev(`${vm('KnowledgeAdmin')}.form.reviewedPdf && ${vm('KnowledgeAdmin')}.dirty`));await ev(`${vm('KnowledgeAdmin')}.save()`);
assert(await ev(`${vm('KnowledgeAdmin')}.selectedVersion===5 && ${vm('KnowledgeAdmin')}.sourceInfo.extractionMode==='NATIVE_REVIEWED' && ${vm('KnowledgeAdmin')}.detail.publishedVersion===3 && document.querySelector('.knowledge-source-panel').textContent.includes('原有文字 · 管理员校订')`));
assert.equal(nativeDoc.versions.find(v=>v.version===4).content,pdfContent);const nativeCorrected=nativeDoc.versions.find(v=>v.version===5).content;
await ev(`${vm('KnowledgeAdmin')}.form.title='原生 PDF 校订后的标题';${vm('KnowledgeAdmin')}.save()`);assert.equal(nativeDoc.versions.find(v=>v.version===6).content,nativeCorrected);assert(await ev(`!${vm('KnowledgeAdmin')}.form.reviewedPdf && ${vm('KnowledgeAdmin')}.sourceInfo.extractionMode==='NATIVE_REVIEWED'`));
await ev(`document.documentElement.dataset.theme='dark';document.querySelector('.knowledge-source-panel').scrollIntoView({block:'start'});true`);assert.equal(await ev(`getComputedStyle(document.documentElement).getPropertyValue('--page').trim()`),'#101f29');await shot('knowledge-native-pdf-admin-mobile-dark');
nativeDoc.publishedVersion=6;await actorChange('native-reader','default_user');await route('/knowledge/'+PDF+'?version=6&page=1');await wait(`document.querySelector('.pdf-preview-frame')?.src.includes('page=1')`,'reviewed native reader');
await ev(`document.querySelector('.pdf-text summary').click();true`);await wait(`!!document.querySelector('[data-pdf-page="1"]')`,'reviewed native text');
assert(await ev(`document.querySelector('.pdf-text').textContent.includes('原有文字 · 管理员校订') && document.querySelector('[data-pdf-page="1"]').textContent.includes('S[r]-S[l-1]')`));
await ev(`document.documentElement.dataset.theme='dark';window.scrollTo(0,0);true`);assert.equal(await ev(`getComputedStyle(document.documentElement).getPropertyValue('--page').trim()`),'#101f29');await shot('knowledge-native-pdf-reader-mobile-dark');checks.push('Native PDF exposes the same physical-page inputs, rejects embedded page breaks, explicitly sends reviewedPdf, preserves the old extraction/publication, retains NATIVE_REVIEWED on metadata edits without browser text, and labels the reviewed source for readers in verified mobile dark mode.');
if(process.env.HOJ_PDF_BOOK_BROWSER_FIXTURE){
  const bookContent=fs.readFileSync(process.env.HOJ_PDF_BOOK_BROWSER_FIXTURE,'utf8'),bookPages=bookContent.split('\n\f\n');assert.equal(bookPages.length,178);assert(Array.from(bookContent).length>200000);
  nativeDoc.latestVersion=7;nativeDoc.revision++;nativeDoc.versions.push({...nativeDoc.versions[0],version:7,title:'整本 PDF 校订容量验证',content:bookContent,source:{...pdfSource,pages:178,emptyPages:[],extractionMode:'NATIVE'}});
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await actorChange('teacher','root');await route('/admin/knowledge');await wait(`!!${vm('KnowledgeAdmin')}`,'whole-book editor');await ev(`${vm('KnowledgeAdmin')}.openDocument(${JSON.stringify(PDF)},7)`);
  await wait(`document.querySelectorAll('.knowledge-ocr-review textarea').length===10`,'first ten physical pages of the whole book');assert(await ev(`${vm('KnowledgeAdmin')}.contentLength===221894 && ${vm('KnowledgeAdmin')}.pdfPages[6].includes('if(x % i == 0)')`));
  await ev(`(()=>{const t=document.querySelectorAll('.knowledge-ocr-review textarea')[6];t.value+='\\n管理员对照原件校订公式';t.dispatchEvent(new Event('input',{bubbles:true}));t.scrollIntoView({block:'center'});return true;})()`);assert(await ev(`${vm('KnowledgeAdmin')}.form.reviewedPdf && ${vm('KnowledgeAdmin')}.pdfPages.length===178 && ${vm('KnowledgeAdmin')}.pdfPages[6].endsWith('管理员对照原件校订公式')`));
  await ev(`document.documentElement.dataset.theme='light';true`);await shot('knowledge-native-book-editor-desktop');
  await ev(`void ${vm('KnowledgeAdmin')}.closeEditor();true`);await wait(`!!document.querySelector('.el-message-box__wrapper')`,'discard whole-book draft');await ev(`document.querySelector('.el-message-box__btns .el-button--primary').click();true`);await wait(`!${vm('KnowledgeAdmin')}.formOpen`,'whole-book draft discarded');assert.equal(nativeDoc.versions.find(v=>v.version===7).content,bookContent);assert.equal(nativeDoc.latestVersion,7);
  checks.push('Controlled large-editor verification loads all 178 actual physical-page texts (221894 code points), edits page 7 through a real input event without changing page count, and discards the draft without saving a version. This is UI capacity evidence, not another real full-book embedding run.');
}
if(process.env.HOJ_VIDEO_BROWSER_FIXTURE){
videoReady=true;
docs.set(VIDEO,{id:VIDEO,title:'算法课堂：前缀和与最短路',visibility:'PUBLIC',revision:2,latestVersion:1,publishedVersion:1,versions:[{version:1,title:'算法课堂：前缀和与最短路',format:'video',state:'INDEXED',jobState:'DONE',attempts:1,content:JSON.stringify(videoTimeline),source:videoSource}]});
videoTasks.set(VIDEO_TASK,{id:VIDEO_TASK,title:'算法课堂：前缀和与最短路',visibility:'PUBLIC',state:'READY',stage:'TRANSCRIBE',revision:5,sourceName:videoSource.name,byteLength:videoBytes.length,durationMs:80000,processedMs:80000,language:'zh',targetDocumentId:null,expectedRevision:null,content:JSON.stringify(videoTimeline)});
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';true`);await actorChange('video-teacher','root');await route('/admin/knowledge');await wait(`!!${vm('KnowledgeAdmin')}&&${vm('KnowledgeAdmin')}.videoConfigured`,'video capability');
await ev(`Array.from(document.querySelectorAll('button')).find(b=>b.textContent.trim()==='视频资料').click();true`);await wait(`!!${vm('KnowledgeVideoImports')}&&${vm('KnowledgeVideoImports')}.tasks.length===1`,'video task list');await ev(`${vm('KnowledgeVideoImports')}.select(${JSON.stringify(VIDEO_TASK)})`);
assert(await ev(`document.querySelectorAll('.video-caption').length===50&&${vm('KnowledgeVideo')}.timeline.segments.length===85&&!document.querySelector('.video-captions img')&&!window.videoXss`));
await ev(`(function(t){t.value='';t.dispatchEvent(new Event('input',{bubbles:true}));})(document.querySelector('.video-caption textarea'));true`);await ev(`${vm('KnowledgeVideoImports')}.save()`);assert(await ev(`${vm('KnowledgeVideoImports')}.error.length>0&&${vm('KnowledgeVideoImports')}.selected.state==='READY'`));
await ev(`(function(t){t.value='管理员校订：前缀和用于静态区间求和。';t.dispatchEvent(new Event('input',{bubbles:true}));})(document.querySelector('.video-caption textarea'));true`);assert(await ev(`${vm('KnowledgeVideoImports')}.reviewed&&${vm('KnowledgeVideoImports')}.hasUnsavedAuthoring()&&!${vm('KnowledgeVideoImports')}.error`));await shot('knowledge-video-admin-review-desktop');
await ev(`${vm('KnowledgeVideoImports')}.save()`);assert(await ev(`${vm('KnowledgeVideoImports')}.selected.state==='SAVED'&&!${vm('KnowledgeVideoImports')}.hasUnsavedAuthoring()`));assert.equal(docs.get(VIDEO).publishedVersion,1);assert.equal(videoTasks.get(VIDEO_TASK).content,JSON.stringify(videoTimeline));
await ev(`Array.from(document.querySelectorAll('.video-task-actions button')).find(b=>b.textContent.includes('查看已保存资料')).click();true`);await wait(`!!${vm('KnowledgeAdmin')}.sourceInfo&&${vm('KnowledgeAdmin')}.selectedVersion===2`,'saved video version');assert(await ev(`${vm('KnowledgeAdmin')}.hasBody&&${vm('KnowledgeAdmin')}.form.sourceVersion===2`));
await ev(`${vm('KnowledgeAdmin')}.form.title='算法课堂（修订标题）';${vm('KnowledgeAdmin')}.save()`);assert(await ev(`${vm('KnowledgeAdmin')}.selectedVersion===3&&${vm('KnowledgeAdmin')}.sourceInfo.extractionMode==='ASR_REVIEWED'`));checks.push('Video task UI paginates 85 captions, escapes source HTML, permits temporary empty edits but rejects saving them, explicitly labels corrected immutable snapshots, preserves original ASR and publication, and reuses server captions for metadata-only edits.');
await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});await ev(`document.documentElement.dataset.theme='dark';document.querySelector('.video-imports').scrollIntoView({block:'start'});true`);assert(await ev('document.documentElement.scrollWidth<=innerWidth'));await shot('knowledge-video-admin-mobile-dark');
const fixtureFile=`new File([Uint8Array.from(atob(${JSON.stringify(videoBytes.toString('base64'))}),c=>c.charCodeAt(0))],${JSON.stringify(videoSource.name)},{type:'video/mp4'})`;
await ev(`${vm('KnowledgeVideoImports')}.chooseFile({target:{files:[${fixtureFile}],value:'x'}});true`);await ev(`${vm('KnowledgeVideoImports')}.uploadTitle='新视频演示';${vm('KnowledgeVideoImports')}.upload()`);assert(await ev(`${vm('KnowledgeVideoImports')}.selected.id===${JSON.stringify(VIDEO_UPLOAD)}&&${vm('KnowledgeVideoImports')}.selected.state==='QUEUED'&&!${vm('KnowledgeVideoImports')}.file`));checks.push('Raw video upload sends a file with separate metadata, then clears the local file and shows the durable queued task; no browser transcript is submitted as extraction output.');
docs.get(VIDEO).publishedVersion=2;await actorChange('video-student','default_user');await route(searchPage);await wait(`!!${vm('Knowledge')}.documents.length`,'video citation search');const videoCitation={...citation(),documentId:VIDEO,version:2,title:'算法课堂：前缀和与最短路',headingPath:'00:01:05.500–00:01:10.000',excerpt:'Dijkstra 要求边权非负。',startMs:65500,endMs:70000};await ev(`${vm('Knowledge')}.result=${JSON.stringify({items:[videoCitation],modelUsed:true,answerable:true,content:'使用前检查边权。',citations:[videoCitation],claims:[{content:'使用前检查边权。',evidence:[{citationId:'K1',quote:'Dijkstra 要求边权非负。'}]}]})};true`);await ev(`document.querySelector('.knowledge-answer-evidence summary').click();document.querySelector('.knowledge-answer-evidence a').click();true`);await wait(`!!(${vm('KnowledgeVideo')})&&${vm('KnowledgeVideo')}.page===2`,'video timestamp caption page');assert(await ev(`${app}.$route.query.t===65.5 && ${vm('KnowledgeVideo')}.seekAt===65.5&&document.querySelectorAll('.video-caption').length===35&&!document.querySelector('.video-captions img')`));checks.push('A paragraph evidence link carries the server-verified video start time into the actual reader route, instead of opening at zero.');
await ev(`${vm('KnowledgeVideo')}.openVideo()`);await wait(`!!document.querySelector('video')&&document.querySelector('video').readyState>=1`,'actual local media metadata');assert(await ev(`Math.abs(document.querySelector('video').currentTime-65.5)<0.2&&!document.querySelector('video').src.includes('token')`));await ev(`document.documentElement.dataset.theme='dark';true`);assert.equal(await ev(`getComputedStyle(document.documentElement).getPropertyValue('--page').trim()`),'#101f29');await shot('knowledge-video-reader-mobile-dark');
await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});await ev(`document.documentElement.dataset.theme='light';window.scrollTo(0,0);true`);await shot('knowledge-video-reader-desktop');checks.push('Reader renders source-labelled video and 50-item caption pages, opens actual synthetic H.264/AAC bytes, seeks the citation to 65.5 seconds, and fits desktop/mobile dark mode without token URLs or rendered transcript HTML.');
const beforeVideoReads=requests.filter(r=>r.path.endsWith('/video')&&r.method==='GET').length;hold='/video/access';await ev(`void ${vm('KnowledgeVideo')}.openVideo();true`);for(let i=0;i<40&&!held.length;i++)await sleep(50);assert(held.length);await actorChange('video-student','default_user');await release();await wait(`!!(${vm('KnowledgeVideo')})&&!${vm('KnowledgeVideo')}.mediaUrl`,'same-UID session reset');assert.equal(requests.filter(r=>r.path.endsWith('/video')&&r.method==='GET').length,beforeVideoReads);
blocked=true;await ev(`${vm('KnowledgeDocument')}.loadKnowledgeAccess()`);assert(await ev(`!${vm('KnowledgeDocument')}.document&&!document.querySelector('video')`));checks.push('A delayed grant from the previous login epoch cannot attach media to a new session; contest access change removes the original and player. Backend authorization is verified separately by actual Shiro, session, and source tests.');
}
{
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});
  await actorChange('teacher','root');await route('/admin/knowledge');
  const editor=vm('KnowledgeAdmin'),link=vm('KnowledgeVideoLink');
  await wait(`!!${editor} && ${editor}.canMaintain`,'admin lecture import');
  await ev(`${editor}.newDocument()`);
  await ev(`[...document.querySelectorAll('.knowledge-editor-options button')].find(b=>b.textContent.includes('视频链接转讲义')).click();true`);
  await wait(`!!${link}`,'Bilibili import');
  await ev(`${link}.url='https://www.bilibili.com/video/BV1UG4y1B7ur?t=7.6';${link}.file=new File(['1\\n00:00:01,000 --> 00:00:04,000\\n原始字幕。'], '课程.srt');${link}.generate()`);
  await wait(`${editor}.form.format==='markdown' && ${editor}.form.content.includes('原始字幕。')`,'editable lecture');
  assert(await ev(`${editor}.dirty && ${editor}.form.content.includes('BV1UG4y1B7ur') && ${editor}.form.visibility==='ADMIN'`));
  assert(await ev(`!!document.querySelector('.admin-account-trigger') && [...document.querySelectorAll('.el-dropdown-menu__item')].some(i=>i.textContent.includes('返回前台'))`));
  checks.push('A local subtitle and Bilibili URL produce an editable private Markdown draft with playback links; the admin account menu contains the frontend return action.');
}

{
  await ev(`${vm('KnowledgeAdmin')}.form.content+='未保存的编辑'; document.querySelector('.admin-account-trigger').click();true`);
  const menuItem=()=>ev(`[...document.querySelectorAll('.el-dropdown-menu__item')].find(i=>i.textContent.includes('返回前台')).click();true`);
  await menuItem();await wait(`!!document.querySelector('.el-message-box__wrapper .el-message-box')`,'dirty editor asked before returning to frontend');
  await ev(`document.querySelector('.el-message-box__btns .el-button--primary').click();true`);
  await wait(`location.pathname==='/home'`,'desktop returns to frontend without logout');
  assert(await ev(`${app}.$store.getters.isAuthenticated`));
  blocked=false;
  await route('/admin/knowledge');
  const editor=vm('KnowledgeAdmin'), draft=vm('KnowledgeLectureDraft');
  await wait(`!!${editor} && ${editor}.items.length`,'administrator knowledge view');
  await ev(`${editor}.openDocument(${JSON.stringify(A)},1)`);
  await ev(`[...document.querySelectorAll('.knowledge-admin-editor button')].find(b=>b.textContent.includes('用本版资料生成讲义')).click();true`);
  await wait(`!!${draft}?.excerpt && !!${draft}?.modelReady`,'private source excerpt loaded');
  assert(await ev(`document.querySelector('.lecture-excerpt').textContent.includes('只在后台预览的示例原文')`));
  await ev(`${draft}.title='可发布的示例讲义';${draft}.selectExcerpt();true`);
  assert(await ev(`!${draft}.canGenerate`));
  await ev(`document.querySelector('.lecture-consent input').click();true`);
  assert(await ev(`${draft}.canGenerate`));
  await shot('knowledge-lecture-select');
  await ev(`${draft}.generate()`);
  await wait(`${editor}.selectedId===${JSON.stringify(REVIEWED)} && !!${editor}.lectureOrigin`,'created editable saved draft');
  assert(await ev(`${editor}.detail.visibility==='ADMIN' && !${editor}.detail.publishedVersion`));
  await ev(`${editor}.form.content='# 已校订\\n\\n可供学生阅读的正文';true`);
  await ev(`${editor}.save()`);
  await wait(`${editor}.selectedVersion===2 && !${editor}.dirty`,'edited draft saved as a new version');
  const accept=()=>ev(`document.querySelector('.el-message-box__btns .el-button--primary').click();true`);
  await ev(`void ${editor}.changeVisibility('PUBLIC');true`);
  await wait(`!!document.querySelector('.el-message-box__wrapper:not([style*="display: none"])')`,'confirm public visibility');
  await accept();await wait(`${editor}.detail.visibility==='PUBLIC'`,'public visibility saved');
  await ev(`void ${editor}.publishVersion();true`);
  await wait(`document.querySelector('.el-message-box__btns .el-button--primary')?.innerText.includes('已校订')`,'review required before publish');
  await accept();await wait(`${editor}.detail.publishedVersion===2`,'confirmed published');
  await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true});
  await wait(`!!document.querySelector('[aria-label="管理员账号菜单"]')`,'mobile avatar menu');
  await ev(`document.querySelector('[aria-label="管理员账号菜单"]').click();true`);
  await wait(`[...document.querySelectorAll('.mu-item-title')].some(i=>i.textContent.includes('返回前台'))`,'mobile return item');
  await ev(`[...document.querySelectorAll('.mu-item-title')].find(i=>i.textContent.includes('返回前台')).click();true`);
  await wait(`location.pathname==='/home'`,'mobile returns to the frontend');
  assert(await ev(`${app}.$store.getters.isAuthenticated`));
  await actorChange('lecture-student','default_user');
  await route('/knowledge/'+REVIEWED+'?version=2');
  await wait(`${vm('KnowledgeDocument')}?.document?.id===${JSON.stringify(REVIEWED)}`,'student reads reviewed lecture');
  assert(await ev(`document.body.textContent.includes('原资料老师') && document.body.textContent.includes('AI 辅助编写，管理员已审核') && document.body.textContent.includes('可供学生阅读的正文')`));
  assert(await ev(`!document.body.textContent.includes('只在后台预览的示例原文') && !document.querySelector('.knowledge-pdf-source')`));
  await shot('knowledge-reviewed-lecture-mobile');
  await route('/knowledge?view=library');
  await wait(`${vm('Knowledge')}?.documents?.some(d=>d.id===${JSON.stringify(REVIEWED)})`,'published lecture in directory');
  assert(await ev(`!document.querySelector('.knowledge-documents').textContent.includes('用这份资料写讲义')`));
  checks.push('Site admin inspects and explicitly consents to sending exactly the selected excerpt, saves a separate draft, reviews and publishes a new version; student sees final body and original uploader. Desktop and mobile account menus return to the frontend and desktop honors the unsaved-edit guard.');
}

{
  await actorChange('pdf-topics-admin','root');
  await cdp('Emulation.setDeviceMetricsOverride',{width:1440,height:1080,deviceScaleFactor:1,mobile:false});
  const id='5'.repeat(32), outline={outline:[{title:'整除',page:1,level:1},{title:'同余',page:3,level:1}],tocPages:[2],visualPages:[3]};
  docs.set(id,{id,title:'章节与知识点样例',visibility:'ADMIN',revision:1,latestVersion:1,publishedVersion:null,
    versions:[{version:1,title:'章节与知识点样例',format:'pdf',source:{...pdfSource,pages:3,emptyPages:[2],layout:outline,extractionMode:'NATIVE'},
      content:pdfContent,state:'QUEUED',jobState:'RUNNING',attempts:1}]});
  await route('/admin/knowledge');
  const editor=vm('KnowledgeAdmin'),draft=vm('KnowledgeLectureDraft');
  await wait(`!!${editor} && ${editor}.items.length`,'PDF chapter fixture');
  await ev(`${editor}.openDocument(${JSON.stringify(id)},1)`);
  await wait(`document.querySelector('.knowledge-ingest-progress')?.innerText.includes('3 / 8')`,'visible live ingestion counter');
  assert(await ev(`document.querySelector('.knowledge-ingest-progress').innerText.includes('1 分 5 秒')`));
  await ev(`[...document.querySelectorAll('.knowledge-admin-editor button')].find(b=>b.textContent.includes('用本版资料生成讲义')).click();true`);
  await wait(`${draft}?.excerpt?.page===1`,'first bookmarked chapter');
  await ev(`${draft}.changeTopic(2);true`);
  await wait(`${draft}?.excerpt?.page===3 && ${draft}?.excerpt?.section===4`,'selected topic opens its physical page and global excerpt number');
  assert(await ev(`document.querySelector('.lecture-draft').textContent.includes('公式和上下标')`));
  await ev(`${draft}.selectExcerpt(); document.querySelector('.lecture-draft .pdf-preview-heading button').click();true`);
  assert(await ev(`${draft}.selected[0].section===4`));
  await wait(`!!document.querySelector('.lecture-draft iframe[title="PDF 原件，第 3 页"]')`,'actual source preview sticks to chapter page');
  await shot('knowledge-pdf-chapter-selection');
  checks.push('Real browser exercises chunk progress, bookmark selection, stable submitted excerpt number and synchronized original page for vector content.');
}
await wait(`!!${vm('KnowledgeAdmin')}?.canMaintain`,'plain text conversion editor');
await ev(`${vm('KnowledgeAdmin')}.openDocument(${JSON.stringify(B)}).then(()=>true)`);
const oldText=docs.get(B).versions[0].content;
await ev(`[...document.querySelectorAll('.knowledge-editor-options button')].find(button=>button.textContent.includes('转换为 Markdown')).click();true`);
assert(await ev(`${vm('KnowledgeAdmin')}.form.format==='markdown' && ${vm('KnowledgeAdmin')}.form.content.includes(${JSON.stringify(oldText)})`));
await ev(`${vm('KnowledgeAdmin')}.save().then(()=>true)`);
assert.equal(docs.get(B).publishedVersion,1);
assert.equal(docs.get(B).versions[0].content,oldText);
assert.equal(docs.get(B).versions[1].state,'QUEUED');
await ev(`${vm('KnowledgeAdmin')}.newDocument().then(()=>true)`);
await ev(`(()=>{const input=document.querySelector('.knowledge-file');const transfer=new DataTransfer();transfer.items.add(new File(['# 旧文本\\n  缩进'],'旧讲义.txt',{type:'text/plain'}));input.files=transfer.files;input.dispatchEvent(new Event('change',{bubbles:true}));return true;})()`);
await wait(`${vm('KnowledgeAdmin')}.form.title==='旧讲义' && ${vm('KnowledgeAdmin')}.form.content.includes('# 旧文本')`,'TXT import converted');
assert(await ev(`${vm('KnowledgeAdmin')}.form.format==='markdown' && !${vm('KnowledgeAdmin')}.selectedId`));
checks.push('TXT imports are editable Markdown. An existing published TXT converts into a separate unpublished version while its original stays available.');
assert.equal(external.length,0,JSON.stringify(external));assert.equal(errors.length,0,JSON.stringify(errors));const report={validated:true,checks,errors,externalRequests:external,screenshots:fs.readdirSync(output).filter(f=>f.endsWith('.png'))};fs.writeFileSync(path.join(output,'knowledge-browser.json'),JSON.stringify(report,null,2));console.log(JSON.stringify(report,null,2));ws.close();
})().catch(e=>{fs.writeFileSync(path.join(output,'knowledge-browser-failure.json'),JSON.stringify({error:e.stack,errors,external,requests},null,2));console.error(e.stack);process.exitCode=1;}).finally(()=>{clearTimeout(timer);browser.kill();setTimeout(()=>{const target=path.resolve(profile);assert(target.startsWith(path.resolve(os.tmpdir())+path.sep)&&path.basename(target).startsWith('hoj-knowledge-chrome-'));try{fs.rmSync(target,{recursive:true,force:true,maxRetries:10,retryDelay:100});}catch(_){}},400);});
