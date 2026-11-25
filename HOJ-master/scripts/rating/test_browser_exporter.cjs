// Local simulation of exporter requests, pagination and serialization. Does not control a browser or connect to a site.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');

async function main() {
  const info={id:1258,type:0,startTime:'2026-11-22T11:00:00Z',endTime:'2030-11-28T13:00:00Z',now:'2026-11-24T00:00:00Z'};
  const page=records=>({status:200,data:{total:records.length,size:100,current:1,pages:1,records}});
  const calls=[],errors=[];let exported,downloaded=false;
  const fakeToken='fixture-only-login-token';
  const context={URL,URLSearchParams,Date,Number,Object,Set,JSON,Array,Error,console:{info(){},error(message){errors.push(message)}},
    location:{protocol:'https:',hostname:'www.cdutetcoj.xyz',pathname:'/contest/1258/rank',origin:'https://www.cdutetcoj.xyz'},
    localStorage:{getItem:key=>key==='token'?fakeToken:null},prompt:()=> '150',
    document:{body:{appendChild(){}},createElement:()=>({click(){downloaded=true},remove(){}})},
    Blob:class {constructor(chunks){exported=chunks.join('')}},
    setTimeout:()=>0,
    fetch:async (url,options)=>{
      calls.push({url,options});assert.ok(url.startsWith('/api/'));assert.equal(options.headers.Authorization,fakeToken);
      let result;
      if(url.startsWith('/api/get-contest-info')) result={status:200,data:info};
      else if(url.startsWith('/api/contest-submissions')) result=page([{submitId:1,uid:'a',cid:1258,cpid:1,status:0,code:'not-exported',ip:'not-exported'}]);
      else if(url==='/api/get-contest-rank') result=page([{rank:1,uid:'a',ac:1,realname:'not-exported',submissionInfo:{A:{isAC:true,ACTime:60}}}]);
      else throw Error('unexpected request');
      return {ok:true,json:async()=>result};
    }};
  context.URL=class extends URL {static createObjectURL(){return 'blob:fixture'} static revokeObjectURL(){}};
  await vm.runInNewContext(fs.readFileSync(path.join(__dirname,'export_contest_browser.js'),'utf8'),context);
  assert.deepEqual(errors,[]);assert.ok(downloaded);
  const data=JSON.parse(exported);
  assert.equal(data.official_cutoff.official_duration_seconds,9000);
  assert.equal(data.official_cutoff.official_cutoff,'2026-11-22T13:30:00.000Z');
  assert.equal(data.submission_pages[0].data.records[0].submitId,1);
  assert.ok(!exported.includes(fakeToken));assert.ok(!exported.includes('not-exported'));
  assert.equal(calls.length,4);
  console.log('Browser exporter simulated: same-site calls, cutoff, pagination, download, token/code/private-field exclusion passed.');
}
main().catch(error=>{console.error(error);process.exitCode=1});
