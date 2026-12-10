// Local simulation of exporter requests, pagination and serialization. Does not control a browser or connect to a site.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

async function main() {
  const info={id:1258,type:0,startTime:'2026-11-22T11:00:00Z',endTime:'2030-11-28T13:00:00Z',now:'2026-11-24T00:00:00Z',
    sealRank:true,sealRankTime:'2030-11-28T12:30:00Z'};
  const page=(records,total=records.length,size=100,current=1,pages=1)=>({status:200,data:{total,size,current,pages,records}});
  const calls=[],errors=[];let exported,downloaded=false;
  const fakeToken='fixture-only-login-token';
  const context={URL,URLSearchParams,Date,Number,Object,Set,JSON,Array,Error,console:{info(){},error(message){errors.push(message)}},
    location:{protocol:'https:',hostname:'www.cdutetcoj.xyz',pathname:'/contest/1258/rank',origin:'https://www.cdutetcoj.xyz'},
    localStorage:{getItem:key=>key==='token'?fakeToken:key==='userInfo'?JSON.stringify({uid:'self'}):null},prompt:()=> '150',
    document:{body:{appendChild(){}},createElement:()=>({click(){downloaded=true},remove(){}})},
    Blob:class {constructor(chunks){exported=chunks.join('')}},
    setTimeout:()=>0,
    fetch:async (url,options)=>{
      calls.push({url,options});assert.ok(url.startsWith('/api/'));assert.equal(options.headers.Authorization,fakeToken);
      let result;
      if(url.startsWith('/api/get-contest-info')) result={status:200,data:info};
      else if(url.startsWith('/api/contest-submissions')) result=page([{submitId:1,uid:'a',cid:1258,cpid:1,status:0,code:'not-exported',ip:'not-exported'}]);
      else if(url==='/api/get-contest-rank') {
        const body=JSON.parse(options.body);
        const official=Array.from({length:501},(_,index)=>index===1
          ? {rank:2,uid:'self',username:'me',ac:1}
          : {rank:index+1,uid:index===0?'u1':`u${index}`,ac:1});
        const pinned={...official[1]};
        const withPinnedSelf=[pinned,...official];
        const offset=(body.currentPage-1)*500;
        result=page(withPinnedSelf.slice(offset,offset+500),withPinnedSelf.length,500,body.currentPage,2);
      }
      else throw Error('unexpected request');
      return {ok:true,json:async()=>result};
    }};
  context.URL=class extends URL {static createObjectURL(){return 'blob:fixture'} static revokeObjectURL(){}};
  await vm.runInNewContext(fs.readFileSync(path.join(__dirname,'export_contest_browser.js'),'utf8'),context);
  assert.deepEqual(errors,[]);assert.ok(downloaded);
  const data=JSON.parse(exported);
  assert.equal(data.official_cutoff.official_duration_seconds,9000);
  assert.equal(data.official_cutoff.official_cutoff,'2026-11-22T13:30:00.000Z');
  assert.equal(data.contest_info.data.sealRankTime,info.sealRankTime);
  assert.equal(data.submission_pages[0].data.records[0].submitId,1);
  assert.equal(data.rank_pages[0].data.total,501);
  assert.equal(data.rank_pages.length,2);
  const exportedRank=data.rank_pages.flatMap(page=>page.data.records);
  assert.equal(exportedRank.length,501);
  assert.equal(exportedRank.filter(row=>row.uid==='self').length,1);
  assert.deepEqual(exportedRank.slice(0,3).map(row=>row.uid),['u1','self','u2']);
  assert.equal(exportedRank.at(-1).uid,'u500');
  assert.equal(exportedRank.find(row=>row.uid==='self').rank,2);
  assert.equal(data.rank_pages[0].data.records.length,500);
  assert.equal(data.rank_pages[1].data.records.length,1);
  assert.equal(data.rank_pages[0].data.pages,2);
  assert.equal(data.rank_pages[1].data.current,2);
  assert.ok(!exported.includes(fakeToken));assert.ok(!exported.includes('not-exported'));
  assert.equal(calls.length,5);
  info.endTime='2026-11-22T13:30:00Z';
  for (const [duration, seconds, cutoff] of [
    ['150',9000,'2026-11-22T13:30:00.000Z'],
    ['2.333',139.98,'2026-11-22T11:02:19.980Z'],
    ['180',null,null],
  ]) {
    calls.length=0;errors.length=0;downloaded=false;
    context.prompt=()=>duration;
    await vm.runInNewContext(fs.readFileSync(path.join(__dirname,'export_contest_browser.js'),'utf8'),context);
    if(cutoff!==null) {
      assert.deepEqual(errors,[]);assert.ok(downloaded);
      const value=JSON.parse(exported).official_cutoff;
      assert.equal(value.official_cutoff,cutoff);
      assert.equal(value.official_duration_seconds,seconds);
    } else {
      assert.equal(calls.length,1);
      assert.equal(errors.length,1);assert.match(errors[0],/晚于比赛配置的结束时间/);
      assert.ok(!downloaded);
    }
  }
  info.sealRankTime='2026-11-22T13:00:00Z';
  context.prompt=()=> '150';
  for (const autoUnseal of [undefined,true]) {
    info.autoRealRank=autoUnseal;
    calls.length=0;errors.length=0;downloaded=false;
    await vm.runInNewContext(fs.readFileSync(path.join(__dirname,'export_contest_browser.js'),'utf8'),context);
    if(autoUnseal) {
      assert.deepEqual(errors,[]);assert.ok(downloaded);
    } else {
      assert.equal(calls.length,1);assert.ok(!downloaded);
      assert.equal(errors.length,1);assert.match(errors[0],/可能隐藏正赛提交/);
    }
  }
  console.log('Browser exporter simulated: same-site calls, cutoff, pagination, pinned-self de-duplication, download, token/code/private-field exclusion passed.');
}
main().catch(error=>{console.error(error);process.exitCode=1});
