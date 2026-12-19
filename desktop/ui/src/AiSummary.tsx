import {Button,TextButton,Checkbox} from '@montage-ui/core';
import type {State} from './types';
import {command} from './types';
import {Dialog} from './Dialogs';

/** 공지 알림 AI 요약(2026-12-07, Android와 같은 문구). 저장값 null = 아직 안 물음 = 끔. */
export const AI_SUMMARY_TITLE='공지 알림 AI 요약';
export const AI_SUMMARY_DESC='시험·과제·보강 같은 일정 공지가 오면 비서가 일시·장소·준비물을 짧게 정리해 알려줘요. 공지 내용이 내 ChatGPT 계정으로 OpenAI에 전달되고 ChatGPT 사용량이 조금 들어요. 끄면 PC 안에서 찾은 일시·장소만 보여 줘요.';
export const saveAiSummary=(on:boolean)=>command({action:'schoolSettings',settings:{aiSummary:on}});

/** 설정·첫 실행 안내의 알림 단계에 함께 보이는 스위치. */
export function AiSummaryPreference({state}:{state:State}) {
  return <div className="ai-summary-preference"><label className="check-label"><Checkbox aria-label={AI_SUMMARY_TITLE} checked={state.school.settings.aiSummary===true} onCheckedChange={saveAiSummary}/>{AI_SUMMARY_TITLE}</label><p className="muted">{AI_SUMMARY_DESC}</p></div>;
}

/** 기존 사용자에게 한 번 묻는다: 아직 고르지 않았고, 공지 알림이 켜져 있고, ChatGPT에 로그인했을 때. 닫기도 "안 쓸래요". */
export const aiSummaryPromptPending=(state:State)=>state.school.settings.aiSummary==null&&state.agenda.settings.announcements&&state.loggedIn;
export function AiSummaryPrompt({onClose}:{onClose:()=>void}) {
  function choose(on:boolean){saveAiSummary(on);onClose();}
  return <Dialog open title="공지 알림을 AI로 요약할까요?" onClose={()=>choose(false)} footer={<><TextButton color="assistive" onClick={()=>choose(false)}>안 쓸래요</TextButton><Button onClick={()=>choose(true)}>켜기</Button></>}>
    <section className="meal-preferences"><p>{AI_SUMMARY_DESC}</p><p className="muted">연결 · 설정 → 알림과 펫에서 언제든 바꿀 수 있어요.</p></section>
  </Dialog>;
}
