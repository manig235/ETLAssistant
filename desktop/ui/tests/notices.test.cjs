const test=require('node:test'),assert=require('node:assert/strict');
const {NOTICE_RETRY_MILLIS,NOTICE_FAILURE_RETRY_MILLIS,quietAt,hasWaitingNotices,planNotices,startNoticeRetry}=require('../electron/notices.cjs');
const at=(hour,minute=0)=>hour*60+minute;
const deadline={id:'n1',kind:'deadlines',title:'마감',body:'과제'};

test('quiet hours cover same-day, overnight and all-day ranges',()=>{
  assert.equal(quietAt({quiet:false,quietStart:at(0),quietEnd:at(23)},at(12)),false);
  const day={quiet:true,quietStart:at(9),quietEnd:at(18)};
  assert(quietAt(day,at(9)));assert(quietAt(day,at(17,59)));assert(!quietAt(day,at(18)));assert(!quietAt(day,at(8,59)));
  const night={quiet:true,quietStart:at(23),quietEnd:at(7)};
  assert(quietAt(night,at(23)));assert(quietAt(night,at(6,59)));assert(!quietAt(night,at(7)));assert(!quietAt(night,at(12)));
  assert(quietAt({quiet:true,quietStart:at(5),quietEnd:at(5)},at(12)));
});

test('a notice held during quiet hours is shown by the next timer run after quiet ends',()=>{
  const extra={quiet:true,quietStart:at(23),quietEnd:at(7)},attempted=new Set(),notices=[deadline];
  assert.deepEqual(planNotices({notices,extra,minutes:at(6,59),attempted}),[]);
  // 백엔드 상태가 바뀌지 않아도 대기 알림이 남아 있으므로 타이머가 다시 판정한다.
  assert(hasWaitingNotices(notices,attempted));
  assert.deepEqual(planNotices({notices,extra,minutes:at(7),attempted}),[{action:'show',notice:deadline}]);
  const meal={id:'m1',kind:'meal'};
  assert.deepEqual(planNotices({notices:[meal],extra,minutes:at(6),attempted}),[{action:'show',notice:meal}]);
});

test('notices already shown, delivered or waiting for a failure retry are not repeated',()=>{
  const attempted=new Set(['n1']);
  assert(!hasWaitingNotices([deadline],attempted));assert.deepEqual(planNotices({notices:[deadline],attempted}),[]);
  attempted.delete('n1');assert(hasWaitingNotices([deadline],attempted));
  assert(!hasWaitingNotices([{...deadline,delivered:true}],new Set()));assert(!hasWaitingNotices(undefined,new Set()));
  assert.deepEqual(planNotices({notices:[deadline],attempted,supported:false}),[]);
});

test('disabled kinds, stale updates and hidden-only notices are acknowledged without a banner',()=>{
  const updates={id:'u1',kind:'updates',updateVersion:'0.5.0'},hiddenOnly={id:'h1',kind:'answers',hiddenOnly:true};
  assert.deepEqual(planNotices({notices:[deadline],prefs:{deadlines:false}}),[{action:'ack',notice:deadline}]);
  assert.deepEqual(planNotices({notices:[deadline],extra:{deadlines:false}}),[{action:'ack',notice:deadline}]);
  assert.deepEqual(planNotices({notices:[updates],isNewerUpdate:()=>false}),[{action:'ack',notice:updates}]);
  assert.deepEqual(planNotices({notices:[hiddenOnly],mainVisible:true}),[{action:'ack',notice:hiddenOnly}]);
  assert.deepEqual(planNotices({notices:[hiddenOnly],mainVisible:false}),[{action:'show',notice:hiddenOnly}]);
});

test('retry timer runs within a minute, never keeps the app alive and can stop',()=>{
  assert(NOTICE_RETRY_MILLIS<=60000);assert.equal(NOTICE_FAILURE_RETRY_MILLIS,60000);
  const calls=[];let unref=false,cleared=null;const handle={unref:()=>{unref=true;}};
  const timers={setInterval:(run,ms)=>{calls.push(ms);handle.run=run;return handle;},clearInterval:timer=>{cleared=timer;}};
  let runs=0;const stop=startNoticeRetry(()=>runs++,{timers});
  assert.deepEqual(calls,[NOTICE_RETRY_MILLIS]);assert(unref);handle.run();assert.equal(runs,1);
  stop();assert.equal(cleared,handle);
});
