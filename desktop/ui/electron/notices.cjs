'use strict';
// Windows 알림 전달 판정(#40). 백엔드는 상태가 바뀔 때만 state를 보내므로(PR #33),
// 방해 금지로 미룬 알림과 표시 실패 재시도는 이 판정을 Electron 타이머로 다시 돌려 보낸다.
const NOTICE_RETRY_MILLIS=15000, NOTICE_FAILURE_RETRY_MILLIS=60000;

/** 방해 금지 중인지. minutes는 KST 자정부터의 분. 시작과 끝이 같으면 하루 종일. */
function quietAt(extra,minutes) {
  if(!extra?.quiet)return false;
  const {quietStart,quietEnd}=extra;
  return quietStart===quietEnd||(quietStart<quietEnd?minutes>=quietStart&&minutes<quietEnd:minutes>=quietStart||minutes<quietEnd);
}

/** 아직 보내지 않았고 지금 표시 중이거나 재시도 대기 중이 아닌 알림이 있는지. */
function hasWaitingNotices(notices,attempted) {return Array.isArray(notices)&&notices.some(notice=>!notice.delivered&&!attempted.has(notice.id));}

/**
 * 이번에 할 일: ack(보내지 않고 처리 완료) 또는 show(Windows 알림 표시). 방해 금지 중이거나
 * 알림을 지원하지 않으면 목록에서 빼 두고 다음 호출 때 다시 본다.
 */
function planNotices({notices=[],prefs={},extra={},minutes=0,attempted=new Set(),mainVisible=false,supported=true,isNewerUpdate=()=>true}) {
  const quiet=quietAt(extra,minutes),plan=[];
  for(const notice of notices) {
    if(notice.delivered||attempted.has(notice.id))continue;
    if(notice.kind==='updates'&&!isNewerUpdate(notice.updateVersion)){plan.push({action:'ack',notice});continue;}
    if(prefs[notice.kind]===false||extra[notice.kind]===false||(notice.hiddenOnly&&mainVisible)){plan.push({action:'ack',notice});continue;}
    if((quiet&&notice.kind!=='meal')||!supported)continue;
    plan.push({action:'show',notice});
  }
  return plan;
}

/** 상태 메시지 없이도 미룬 알림을 다시 보도록 짧은 주기로 run을 부른다. 앱 종료를 막지 않는다. */
function startNoticeRetry(run,{intervalMillis=NOTICE_RETRY_MILLIS,timers=globalThis}={}) {
  const timer=timers.setInterval(run,intervalMillis);timer?.unref?.();
  return ()=>timers.clearInterval(timer);
}

module.exports={NOTICE_RETRY_MILLIS,NOTICE_FAILURE_RETRY_MILLIS,quietAt,hasWaitingNotices,planNotices,startNoticeRetry};
