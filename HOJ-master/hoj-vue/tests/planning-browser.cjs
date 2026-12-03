// Run against a local production build. HTTP responses and accounts are synthetic.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const http = require('node:http');
const { spawn } = require('node:child_process');

const build = path.resolve(process.argv[2] || 'dist');
const user = {uid:'todo-fixture', username:'学习者', roleList:['default_user'], solvedList:[], scoreList:[]};
const requests = [];
const tasks = [];
const runs = new Map();
const learningRuns = new Map();
const fingerprint = 'f'.repeat(64);
const studyPlanId = 'a'.repeat(32);
const mapId = 'b'.repeat(32);
const proposedSlots = [
  { slotId: 1, title: '练习最短路', date: '2026-12-04', minutes: 30 },
  { slotId: 2, title: '复习并查集', date: '2026-12-06', minutes: 30 },
];
const editedSlots = [{ ...proposedSlots[0], date: '2026-12-05' }, proposedSlots[1]];
let lastRun;
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
function addTask(title, dueDate = null) {
  const task = { id: String(tasks.length + 1), title, kind: 'TODO', status: 'OPEN', revision: 1, currentDueAt: dueDate };
  tasks.unshift(task);
  return task;
}
function fixture(url, method, body) {
  const p = url.pathname;
  requests.push({p, method, body});
  if (p === '/api/get-website-config') return {name:'HOJ', shortName:'HOJ'};
  if (p === '/api/get-user-auth-info') return {roles:user.roleList};
  if (p === '/api/languages') return [{name:'C++ 17',contentType:'text/x-c++src'}];
  if (p === '/api/get-user-problem-status') return {1000:{status:-10}};
  if (p === '/api/get-problem-detail') return {
    problem: {id:1000, problemId:'P1000', title:'二分查找', type:0, timeLimit:1000, memoryLimit:256,
      auth:1, description:'<p>在有序数组中查找整数。</p>', input:'有序数组', output:'下标', examples:'<input>1</input><output>0</output>'},
    languages:['C++ 17'], codeTemplate:{'C++ 17':'int main() {}'}, tags:[], problemCount:{total:0,ac:0},
  };
  if (p === '/api/ai/settings') return {configured:true, hasKey:true, contestBlocked:false, problemTutoring:true, model:'fixture-model', baseUrl:'https://model.invalid', fingerprint};
  if (p === '/api/ai/chat') {
    const [{ content }] = body.messages;
    if (content === '这周该怎么复习？') return {content:'先复习图论。',historyToken:'advice-token',modelFingerprint:fingerprint};
    assert.match(body.todoRequestId, /^obj_[0-9a-f]{32}$/);
    if (['画一张最短路知识图','补上优先队列','补上松弛操作','画一张二分知识图','补上堆里的过期项'].includes(content)) {
      const creating = content.startsWith('画一张');
      const source = body.diagramContext;
      const runId='learning-run-' + (learningRuns.size+1);
      const purpose='DIAGRAM';
      let diagram;
      if (content === '画一张二分知识图') {
        assert.equal(body.extendDiagram,false);
        diagram={id:'d'.repeat(32),revision:1,baseRevision:0,title:'二分判定图',
          nodes:[{id:'binary',label:'二分'},{id:'predicate',label:'单调性'}],
          edges:[{from:'binary',to:'predicate',label:'成立条件'}],addedNodeIds:['binary','predicate']};
      } else if (creating) {
        assert.equal(source,undefined);
        assert.equal(body.extendDiagram,false);
        diagram={id:mapId,revision:1,baseRevision:0,title:'最短路知识图',
          nodes:[{id:'root',label:'单源最短路'},{id:'dijkstra',label:'Dijkstra'},{id:'bfs',label:'BFS'}],
          edges:[{from:'root',to:'dijkstra',label:'边权非负'},{from:'root',to:'bfs',label:'无权图'}],
          addedNodeIds:['root','dijkstra','bfs']};
      } else if (content === '补上堆里的过期项') {
        assert.equal(body.extendDiagram,true);
        assert.notEqual(source.id,mapId);
        assert.equal(source.revision,1);
        assert.equal(source.anchorId,'dijkstra');
        assert.equal(source.nodes.length,3);
        assert(!JSON.stringify(body).includes('我先自己写'));
        assert(!JSON.stringify(body).includes('后记保留'));
        diagram={id:source.id,revision:2,baseRevision:1,title:source.title,anchorId:'dijkstra',
          nodes:[...source.nodes,{id:'stale',label:'过期堆项'}],
          edges:[...source.edges,{from:'dijkstra',to:'stale',label:'弹出时跳过'}],addedNodeIds:['stale']};
      } else {
        const first = content === '补上优先队列';
        assert.equal(body.extendDiagram,true);
        assert.equal(source.id,mapId);
        assert.equal(source.anchorId,'dijkstra');
        assert.equal(source.revision,first ? 1 : 2);
        assert.equal(source.nodes.find(node=>node.id==='dijkstra').label,first ? 'Dijkstra' : 'Dijkstra 算法');
        assert.equal(source.nodes.find(node=>node.id==='bfs').label,'BFS');
        assert.equal(source.nodes.length,3);
        assert(!JSON.stringify(body).includes('纸面旧笔迹'));
        const node={id:first ? 'heap' : 'relax',label:first ? '优先队列' : '松弛操作'};
        diagram={id:source.id,revision:source.revision+1,baseRevision:source.revision,title:source.title,
          anchorId:source.anchorId,nodes:[...source.nodes,node],
          edges:[...source.edges,{from:source.anchorId,to:node.id,label:'实现步骤'}],addedNodeIds:[node.id]};
      }
      learningRuns.set(runId,{runId,state:'SUCCEEDED',purpose,diagram,message:'已整理知识图。'});
      return {learningRun:{runId,state:'QUEUED',purpose},historyToken:null,modelFingerprint:fingerprint};
    }
    if (content !== '根据我的画像创建图论训练清单') assert.equal(body.historyToken,'advice-token');
    if (['安排本周学习计划','把第一项改到周六'].includes(content)) {
      const editing = content === '把第一项改到周六';
      assert.equal(body.studyPlanId,editing ? studyPlanId : undefined);
      assert.equal(body.studyPlanRevision,editing ? 1 : undefined);
      assert.equal(body.studyPlanJustShown,editing);
      const runId='learning-run-' + (learningRuns.size+1);
      const studyPlan={ id:studyPlanId,revision:editing ? 2 : 1,expiresAt:Date.now()+60000,
        slots:editing ? editedSlots : proposedSlots };
      const purpose='CHAT_PLAN';
      learningRuns.set(runId,{runId,state:'SUCCEEDED',purpose,studyPlan,message:editing ? '已调整学习方案。' : '已整理学习方案。'});
      return {learningRun:{runId,state:'QUEUED',purpose},historyToken:'advice-token',modelFingerprint:fingerprint};
    }
    if (content === '执行') {
      assert.equal(body.studyPlanId,studyPlanId);
      assert.equal(body.studyPlanRevision,2);
      assert.equal(body.studyPlanJustShown,true);
      for (const slot of editedSlots) addTask(slot.title,slot.date);
      return {studyPlanApplied:{id:studyPlanId,revision:2,count:2,message:'已将整份学习方案保存为 2 条待办。'},
        historyToken:'advice-token',modelFingerprint:fingerprint};
    }
    const timers = {
      '启动 35 分钟番茄钟': { action:'START', focusMinutes:35 },
      '继续番茄钟': { action:'RESUME' },
      '调整番茄钟，专注 40 分钟': { action:'SET', focusMinutes:40 },
    };
    if (timers[content]) {
      const runId='learning-run-' + (learningRuns.size+1);
      const purpose='POMODORO';
      learningRuns.set(runId,{runId,state:'SUCCEEDED',purpose,timerAction:timers[content]});
      return {learningRun:{runId,state:'QUEUED',purpose},historyToken:'advice-token',modelFingerprint:fingerprint};
    }
    if (content === '根据我的画像创建图论训练清单') {
      assert.equal(body.includeProfile,true);
      const runId='learning-run-' + (learningRuns.size+1);
      const purpose='TRAINING_LIST';
      learningRuns.set(runId,{runId,state:'SUCCEEDED',purpose,trainingPlanId:'c'.repeat(32),message:'已保存图论训练清单。'});
      return {learningRun:{runId,state:'QUEUED',purpose},historyToken:'advice-token',modelFingerprint:fingerprint};
    }
    const edit = content === '把刚才那项改到周六';
    if (edit) assert.equal(body.lastTodoRunId,lastRun);
    else assert.equal(content,'把上面的建议加到待办');
    const runId = 'todo-run-' + (runs.size + 1);
    runs.set(runId,edit ? 'UPDATE' : 'ADD');
    lastRun = runId;
    return {todoRun:{runId,state:'QUEUED'},historyToken:'advice-token',modelFingerprint:fingerprint};
  }
  if (p.startsWith('/api/ai/agent/runs/learning-run-')) return learningRuns.get(p.split('/').pop());
  if (p.startsWith('/api/ai/agent/runs/todo-run-')) {
    const runId = p.split('/').pop();
    const operation = runs.get(runId);
    const edit = operation === 'UPDATE';
    if (edit) tasks.find(task => task.title === '复习图论').currentDueAt = '2026-12-05';
    else addTask('复习图论', '2026-12-04');
    return {runId,state:'SUCCEEDED',recentTask:true,message:edit ? '已更新待办「复习图论」。' : '已添加待办「复习图论」。'};
  }
  if (p === '/api/learning/account-tasks') {
    if (method === 'POST') return addTask(body.title);
    return {items:tasks,hasMore:false};
  }
  if (p === '/api/learning/account-tasks/2' && method === 'PATCH') {
    assert.equal(body.revision,1);
    tasks[0].status = body.completed ? 'DONE' : 'OPEN';
    return {revision:2};
  }
  return p.includes('list') ? {records:[],total:0} : {};
}
async function main() {
  assert(fs.existsSync(path.join(build,'index.html')), 'Supply a built Vue directory');
  const fixtureErrors=[];
  const server=http.createServer(async (req,res)=>{
    try {
      const url=new URL(req.url,'http://localhost');
      if (url.pathname.startsWith('/api/')) {
        let text='';for await(const chunk of req) text+=chunk;
        const data=fixture(url,req.method,text?JSON.parse(text):{});
        res.writeHead(200,{'Content-Type':'application/json'});
        res.end(JSON.stringify({status:200,data}));
        return;
      }
      const file=path.resolve(build,'.'+url.pathname);
      assert(file===build || file.startsWith(build+path.sep));
      const entry=fs.existsSync(file)&&fs.statSync(file).isFile()?file:path.join(build,'index.html');
      const types={'.js':'application/javascript','.css':'text/css','.html':'text/html','.woff2':'font/woff2','.svg':'image/svg+xml','.png':'image/png'};
      res.writeHead(200,{'Content-Type':types[path.extname(entry)]||'application/octet-stream'});
      fs.createReadStream(entry).pipe(res);
    } catch(e) { fixtureErrors.push(e.message);res.writeHead(500);res.end(); }
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  const origin='http://127.0.0.1:'+server.address().port;
  const profile=fs.mkdtempSync(path.join(os.tmpdir(),'hoj-plan-browser-'));
  const executable=process.env.CHROME_PATH || 'C:/Program Files/Google/Chrome/Application/chrome.exe';
  const child=spawn(executable,['--headless=new','--disable-gpu','--disable-background-networking','--no-first-run','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],{windowsHide:true,stdio:'ignore'});
  let ws;
  try {
    const active=path.join(profile,'DevToolsActivePort');
    for(let i=0;i<100&&!fs.existsSync(active);i++) await delay(100);
    const port=fs.readFileSync(active,'utf8').split('\n')[0];
    const pages=await (await fetch('http://127.0.0.1:'+port+'/json/list')).json();
    ws=new WebSocket(pages.find(p=>p.type==='page').webSocketDebuggerUrl);
    await new Promise((resolve,reject)=>{ws.onopen=resolve;ws.onerror=reject;});
    let id=0;const pending=new Map(),errors=[];
    function call(method,params={}) { return new Promise((resolve,reject)=>{pending.set(++id,{resolve,reject});ws.send(JSON.stringify({id,method,params}));}); }
    ws.onmessage=({data})=>{
      const m=JSON.parse(data);
      if(m.id && pending.has(m.id)) {const p=pending.get(m.id);pending.delete(m.id);m.error?p.reject(m.error):p.resolve(m.result);}
      else if(m.method==='Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
      else if(m.method==='Fetch.requestPaused') {
        const {requestId,request}=m.params;
        if(request.url.startsWith(origin+'/') || !/^https?:/.test(request.url)) call('Fetch.continueRequest',{requestId});
        else call('Fetch.failRequest',{requestId,errorReason:'BlockedByClient'});
      }
    };
    async function evaluate(expression) {
      const r=await call('Runtime.evaluate',{expression,returnByValue:true});
      if(r.exceptionDetails) throw Error(r.exceptionDetails.exception?.description||r.exceptionDetails.text);
      return r.result.value;
    }
    async function wait(expression) {
      for(let i=0;i<120;i++){ if(await evaluate(expression))return;await delay(80); }
      throw Error('Timed out on '+expression+' '+(await evaluate('document.body.innerText.slice(0,600)')));
    }
    async function click(selector) {
      const button = 'document.querySelector(' + JSON.stringify(selector) + ')';
      await wait('!!' + button + ' && !' + button + '.disabled');
      await evaluate(button + '.click()');
    }
    async function fill(selector,value,event='input') {
      await evaluate('(function(e){e.value='+JSON.stringify(value)+';e.dispatchEvent(new Event('+JSON.stringify(event)+',{bubbles:true}));})(document.querySelector('+JSON.stringify(selector)+'))');
    }
    await call('Runtime.enable'); await call('Page.enable'); await call('Fetch.enable',{patterns:[{urlPattern:'*'}]});
    await call('Page.addScriptToEvaluateOnNewDocument',{source:"localStorage.setItem('Web_Language','\"zh-CN\"');localStorage.setItem('token','fixture-token');localStorage.setItem('userInfo',"+JSON.stringify(JSON.stringify(user))+");"});
    await call('Page.navigate',{url:origin+'/learning/planner'});
    await wait('location.pathname === "/problem"');
    await call('Page.navigate',{url:origin+'/problem/P1000'});
    const mode = 'Array.from(document.querySelectorAll(".workspace-actions button")).find(button => button.textContent.trim() === "学习模式")';
    await wait('!!(' + mode + ')');
    await evaluate(mode + '.click()');
    await click('.learning-panel #tab-todo');
    await wait('document.querySelector(".learning-todos")?.textContent.includes("还没有待办")');
    await fill('.todo-add input','手动添加一题'); await click('.todo-add button');
    await wait('document.querySelector(".learning-todos")?.textContent.includes("手动添加一题")');
    await click('.ai-launcher');
    await wait('!!document.querySelector(".ai-compose textarea") && !document.querySelector(".ai-compose textarea").disabled');
    assert(await evaluate('!document.querySelector(".ai-popup a[href*=\\"/learning/planner\\"]")'));
    async function send(content, reply) {
      await wait('!!document.querySelector(".ai-compose textarea") && !document.querySelector(".ai-compose textarea").disabled');
      await fill('.ai-compose textarea',content);
      await click('.ai-compose button[type=submit]');
      if (reply) await wait('document.querySelector(".ai-history")?.textContent.includes(' + JSON.stringify(reply) + ')');
    }
    await send('这周该怎么复习？','先复习图论。');
    assert.equal(runs.size,0);
    await send('把上面的建议加到待办','已添加待办「复习图论」。');
    await wait('document.querySelector(".learning-todos")?.textContent.includes("复习图论")');
    await send('把刚才那项改到周六','已更新待办「复习图论」。');
    await wait('document.querySelector(".learning-todos")?.textContent.includes("2026-12-05")');
    await click('.todo-row:first-child input[type=checkbox]');
    await wait('document.querySelector(".todo-row:first-child input[type=checkbox]")?.checked');
    assert.equal(tasks.length,2);
    await send('安排本周学习计划','已整理学习方案。');
    await wait('document.querySelector(".ai-study-plan")?.textContent.includes("复习并查集")');
    assert.equal(tasks.length,2);
    await send('把第一项改到周六','已调整学习方案。');
    const latestPlan = 'Array.from(document.querySelectorAll(".ai-study-plan")).at(-1)';
    await wait(latestPlan + '?.innerText.includes("2026-12-05") && ' + latestPlan + '?.innerText.includes("复习并查集")');
    assert.equal(tasks.length,2);
    await send('执行','已将整份学习方案保存为 2 条待办。');
    await wait('document.querySelector(".learning-todos")?.textContent.includes("练习最短路") && document.querySelector(".learning-todos")?.textContent.includes("复习并查集")');
    assert.deepEqual(tasks.filter(task=>editedSlots.some(slot=>slot.title===task.title))
      .map(task=>[task.title,task.currentDueAt]).reverse(),editedSlots.map(slot=>[slot.title,slot.date]));
    assert.equal(tasks.length,4);
    assert(await evaluate('!document.querySelector(".ai-study-plan button")'));
    await click('.learning-panel #tab-timer');
    await send('启动 35 分钟番茄钟','已开始专注 35 分钟');
    await wait('document.querySelector(".ai-history .pomodoro-primary")?.textContent.trim() === "暂停"');
    await wait('document.querySelector(".learning-panel .pomodoro-primary")?.textContent.trim() === "暂停"');
    await click('.learning-panel .pomodoro-primary');
    await wait('document.querySelector(".ai-history .pomodoro-primary")?.textContent.trim() === "继续专注"');
    await send('继续番茄钟','已继续计时');
    await fill('.ai-compose textarea','调整番茄钟，专注 40 分钟');
    await click('.ai-compose button[type=submit]');
    await wait('document.querySelector(".ai-pending")?.textContent.includes("正在处理学习安排")');
    await click('.learning-panel .pomodoro-primary');
    await wait('document.querySelector(".ai-compose-error")?.textContent.includes("番茄钟已调整")');
    await evaluate('document.querySelector(".ai-scope").open=true');
    await evaluate('Array.from(document.querySelectorAll(".ai-scope label")).find(x=>x.textContent.includes("附带我的站内能力画像")).click()');
    await send('根据我的画像创建图论训练清单','已保存图论训练清单。');
    assert(await evaluate('Array.from(document.querySelectorAll(".ai-history a")).some(a=>a.hash==="#saved-training-plans")'));
    await click('.ai-clear');
    await click('.learning-panel #tab-scratchpad');
    const scratch = '.learning-panel .problem-scratchpad';
    const tool = label => 'Array.from(document.querySelectorAll(' + JSON.stringify(scratch+' .scratchpad-tool') +
      ')).find(button=>button.textContent.trim()===' + JSON.stringify(label) + ')';
    async function useTool(label) {
      const button = tool(label);
      await wait('!!(' + button + ') && !(' + button + ').disabled');
      await evaluate(button + '.click()');
    }
    const stored = '(()=>{const key=Object.keys(localStorage).find(key=>key.startsWith("cdutetc:sketch:"));return JSON.parse(localStorage.getItem(key)||"[]");})()';
    await useTool('文字');
    await fill(scratch+' input[aria-label="标注文字"]','纸面旧笔迹');
    await evaluate('(()=>{const c=document.querySelector('+JSON.stringify(scratch+' canvas')+
      ');const r=c.getBoundingClientRect();c.dispatchEvent(new PointerEvent("pointerdown",{button:0,isPrimary:true,clientX:r.left+25,clientY:r.top+24,bubbles:true}));})()');
    await wait(stored+'.some(item=>item.kind==="text"&&item.text==="纸面旧笔迹")');
    await send('画一张最短路知识图');
    await wait('document.querySelector(".knowledge-diagram canvas")?.getAttribute("aria-label").includes("边权非负")');
    await call('Emulation.setDeviceMetricsOverride',{width:375,height:760,deviceScaleFactor:1,mobile:true});
    await wait('(()=>{const c=document.querySelector(".knowledge-diagram canvas");return c && c.clientWidth<=c.parentElement.clientWidth;})()');
    const previewPath=process.env.HOJ_TEST_DIAGRAM_PREVIEW;
    if (previewPath) {
      const shot=await call('Page.captureScreenshot',{format:'png'});
      fs.writeFileSync(previewPath,Buffer.from(shot.data,'base64'));
    }
    await call('Emulation.clearDeviceMetricsOverride');
    assert(await evaluate(stored+'.every(item=>item.kind==="text")'));
    const save = '.ai-diagram-actions .el-button--primary';
    await wait('!!document.querySelector('+JSON.stringify(save)+')');
    await evaluate('(()=>{const button=document.querySelector('+JSON.stringify(save)+');button.click();button.click();})()');
    await wait('document.querySelector(".ai-diagram-actions")?.innerText.includes("已加入草稿板")');
    assert.equal(await evaluate(stored+'.filter(item=>item.kind==="diagram").length'),1);
    const oldInk = await evaluate(stored+'.find(item=>item.kind==="text")');
    const oldDiagram = await evaluate(stored+'.find(item=>item.kind==="diagram")');
    await call('Page.addScriptToEvaluateOnNewDocument',{
      source:"window.hojDiagramReloaded=true;Object.defineProperty(navigator,'locks',{value:undefined});",
    });
    await call('Page.reload');
    await wait('window.hojDiagramReloaded && (!!document.querySelector(".learning-panel #tab-scratchpad") || !!(' + mode + '))');
    await evaluate('(()=>{if(!document.querySelector(".learning-panel #tab-scratchpad")) (' + mode + ')?.click();})()');
    await click('.learning-panel #tab-scratchpad');
    await useTool('知识图');
    await fill(scratch+' select[aria-label="选择知识图"]', mapId, 'change');
    const selectNode = scratch+' select[aria-label="选择节点"]';
    await wait('!!document.querySelector('+JSON.stringify(selectNode)+')');
    await fill(selectNode,'dijkstra','change');
    await useTool('请助教续画');
    await wait('document.querySelector(".ai-diagram-target")?.textContent.includes("Dijkstra")');
    await send('补上优先队列');
    await wait('document.querySelector(".knowledge-diagram canvas")?.getAttribute("aria-label").includes("优先队列")');
    await fill(scratch+' input[aria-label="节点名称"]','Dijkstra 算法');
    await useTool('改名');
    await wait(stored+'.some(item=>item.rename?.label==="Dijkstra 算法")');
    await click(save);
    await wait('document.querySelector(".ai-compose-error")?.innerText.includes("知识图已经改过")');
    assert.equal(await evaluate(stored+'.filter(item=>item.kind==="diagram-update").length'),1);
    await useTool('请助教续画');
    await wait('document.querySelector(".ai-diagram-target")?.textContent.includes("Dijkstra 算法")');
    await send('补上松弛操作');
    await wait('Array.from(document.querySelectorAll(".knowledge-diagram canvas")).at(-1)?.getAttribute("aria-label").includes("松弛操作")');
    await click(save);
    await wait(stored+'.some(item=>item.kind==="diagram-update"&&item.nodes?.some(node=>node.label==="松弛操作"))');
    assert.deepEqual(await evaluate(stored+'.find(item=>item.kind==="text")'),oldInk);
    assert.deepEqual(await evaluate(stored+'.find(item=>item.kind==="diagram")'),oldDiagram);
    await useTool('撤销');
    await wait(stored+'.filter(item=>item.kind==="diagram-update").length===1');
    await useTool('打开子图');
    await wait('document.querySelector(".scratchpad-diagram-path")?.innerText.includes("Dijkstra 算法子图")');
    await fill(scratch+' input[aria-label="分支名称"]','松弛公式');
    await useTool('加分支');
    await wait(stored+'.some(item=>item.nodes?.some(node=>node.label==="松弛公式"))');
    await useTool('返回上一级');
    await wait('!document.querySelector(".scratchpad-diagram-path")');
    await evaluate('(()=>{const r=document.querySelector('+JSON.stringify(scratch+' button[aria-label="调整画布高度"]')+
      ');for(let i=0;i<80;i++)r.dispatchEvent(new KeyboardEvent("keydown",{key:"ArrowDown",bubbles:true}));})()');
    await useTool('文字');
    await fill(scratch+' input[aria-label="标注文字"]','画布末尾');
    await evaluate('(()=>{const c=document.querySelector('+JSON.stringify(scratch+' canvas')+
      ');const r=c.getBoundingClientRect();c.dispatchEvent(new PointerEvent("pointerdown",{button:0,isPrimary:true,clientX:r.left+30,clientY:r.bottom-8,bubbles:true}));})()');
    await wait(stored+'.some(item=>item.text==="画布末尾"&&item.y>1500)');
    await useTool('知识图');
    await useTool('请助教续画');
    await wait('document.querySelector(".ai-diagram-target")?.textContent.includes("Dijkstra 算法")');
    await send('补上松弛操作');
    await click(save);
    await wait('document.querySelector(".scratchpad-diagram-path")?.innerText.includes("松弛操作子图")');
    const spill=await evaluate(stored+'.find(item=>item.title==="松弛操作子图")');
    assert.deepEqual(spill.parent,{diagram:mapId,node:'dijkstra'});
    assert.equal(spill.nodes[1].label,'松弛操作');
    assert.deepEqual(await evaluate(stored+'.find(item=>item.kind==="text")'),oldInk);
    const untouchedBoard = await evaluate(stored);
    await click('.ai-close');
    await click('.learning-panel #tab-notes');
    const noteEditor='.learning-panel .learning-note-editor';
    const codeMirror='document.querySelector('+JSON.stringify(noteEditor+' .CodeMirror')+')?.CodeMirror';
    const persistedNote='(()=>{const key=Object.keys(localStorage).find(key=>key.startsWith("cdutetc:notes:"));return JSON.parse(localStorage.getItem(key)||"{}");})()';
    const initialNotes='我先自己写\n\n后记保留';
    await wait('!!('+codeMirror+')');
    await evaluate('(()=>{const cm='+codeMirror+';cm.setValue('+JSON.stringify(initialNotes)+');cm.focus();cm.setCursor(0,2);})()');
    await wait(persistedNote+'.notes==='+JSON.stringify(initialNotes));
    async function insertNoteChart(title, source) {
      await click(noteEditor+' .learning-note-insert');
      const choice='Array.from(document.querySelectorAll(".learning-note-picker button")).find(b=>b.getClientRects().length && b.innerText.includes('+
        JSON.stringify(title)+') && b.innerText.includes('+JSON.stringify(source)+'))';
      await wait('!!('+choice+')');
      await evaluate(choice+'.click()');
    }
    await insertNoteChart('最短路知识图','草稿板');
    await wait(persistedNote+'.diagrams?.length===1');
    const firstChart = await evaluate(persistedNote+'.diagrams[0]');
    assert.notEqual(firstChart.id,mapId);
    const firstMarker='[知识图](#hoj-diagram-'+firstChart.id+')';
    assert.equal(await evaluate(persistedNote+'.notes'),'我先自己写\n\n'+firstMarker+'\n\n\n后记保留');
    await wait('!!document.querySelector(".learning-note-diagram canvas")');

    await click('.ai-launcher');
    await send('画一张二分知识图');
    await wait('Array.from(document.querySelectorAll(".ai-diagram-result figcaption")).at(-1)?.innerText==="二分判定图"');
    assert.equal((await evaluate(persistedNote)).diagrams.length,1);
    await click('.ai-close');
    await evaluate('(()=>{const cm='+codeMirror+';cm.focus();cm.setCursor(cm.lastLine(),cm.getLine(cm.lastLine()).length);})()');
    await insertNoteChart('二分判定图','助教预览');
    await wait(persistedNote+'.diagrams?.length===2');
    const secondChart = await evaluate(persistedNote+'.diagrams[1]');
    const noteBeforeReload=await evaluate(persistedNote+'.notes');
    assert(noteBeforeReload.endsWith('后记保留\n\n[知识图](#hoj-diagram-'+secondChart.id+')'));
    assert.deepEqual(await evaluate(stored),untouchedBoard);
    const noteShot=process.env.HOJ_TEST_NOTE_PREVIEW;
    if (noteShot) {
      const shot=await call('Page.captureScreenshot',{format:'png'});
      fs.writeFileSync(noteShot,Buffer.from(shot.data,'base64'));
    }

    await call('Page.addScriptToEvaluateOnNewDocument',{source:'window.hojNotesReloaded=true;'});
    await call('Page.reload');
    await wait('window.hojNotesReloaded && (!!document.querySelector(".learning-panel #tab-notes") || !!('+mode+'))');
    await evaluate('(()=>{if(!document.querySelector(".learning-panel #tab-notes")) ('+mode+')?.click();})()');
    await click('.learning-panel #tab-notes');
    await wait('document.querySelectorAll(".learning-note-diagram").length===2');
    const firstWidget = noteEditor+' .learning-note-diagram';
    await fill(firstWidget+' select[aria-label="笔记续画节点"]','dijkstra','change');
    await click(firstWidget+' button');
    await wait('document.querySelector(".ai-diagram-target")?.textContent.includes("Dijkstra 算法")');
    await send('补上堆里的过期项');
    const noteSave = 'Array.from(document.querySelectorAll(".ai-diagram-actions button")).find(button=>button.textContent.trim()==="更新笔记中的图")';
    await wait('!!('+noteSave+') && !('+noteSave+').disabled');
    assert.deepEqual(await evaluate(persistedNote+'.diagrams[0]'),firstChart);
    const finalText=noteBeforeReload+'\n\n自己补一段复杂度';
    await evaluate('('+codeMirror+').setValue('+JSON.stringify(finalText)+')');
    await wait(persistedNote+'.notes==='+JSON.stringify(finalText));
    await evaluate(noteSave+'.click()');
    await wait(persistedNote+'.diagrams[0].revision===2');
    assert.equal(await evaluate(persistedNote+'.notes'),finalText);
    assert.deepEqual(await evaluate(persistedNote+'.diagrams[1]'),secondChart);
    assert.deepEqual(await evaluate(stored),untouchedBoard);
    await wait('document.querySelector(".learning-note-diagram canvas")?.getAttribute("aria-label").includes("过期堆项")');

    await click('.ai-close');
    await evaluate('window.showSaveFilePicker=async()=>({name:"P1000.md",createWritable:async()=>({write:async value=>{window.hojExportedNote=value;},close:async()=>{}})});');
    await click('.learning-note-export > button');
    await click('.problem-note-export-dialog .el-dialog__footer .el-button--primary');
    await wait('typeof window.hojExportedNote==="string"');
    const markdown=await evaluate('window.hojExportedNote');
    assert(markdown.includes('我先自己写'));
    assert(markdown.includes('自己补一段复杂度'));
    assert(markdown.includes('Dijkstra 算法 → 过期堆项'));
    assert(markdown.includes('二分 → 单调性'));
    assert(!markdown.includes('#hoj-diagram-'));
    assert(!requests.some(r=>r.p.includes('/knowledge') || r.p.includes('/schedules')));
    assert.deepEqual(fixtureErrors,[]);assert.deepEqual(errors,[]);
    console.log('Browser OK: existing learning tools, persisted board continuation, note placement, inline preview after reload, targeted diagram update, and Markdown export.');
  } finally {
    if(ws)ws.close();child.kill();server.closeAllConnections();await new Promise(r=>server.close(r));
    for(let i=0;i<20&&child.exitCode===null&&child.signalCode===null;i++) await delay(100);
    if (path.dirname(profile)===path.resolve(os.tmpdir()) && path.basename(profile).startsWith('hoj-plan-browser-'))
      fs.rmSync(profile,{recursive:true,force:true,maxRetries:5,retryDelay:100});
  }
}
main().catch(e=>{console.error(e);process.exitCode=1;});
