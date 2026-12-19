import {test,expect,type Page} from '@playwright/test';
import type {State,Session} from '../src/types';
import {initialState} from '../src/types';
const a='00000000-0000-4000-8000-000000000001',b='00000000-0000-4000-8000-000000000002';
const session=(id:string,title:string,projectId='integrated'):Session=>({id,title,projectId,draft:'',model:'sol',effort:'high',phase:'idle',status:'대화를 시작해 보세요',error:null,unread:false,updatedAt:1,artifacts:[],draftImages:[],pdfBusy:false,messages:[]});
const base=():State=>({...structuredClone(initialState),starting:false,ready:true,loggedIn:true,etlConnected:true,activeChatId:a,visibleChatIds:[a],courses:[{id:10,name:'전기에너지변환',term:'2026-2'},{id:11,name:'선형대수학',term:'2026-2'}],projects:[initialState.projects[0],{id:'course-10',name:'전기에너지변환',kind:'course',courseIds:[10],instructions:''}],models:[{model:'sol',displayName:'GPT-6.1-Sol',isDefault:true,defaultEffort:'medium',efforts:[{effort:'low',description:'빠르게'},{effort:'medium',description:'보통'},{effort:'high',description:'깊게'},{effort:'xhigh',description:'매우 깊게'}]}],sessions:[session(a,'시험 대비'),session(b,'개념 질문','course-10')],agenda:{personal:[],academic:[],notices:[],settings:{onboarded:true,deadlines:true,announcements:true,grades:true,personal:true,completion:true}},school:{...structuredClone(initialState.school),settings:{...initialState.school.settings,aiSummary:false}}});
async function mount(page:Page,state:State,pet=false,home=false) {
  await page.addInitScript(({state:s,home})=>{
    let current=s;let shell:any={pet:true,displayName:'영민이',petMotion:'system',openChat:home?0:1};const shellListeners:((v:unknown)=>void)[]=[];const listeners:((v:unknown)=>void)[]=[];const emit=()=>listeners.forEach(fn=>fn(structuredClone(current)));
    const select=(id:string)=>{const chat=current.sessions.find(c=>c.id===id)!;current.activeChatId=id;current.activeProjectId=chat.projectId;current.visibleChatIds=[id];shell.openChat++;shellListeners.forEach(fn=>fn({...shell}));};
    Object.assign(window,{__shellPush:(value:unknown)=>{Object.assign(shell,value);shellListeners.forEach(fn=>fn({...shell}));},__commands:[],__controls:[],__imports:[],__push:(next:State)=>{current=next;emit();},youngmini:{getState:async()=>({state:structuredClone(current),shell:{...shell}}),onState:(fn:(s:unknown)=>void)=>{listeners.push(fn);return()=>{};},onShell:(fn:(v:unknown)=>void)=>{shellListeners.push(fn);return()=>{};},readArtifact:async(id:string)=>{const f=current.sessions.flatMap(s=>[...s.artifacts,...s.draftImages]).find(a=>a.id===id);return f&&/\.(png|jpg)$/i.test(f.name)?{kind:'image',mime:'image/png',bytes:Uint8Array.from(atob('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a/8sAAAAASUVORK5CYII='),c=>c.charCodeAt(0))}:{kind:'text',text:`미리보기 ${id}\n자료 내용입니다.`};},importImages:async(chatId:string,images:{name:string;bytes:Uint8Array}[])=>{(window as any).__imports.push({chatId,names:images.map(i=>i.name)});current.sessions.find(s=>s.id===chatId)!.draftImages.push(...images.map(i=>({id:crypto.randomUUID(),name:i.name,path:'uploads/test.png',bytes:i.bytes.length,kind:'attachment',messageId:null})));emit();},command:async(c:any)=>{(window as any).__commands.push(c);switch(c.action){
      case 'openChat':select(c.chatId);break;
      case 'renameChat':current.sessions.find(s=>s.id===c.chatId)!.title=c.title;break;
      case 'deleteChat':{current.sessions=current.sessions.filter(s=>s.id!==c.chatId);if(current.activeChatId===c.chatId&&current.sessions.length)select(current.sessions[0].id);break;}
      case 'openProject':{let chat=current.sessions.find(s=>s.projectId===c.projectId);if(!chat){chat={...current.sessions[0],id:crypto.randomUUID(),projectId:c.projectId,title:'새 대화',messages:[],artifacts:[],draft:''};current.sessions.push(chat);}select(chat.id);break;}
      case 'newChat':{const id=crypto.randomUUID();current.sessions.push({...current.sessions[0],id,projectId:c.projectId||current.activeProjectId,title:'새 대화',draft:'',messages:[],artifacts:[],draftImages:[]});select(id);break;}
      case 'setDraft':current.sessions.find(s=>s.id===c.chatId)!.draft=c.text;break;
      case 'setChoice':Object.assign(current.sessions.find(s=>s.id===c.chatId)!,{model:c.model,effort:c.effort});break;
      case 'schoolSettings':Object.assign(current.school.settings,c.settings);break;
      case 'courseMode':current.school.courseModes[c.courseId]=c.mode;break;
      case 'approveWrite':current.approvals=current.approvals.filter(a=>a.id!==c.id);break;
      case 'saveClass':current.school.timetable.courses.push({...c.item,course_id:-123});break;
      case 'saveScore':current.school.stats.push({...c.item,id:'manual:test',source:'manual',my_score:c.item.my_score??null,points_possible:c.item.points_possible??null,position:'상위 약 10~20%'});break;
      case 'settings':Object.assign(current.agenda.settings,c.settings);break;
      case 'mealSettings':{const m=current.meal.settings,v=c.settings;if(v.decision)m.decision=v.decision;if(v.restaurants)m.restaurants=v.restaurants;if(v.enabled)Object.assign(m.enabled,v.enabled);if(v.minutes)Object.assign(m.minutes,v.minutes);if('weekends' in v)m.weekends=v.weekends;if(v.later||m.decision!=='UNDECIDED')current.meal.askNow=false;current.meal.active=m.decision==='ON'&&m.restaurants.length>0;break;}
      case 'saveProject':{const id=c.projectId||crypto.randomUUID();current.projects.push({id,name:c.name,kind:'custom',courseIds:c.courseIds,instructions:c.instructions});break;}
      case 'savePersonal':{const item={...c.item,id:c.item.id||crypto.randomUUID()};current.agenda.personal=current.agenda.personal.filter(i=>i.id!==item.id).concat(item);break;}
      case 'completePersonal':current.agenda.personal.find(i=>i.id===c.id)!.done=c.done;break;
      case 'deletePersonal':current.agenda.personal=current.agenda.personal.filter(i=>i.id!==c.id);break;
      case 'readAnnouncement':{const n=current.agenda.announcements?.find(n=>n.id===c.id);if(n)n.read=true;break;}case 'hideAssignment':{const i=current.agenda.academic.findIndex(x=>x.id===c.id);if(i>=0){const [x]=current.agenda.academic.splice(i,1);(current.agenda.hiddenAssignments||=[]).push({id:x.id,title:x.title,course:x.course,due:x.due});}break;}case 'unhideAssignment':{current.agenda.hiddenAssignments=(current.agenda.hiddenAssignments||[]).filter(h=>h.id!==c.id);break;}
      case 'removeImage':{const chat=current.sessions.find(s=>s.id===c.chatId)!;chat.draftImages=chat.draftImages.filter(i=>i.id!==c.imageId);break;}
      case 'noticeAck':{const n=current.agenda.notices.find(n=>n.id===c.id);if(n){n.read=c.read;n.delivered=true;}break;}
    }emit();},control:async(...args:unknown[])=>{(window as any).__controls.push(args);if(args[0]==='deferUpdate'&&shell.update){shell.update.remindAt=Date.now()+86400000;shellListeners.forEach(fn=>fn({...shell}));}if(args[0]==='displayName'){shell.displayName=String(args[1]);shellListeners.forEach(fn=>fn({...shell}));}if(args[0]==='appIcon'){shell.appIcon=String(args[1]);shellListeners.forEach(fn=>fn({...shell}));}if(args[0]==='petMotion'){shell.petMotion=String(args[1]);shellListeners.forEach(fn=>fn({...shell}));}}}});
  },{state,home});
  await page.goto('/'+(pet?'?pet=1':''));await expect(page.locator(pet?'.pet-shell':'.workspace')).toBeVisible();
}
const commands=(page:Page,action:string)=>page.evaluate(action=>(window as any).__commands.filter((c:any)=>c.action===action),action);

test('startup preference reads the Windows state and sends an explicit toggle',async({page})=>{
  await mount(page,base());
  await page.evaluate(()=>(window as any).__shellPush({startup:{supported:true,enabled:false,error:null}}));
  await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();
  const toggle=page.getByRole('checkbox',{name:'Windows 로그인 시 자동 실행',exact:true});
  await expect(toggle).not.toBeChecked();await toggle.click();
  await expect.poll(()=>page.evaluate(()=>(window as any).__controls)).toContainEqual(['startup',true]);
  await page.evaluate(()=>(window as any).__shellPush({startup:{supported:true,enabled:true,error:null}}));
  await expect(toggle).toBeChecked();
  await page.evaluate(()=>(window as any).__shellPush({startup:{supported:true,enabled:false,error:'자동 실행 설정을 저장하지 못했어요.'}}));
  await expect(toggle).not.toBeChecked();await expect(page.getByRole('alert')).toContainText('자동 실행 설정');
});

test('session icons rename and confirm deletion while protecting working sessions',async({page})=>{
  const s=base();s.sessions.push(session('00000000-0000-4000-8000-000000000003','작업 중'));s.sessions[2].pdfBusy=true;
  await mount(page,s);await expect(page.getByRole('button',{name:'작업 중 삭제',exact:true})).toBeDisabled();
  await page.getByRole('button',{name:'시험 대비 이름 바꾸기',exact:true}).click();await page.getByLabel('세션 이름',{exact:true}).fill('기말 정리');await page.getByRole('dialog').getByRole('button',{name:'저장',exact:true}).click();await expect(page.getByRole('button',{name:'기말 정리',exact:true})).toBeVisible();
  await page.getByRole('button',{name:'기말 정리 삭제',exact:true}).click();await page.getByRole('dialog').getByRole('button',{name:'취소',exact:true}).click();expect(await commands(page,'deleteChat')).toEqual([]);
  await page.getByRole('button',{name:'기말 정리 삭제',exact:true}).click();await page.getByRole('dialog').getByRole('button',{name:'삭제',exact:true}).click();await expect.poll(()=>commands(page,'deleteChat')).toContainEqual({action:'deleteChat',chatId:a});await expect(page.getByRole('button',{name:'기말 정리',exact:true})).toHaveCount(0);
});

test('startup IPC state renders before backend output and fills missing older fields',async({page})=>{
  const cold=structuredClone(initialState) as Partial<State>;delete cold.projects;delete cold.agenda;
  const errors:string[]=[];page.on('pageerror',e=>errors.push(e.message));
  await mount(page,cold as State);
  await expect(page.getByRole('button',{name:'통합 프로젝트',exact:true})).toBeVisible();
  await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await expect(page.getByRole('dialog').getByRole('heading',{name:'영민이 설정',exact:true})).toBeVisible();await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();
  await page.evaluate(s=>(window as any).__push(s),base());await expect(page.getByTestId('chat-'+a)).toBeVisible();expect(errors).toEqual([]);
});

test('unexpected rendering error leaves a visible recovery screen',async({page})=>{
  await mount(page,base());await page.evaluate(()=>(window as any).__push({projects:[null]}));
  await expect(page.getByRole('alert')).toContainText('화면을 표시하지 못했어요');await expect(page.getByRole('button',{name:'다시 불러오기',exact:true})).toBeVisible();
});

test('settings header and fixed footer stay in viewport at desktop, narrow and short sizes',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();
  for(const [width,height,label] of [[1560,980,'desktop'],[720,720,'narrow'],[1000,500,'short']] as const){
    await page.setViewportSize({width,height});const dialog=page.getByRole('dialog');const title=dialog.getByText('영민이 설정',{exact:true});const done=dialog.getByRole('button',{name:'완료',exact:true});
    await expect(title).toBeVisible();await expect(done).toBeInViewport();const box=await title.boundingBox();const frame=await dialog.boundingBox();expect(box!.x-frame!.x).toBeGreaterThanOrEqual(20);expect(box!.y-frame!.y).toBeGreaterThanOrEqual(12);
    await dialog.locator('.dialog-body').evaluate(el=>el.scrollTop=el.scrollHeight);await expect(done).toBeInViewport();await expect(dialog.getByRole('button',{name:'영민이 설정 닫기'})).toBeInViewport();
    await page.screenshot({path:`../build/reports/settings-${label}.png`});
  }
  await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('projects switch a single visible chat while other sessions continue and drafts survive',async({page})=>{
  const state=base();state.sessions[0].phase='running';await mount(page,state);await expect(page.locator('.chat-pane')).toHaveCount(1);
  await page.getByRole('button',{name:'전기에너지변환',exact:true}).click();await expect(page.getByTestId('chat-'+b)).toBeVisible();await expect(page.getByText('1개 작업 중')).toBeVisible();
  const input=page.getByRole('textbox',{name:'개념 질문 메시지'});await input.fill('작성하던 질문');
  await page.getByRole('button',{name:'통합 프로젝트',exact:false}).first().click();await expect(page.getByTestId('chat-'+a)).toBeVisible();await expect(page.getByRole('button',{name:'중지',exact:true})).toBeEnabled();
  await page.getByRole('button',{name:'전기에너지변환',exact:true}).click();await expect(page.getByRole('textbox')).toHaveValue('작성하던 질문');
  await page.getByRole('button',{name:'＋ 새 대화',exact:true}).click();await expect(page.locator('.chat-pane')).toHaveCount(1);expect(await commands(page,'interrupt')).toHaveLength(0);
});

test('custom project accepts multiple courses and shared instructions',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'프로젝트 추가',exact:true}).click();const dialog=page.getByRole('dialog');await dialog.getByLabel('프로젝트 이름',{exact:true}).fill('기말 공부방');
  await dialog.getByRole('checkbox',{name:'전기에너지변환',exact:true}).check();await dialog.getByRole('checkbox',{name:'선형대수학',exact:true}).check();await dialog.getByLabel('프로젝트 공통 지침').fill('풀이 과정을 자세하게');await dialog.getByRole('button',{name:'저장',exact:true}).click();
  await expect.poll(()=>commands(page,'saveProject')).toEqual([{action:'saveProject',projectId:null,name:'기말 공부방',instructions:'풀이 과정을 자세하게',courseIds:[10,11]}]);await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('effort remains independent across sessions',async({page})=>{
  await mount(page,base());await page.getByLabel('추론 강도',{exact:true}).click();await page.getByRole('option',{name:'매우 높음',exact:true}).click();await expect.poll(()=>commands(page,'setChoice')).toEqual([{action:'setChoice',chatId:a,model:'sol',effort:'xhigh'}]);
  await page.getByRole('button',{name:'전기에너지변환',exact:true}).click();await expect(page.getByLabel('추론 강도',{exact:true})).toContainText('높음');await page.getByRole('button',{name:'통합 프로젝트',exact:true}).click();await expect(page.getByLabel('추론 강도',{exact:true})).toContainText('매우 높음');
});

test('Enter sends, Ctrl+Enter inserts a newline, Korean composition does not send',async({page})=>{
  await mount(page,base());const input=page.getByRole('textbox');await input.fill('첫 줄');await input.press('Control+Enter');await input.press('x');await expect(input).toHaveValue('첫 줄\nx');expect(await commands(page,'send')).toHaveLength(0);
  await input.press('Enter');await expect.poll(()=>commands(page,'send')).toEqual([{action:'send',chatId:a,text:'첫 줄\nx'}]);await input.fill('한글 입력');await input.dispatchEvent('compositionstart');await input.press('Enter');expect(await commands(page,'send')).toHaveLength(1);await input.dispatchEvent('compositionend');await input.press('Enter');await expect.poll(async()=>(await commands(page,'send')).length).toBe(2);
});

test('only delivered files appear and open in closeable preview tabs',async({page})=>{
  const s=base();s.sessions[0].artifacts=[{id:'f1',name:'기말 대비.md',path:'generated/f1.md',bytes:1200,kind:'generated',messageId:null},{id:'f2',name:'요청한 자료.txt',path:'etl-files/f2.txt',bytes:300,kind:'requested',messageId:null}];await mount(page,s);
  await expect(page.getByRole('button',{name:'강의자료 찾기'})).toHaveCount(0);await expect(page.locator('.preview-panel')).toHaveCount(0);const before=(await page.locator('.chat-pane').boundingBox())!.width;
  await page.getByRole('button',{name:/기말 대비.md/}).click();await expect(page.getByRole('tab',{name:'기말 대비.md'})).toBeVisible();await expect(page.locator('.document-preview')).toContainText('미리보기 f1');
  await page.getByRole('button',{name:/요청한 자료.txt/}).click();await expect(page.getByRole('tab')).toHaveCount(2);await page.getByRole('tab',{name:'기말 대비.md'}).click();await expect(page.locator('.document-preview')).toContainText('미리보기 f1');
  await page.screenshot({path:'../build/reports/preview-tabs.png'});await page.getByRole('button',{name:'미리보기 모두 닫기'}).click();await expect(page.locator('.preview-panel')).toHaveCount(0);expect((await page.locator('.chat-pane').boundingBox())!.width).toBe(before);
});

test('Markdown math tables and PDF action render without loading remote content',async({page})=>{
  const s=base();s.sessions[0].messages=[{id:'answer',role:'assistant',text:String.raw`## Ch4 시험 대비

**정답·핵심 풀이**

균일 공극에서 \(L_{sr}=M\cos\theta\)입니다.

\[
W'_m=\frac12 L_s i_s^2+M i_s i_r\cos\theta+\frac12 L_r i_r^2
\]

| 문항 | 난이도 |
| --- | --- |
| 1 | 기본 |

<img src="https://example.test/track" onerror="window.hacked=true" />` }];const external:string[]=[];page.on('request',r=>{if(!r.url().startsWith('http://127.0.0.1:4179'))external.push(r.url());});await mount(page,s);
  await expect(page.getByRole('heading',{name:'Ch4 시험 대비'})).toBeVisible();await expect(page.locator('.katex')).toHaveCount(2);await expect(page.locator('.katex-error')).toHaveCount(0);await expect(page.locator('.markdown table')).toBeVisible();expect(external).toEqual([]);await page.getByRole('button',{name:'PDF로 받기'}).click();await expect.poll(()=>commands(page,'createPdf')).toEqual([{action:'createPdf',chatId:a,messageId:'answer'}]);await page.screenshot({path:'../build/reports/montage-markdown.png'});
});

test('first run is a simple mobile style greeting followed by account and alert choices',async({page})=>{
  const s=base();s.agenda.settings.onboarded=false;await mount(page,s,true===false,true);
  let dialog=page.getByRole('dialog');await expect(dialog.getByRole('heading')).toContainText('안녕하세요');await expect(dialog.getByRole('heading')).toContainText('영민이예요');await expect(dialog).not.toContainText('공부는 대화로');await expect(dialog).not.toContainText('통합 프로젝트에서는');
  await page.screenshot({path:'../build/reports/welcome-simple.png'});await dialog.getByRole('button',{name:'시작하기',exact:true}).click();await expect(dialog.getByRole('heading',{name:'계정 연결하기'})).toBeVisible();await expect(dialog.getByRole('button',{name:'서울대 로그인으로 연결'})).toBeVisible();await expect(dialog).toContainText('과목을 가져와요.');await expect(dialog).not.toContainText('개인 액세스 토큰을 연결하면');
  await dialog.getByRole('button',{name:'다음',exact:true}).click();await expect(dialog.getByRole('heading',{name:'알림 설정'})).toBeVisible();await expect(dialog).not.toContainText('첫 조회는 기준만 저장');await dialog.getByRole('button',{name:'다음',exact:true}).click();
  await expect(dialog.getByRole('heading',{name:'학식 알림'})).toBeVisible();await expect(dialog.getByRole('button',{name:'완료',exact:true})).toBeDisabled();await dialog.getByRole('button',{name:'건너뛰기',exact:true}).click();await expect(page.getByTestId('home-dashboard')).toBeVisible();
  await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{decision:'DECLINED'}});await expect(page.getByRole('dialog')).toHaveCount(0);
});

test('custom schedule CRUD and grade result inbox work',async({page})=>{
  const s=base();s.agenda.notices=[{id:'grade',kind:'grades',title:'성적 · 전기에너지변환',body:'HW1 · 95',at:Date.now(),chatId:null,url:'https://myetl.snu.ac.kr/courses/10/assignments/20',read:false,delivered:false}];await mount(page,s);await page.getByRole('button',{name:'일정 · 알림'}).click();let dialog=page.getByRole('dialog');await dialog.getByRole('button',{name:'＋ 일정 추가'}).click();await dialog.getByLabel('일정 제목',{exact:true}).fill('기말 시험');await dialog.getByLabel('일정 날짜와 시간').fill('2026-12-10T14:00');await dialog.getByRole('checkbox',{name:'시험 일정',exact:true}).check();await dialog.getByRole('button',{name:'일정 저장',exact:true}).click();await expect(dialog.getByRole('button',{name:/기말 시험 시험/})).toBeVisible();await dialog.getByRole('button',{name:'수정',exact:true}).click();await dialog.getByLabel('일정 제목',{exact:true}).fill('기말 시험 변경');await dialog.getByRole('button',{name:'일정 저장',exact:true}).click();await expect(dialog.getByText('기말 시험 변경',{exact:true})).toBeVisible();await page.screenshot({path:'../build/reports/custom-schedule.png'});
  await dialog.getByRole('checkbox',{name:'기말 시험 변경 완료'}).click();await expect(dialog.getByText('기말 시험 변경',{exact:true})).toHaveCount(0);await dialog.getByRole('checkbox',{name:'완료한 일정 보기'}).check();await dialog.getByRole('button',{name:'기말 시험 변경 삭제'}).click();await dialog.getByRole('button',{name:'삭제',exact:true}).click();await expect.poll(async()=>(await commands(page,'deletePersonal')).length).toBe(1);
  await dialog.getByRole('button',{name:'알림 1',exact:true}).click();await expect(dialog.getByText('HW1 · 95')).toBeVisible();await dialog.getByRole('button',{name:/성적 · 전기에너지변환/}).click();await expect.poll(()=>commands(page,'noticeAck')).toContainEqual({action:'noticeAck',id:'grade',read:true});
});

test('eTL assignments can be hidden one by one, undone and restored from the hidden list',async({page})=>{
  const s=base();const due=Date.now()+2*86400000;s.agenda.academic=[{id:'10:20',title:'중간고사 점수 공개',due,kind:'task',course:'전기에너지변환',done:false,score:null,url:'https://myetl.snu.ac.kr/courses/10/assignments/20'},{id:'10:21',title:'HW3',due,kind:'task',course:'전기에너지변환',done:false,score:null,url:'https://myetl.snu.ac.kr/courses/10/assignments/21'}];
  await mount(page,s);await page.getByRole('button',{name:'일정 · 알림'}).click();const dialog=page.getByRole('dialog');
  await dialog.getByRole('button',{name:'중간고사 점수 공개 나와 관계없는 과제로 숨기기'}).click();await expect.poll(()=>commands(page,'hideAssignment')).toEqual([{action:'hideAssignment',id:'10:20'}]);
  await expect(dialog.getByRole('button',{name:/중간고사 점수 공개/})).toHaveCount(0);await expect(dialog.getByRole('status')).toContainText('숨겼어요');
  await dialog.getByRole('button',{name:'되돌리기',exact:true}).click();await expect.poll(()=>commands(page,'unhideAssignment')).toEqual([{action:'unhideAssignment',id:'10:20'}]);
  await dialog.getByRole('button',{name:'HW3 나와 관계없는 과제로 숨기기'}).click();await dialog.getByRole('button',{name:'숨긴 과제 1개'}).click();await expect(dialog.getByText('성적 알림은 그대로 와요',{exact:false})).toBeVisible();
  await dialog.getByRole('button',{name:'HW3 다시 보이기',exact:true}).click();await expect.poll(async()=>(await commands(page,'unhideAssignment')).length).toBe(2);await expect(dialog.getByRole('button',{name:/숨긴 과제/})).toHaveCount(0);
});

test('pet labels every session with its project and opens the correct session',async({page})=>{
  await page.setViewportSize({width:304,height:600});const s=base();s.sessions[0].phase='running';s.sessions[1].phase='done';s.sessions[1].unread=true;for(let n=3;n<=6;n++)s.sessions.push({...session(`00000000-0000-4000-8000-${String(n).padStart(12,'0')}`,`대화 ${n}`),phase:'running'});await mount(page,s,true);await expect(page.locator('.pet-bubble')).toHaveCount(6);const petBox=await page.locator('.pet-character').boundingBox();for(const bubble of await page.locator('.pet-bubble').all()){const box=await bubble.boundingBox();expect(Math.abs(box!.x+box!.width/2-petBox!.x-petBox!.width/2)).toBeLessThan(1);}await expect(page.getByTestId('pet-'+b)).toContainText('전기에너지변환');await page.getByTestId('pet-'+b).getByRole('button').first().click();await expect.poll(()=>commands(page,'openChat')).toEqual([{action:'openChat',chatId:b}]);await page.screenshot({path:'../build/reports/montage-pet.png',omitBackground:true});
  s.school.settings.theme='dark';await page.evaluate(v=>(window as any).__push(v),s);await expect(page.locator('html')).toHaveAttribute('data-youngmini-theme','dark');for(const el of ['html','body'])await expect(page.locator(el)).toHaveCSS('background-color','rgba(0, 0, 0, 0)');
});

test('pet animates by session state while bubbles and hit target stay centered',async({page})=>{
  await page.setViewportSize({width:304,height:600});await page.emulateMedia({reducedMotion:'no-preference'});const s=base();await mount(page,s,true);
  const pet=page.locator('.pet-character');const target=await pet.boundingBox();
  async function centered(selector:string){const bubble=await page.locator(selector).boundingBox();const box=await pet.boundingBox();expect(box).toEqual(target);expect(Math.abs(bubble!.x+bubble!.width/2-box!.x-box!.width/2)).toBeLessThan(1);expect(bubble!.y+bubble!.height).toBeLessThan(box!.y+10);}
  async function moves(selector:string){const locator=page.locator(selector);await expect.poll(()=>locator.evaluate(el=>el.getAnimations().filter(a=>a.playState==='running').length)).toBeGreaterThan(0);const samples=await locator.evaluate(async el=>{const first=getComputedStyle(el).transform;await new Promise(r=>setTimeout(r,375));return [first,getComputedStyle(el).transform];});expect(samples[0]).not.toBe(samples[1]);}
  await expect(pet).toHaveAttribute('data-motion','idle');await centered('.pet-greeting');await moves('.robot-head');
  await page.mouse.move(target!.x+target!.width/2,target!.y+target!.height/2);await page.mouse.down();await page.mouse.move(target!.x+target!.width/2+14,target!.y+target!.height/2+3);await expect(pet).toHaveAttribute('data-dragging','true');expect(await pet.locator('.robot').evaluate(el=>el.getAnimations({subtree:true}).every(a=>a.playState==='paused'))).toBe(true);await page.mouse.up();await expect(pet).toHaveAttribute('data-dragging','false');
  s.sessions[0]={...s.sessions[0],phase:'running',status:'자료를 읽고 있어요'};await page.evaluate(s=>(window as any).__push(s),s);await expect(pet).toHaveAttribute('data-motion','working');await centered('.pet-bubble');await moves('.robot-arm-left');
  s.sessions[0]={...s.sessions[0],phase:'done',status:'답변이 도착했어요',unread:true,updatedAt:2};await page.evaluate(s=>(window as any).__push(s),s);await expect(pet).toHaveAttribute('data-motion','done');await expect(page.locator('.is-celebrating')).toHaveCount(1);await centered('.pet-bubble');
  await page.evaluate(s=>(window as any).__push(s),s);await page.waitForTimeout(1600);await expect(page.locator('.is-celebrating')).toHaveCount(0);await page.evaluate(s=>(window as any).__push(s),s);await expect(page.locator('.is-celebrating')).toHaveCount(0);
  await page.screenshot({path:'../build/reports/pet-motion-done.png',omitBackground:true});
  s.sessions[1].phase='running';await page.evaluate(s=>(window as any).__push(s),s);await expect(pet).toHaveAttribute('data-motion','working');
  s.sessions[1]={...s.sessions[1],phase:'failed',unread:true,error:'연결 오류'};await page.evaluate(s=>(window as any).__push(s),s);await expect(pet).toHaveAttribute('data-motion','failed');await expect(page.locator('.is-celebrating')).toHaveCount(0);
});

test('PDF work animates, successful completion waves once and reduced motion stays quiet',async({page})=>{
  await page.setViewportSize({width:304,height:600});const s=base();await mount(page,s,true);s.sessions[0].pdfBusy=true;await page.evaluate(s=>(window as any).__push(s),s);await expect(page.locator('.pet-character')).toHaveAttribute('data-motion','working');await expect(page.getByText('PDF를 만들고 있어요')).toBeVisible();
  s.sessions[0].artifacts.push({id:'pdf',name:'결과.pdf',kind:'generated',bytes:100,path:'generated/test.pdf',messageId:null});await page.evaluate(s=>(window as any).__push(s),s);s.sessions[0].pdfBusy=false;await page.evaluate(s=>(window as any).__push(s),s);await expect(page.locator('.pet-character')).toHaveAttribute('data-motion','done');await expect(page.locator('.is-celebrating')).toHaveCount(1);
  await page.emulateMedia({reducedMotion:'reduce'});expect(await page.locator('.robot').evaluate(el=>el.getAnimations({subtree:true}).filter(a=>a.playState==='running').length)).toBe(0);
});

test('sidebar has matching outline icons and custom assistant name updates the UI',async({page})=>{
  const s=base();s.sessions[0].messages=[{id:'m',role:'assistant',text:'같이 공부해요'}];await mount(page,s);
  for(const button of await page.locator('.sidebar-bottom>button').all()){await expect(button.locator('svg')).toHaveAttribute('fill','none');expect(await button.evaluate(el=>parseFloat(getComputedStyle(el).fontSize))).toBeGreaterThanOrEqual(15);}
  await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await page.getByRole('textbox',{name:'비서 이름',exact:true}).fill('공부 친구');await page.getByRole('button',{name:'이름 저장',exact:true}).click();await expect(page.getByRole('button',{name:'공부 친구 종료',exact:true})).toBeVisible();await expect(page.getByRole('heading',{name:'공부 친구 설정',exact:true})).toBeVisible();await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();await expect(page.locator('.brand')).toContainText('공부 친구');await expect(page.locator('.assistant-name')).toHaveText('공부 친구');await expect(page).toHaveTitle('공부 친구');await page.screenshot({path:'../build/reports/custom-name-outline.png'});
});

test('one random example is stable per session and uses the projects course scope',async({page})=>{
  await mount(page,base());const example=page.getByRole('button',{name:'예시 질문 사용'});await expect(example).toHaveCount(1);const text=(await example.innerText()).replace('↗','').trim();await example.click();await expect(page.getByRole('textbox')).toHaveValue(text);
  await page.getByRole('button',{name:'전기에너지변환',exact:true}).click();await expect(example).toHaveCount(1);const scoped=(await example.innerText()).replace('↗','').trim();expect(scoped.startsWith('전기에너지변환')||scoped==='이번 주에 할 공부를 같이 계획해줘').toBe(true);
  await page.getByRole('button',{name:'통합 프로젝트',exact:true}).click();await expect(example).toContainText(text);await expect(page.getByRole('textbox')).toHaveValue(text);
  const choices=new Set<string>([text]);for(let n=0;n<20;n++){await page.getByRole('button',{name:'＋ 새 대화',exact:true}).click();await expect(example).toHaveCount(1);choices.add(await example.innerText());}expect(choices.size).toBeGreaterThan(1);
});

test('photos attach, survive session switches, send without text and preview image results',async({page})=>{
  const s=base();await mount(page,s);const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a/8sAAAAASUVORK5CYII=','base64');
  await page.getByLabel('사진 파일 선택').setInputFiles({name:'문제.png',mimeType:'image/png',buffer:png});await expect(page.locator('.draft-images img')).toHaveCount(1);await expect(page.getByRole('button',{name:'보내기 ↑',exact:true})).toBeEnabled();
  await page.getByRole('button',{name:'전기에너지변환',exact:true}).click();await expect(page.locator('.draft-images img')).toHaveCount(0);await page.getByRole('button',{name:'통합 프로젝트',exact:true}).click();await expect(page.locator('.draft-images img')).toHaveCount(1);
  await page.getByRole('button',{name:'보내기 ↑',exact:true}).click();await expect.poll(()=>commands(page,'send')).toEqual([{action:'send',chatId:a,text:''}]);
  s.sessions[0].messages=[{id:'question',role:'user',text:''},{id:'answer',role:'assistant',text:'사진에서 읽은 내용이에요.'}];s.sessions[0].artifacts=[{id:'input',name:'문제.png',path:'uploads/input.png',bytes:png.length,kind:'attachment',messageId:'question'},{id:'output',name:'풀이.png',path:'etl-files/output.png',bytes:png.length,kind:'requested',messageId:'answer'}];await page.evaluate(s=>(window as any).__push(s),s);
  await expect(page.locator('.message.user img')).toHaveCount(1);await expect(page.locator('.message.assistant img')).toHaveCount(1);await expect.poll(()=>page.locator('.image-card img').evaluateAll(els=>els.every(el=>(el as HTMLImageElement).naturalWidth>0))).toBe(true);
  await page.getByRole('button',{name:/풀이.png/}).click();await expect(page.locator('.preview-image')).toBeVisible();expect(await page.locator('.preview-image').evaluate(el=>(el as HTMLImageElement).naturalWidth)).toBeGreaterThan(0);await page.screenshot({path:'../build/reports/photo-input-output.png'});
});

test('clipboard images and dropped photos attach while excessive selections show an error',async({page})=>{
  await mount(page,base());
  await page.getByRole('textbox').evaluate(el=>{const data=new DataTransfer();data.items.add(new File([new Uint8Array([1,2,3])],'붙여넣기.png',{type:'image/png'}));el.dispatchEvent(new ClipboardEvent('paste',{clipboardData:data,bubbles:true,cancelable:true}));});await expect(page.locator('.draft-images img')).toHaveCount(1);
  await page.locator('.composer').evaluate(el=>{const data=new DataTransfer();data.items.add(new File([new Uint8Array([1,2,3])],'드래그.jpg',{type:'image/jpeg'}));el.dispatchEvent(new DragEvent('drop',{dataTransfer:data,bubbles:true,cancelable:true}));});await expect(page.locator('.draft-images img')).toHaveCount(2);
  await page.getByRole('button',{name:'붙여넣기.png 첨부 취소'}).click();await expect(page.locator('.draft-images img')).toHaveCount(1);
  await page.getByLabel('사진 파일 선택').setInputFiles(Array.from({length:5},(_,i)=>({name:`too-many-${i}.png`,mimeType:'image/png',buffer:Buffer.from([1])})));await expect(page.getByRole('alert')).toContainText('파일은 5개');await expect(page.locator('.draft-images img')).toHaveCount(1);
});

test('pet motion override works when Windows requests reduced motion and persists across states',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'});const s=base();await mount(page,s,true);
  const animations=()=>page.locator('.robot').evaluate(el=>el.getAnimations({subtree:true}).filter(a=>a.playState==='running').length);
  expect(await animations()).toBe(0);
  await page.evaluate(()=>window.youngmini.control('petMotion','on'));await expect(page.locator('.pet-shell')).toHaveAttribute('data-motion-policy','on');await expect.poll(animations).toBeGreaterThan(0);
  s.sessions[0].phase='running';await page.evaluate(s=>(window as any).__push(s),s);await expect(page.locator('.pet-character')).toHaveAttribute('data-motion','working');await expect.poll(animations).toBeGreaterThan(0);
  await page.evaluate(()=>window.youngmini.control('petMotion','off'));await expect.poll(animations).toBe(0);
});

test('settings explains reduced motion and lets the user enable only the pet',async({page})=>{
  await page.emulateMedia({reducedMotion:'reduce'});await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await expect(page.getByText('Windows에서 움직임을 줄이도록 설정되어 있어 펫이 멈춰 있어요. 항상 켜기를 선택하면 펫만 움직여요.')).toBeVisible();
  await page.getByLabel('펫 모션',{exact:true}).click();await page.getByRole('option',{name:'항상 켜기',exact:true}).click();await expect(page.getByLabel('펫 모션',{exact:true})).toContainText('항상 켜기');await expect(page.getByText('Windows에서 움직임을 줄이도록 설정되어 있어 펫이 멈춰 있어요. 항상 켜기를 선택하면 펫만 움직여요.')).toHaveCount(0);
});

test('pet right click opens its menu without starting a drag or opening chat',async({page})=>{
  await mount(page,base(),true);await page.locator('.pet-character').click({button:'right'});
  await expect.poll(()=>page.evaluate(()=>(window as any).__controls.filter((c:any)=>c[0]==='petMenu').length)).toBe(1);
  expect(await page.evaluate(()=>(window as any).__controls.filter((c:any)=>c[0]==='show'||c[0]==='dragStart'))).toEqual([]);
  await expect(page.locator('.pet-character')).toHaveAttribute('data-dragging','false');
});

test('home dashboard separates exams and lets personal tasks update without changing chats',async({page})=>{
  const s=base(),now=Date.now();const today=new Date(now+9*3600000).toISOString().slice(0,10),due=Date.parse(today+'T23:58:00+09:00');
  s.sessions[0].draft='작성하던 질문';s.sessions[1].phase='running';
  s.agenda.personal=[{id:'todo',title:'보고서 개요 쓰기',due,kind:'task',notes:'',reminders:[10],done:false},{id:'exam',title:'선형대수학 기말고사',due:now+3*86400000,kind:'exam',notes:'',reminders:[10],done:false}];
  s.agenda.academic=[{id:'10:1',title:'과제 5 제출',due:now+2*86400000,kind:'task',course:'전기에너지변환',done:false,score:null,url:'https://myetl.snu.ac.kr/courses/10/assignments/1'}];
  s.agenda.announcements=[{id:'10:20',title:'기말 범위 안내',course:'전기에너지변환',at:now-3600000,url:'https://myetl.snu.ac.kr/courses/10/discussion_topics/20',read:false}];
  await mount(page,s,false,true);await expect(page.getByTestId('home-dashboard')).toBeVisible();await expect(page.locator('#home-deadlines')).toContainText('과제 5 제출');await expect(page.locator('#home-deadlines')).not.toContainText('기말고사');await expect(page.locator('.home-exams')).toContainText('선형대수학 기말고사');await expect(page.locator('#home-today')).toContainText('보고서 개요 쓰기');
  await page.locator('#home-today').getByRole('checkbox',{name:'보고서 개요 쓰기 완료'}).check();await expect.poll(()=>commands(page,'completePersonal')).toContainEqual({action:'completePersonal',id:'todo',done:true});await expect(page.locator('#home-deadlines')).not.toContainText('보고서 개요 쓰기');
  await page.getByRole('button',{name:/기말 범위 안내/}).click();await expect.poll(()=>commands(page,'readAnnouncement')).toContainEqual({action:'readAnnouncement',id:'10:20'});await expect(page.locator('#home-announcements')).not.toContainText('기말 범위 안내');await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();
  await page.getByRole('button',{name:'통합 프로젝트',exact:true}).click();await expect(page.getByRole('textbox')).toHaveValue('작성하던 질문');await page.getByRole('textbox').fill('계속 작성 중');await page.getByRole('button',{name:'홈',exact:true}).click();await page.getByRole('button',{name:'통합 프로젝트',exact:true}).click();await expect(page.getByRole('textbox')).toHaveValue('계속 작성 중');expect(await commands(page,'interrupt')).toEqual([]);
});

test('dashboard remains readable at desktop and narrow widths and opens add and notice views',async({page})=>{
  await mount(page,base(),false,true);
  for(const [width,height] of [[1560,980],[1000,720],[720,600]]){await page.setViewportSize({width,height});const sizes=await page.getByTestId('home-dashboard').evaluate(el=>({available:el.clientWidth,content:el.scrollWidth}));expect(sizes.content).toBeLessThanOrEqual(sizes.available+1);await expect(page.getByRole('button',{name:'홈',exact:true})).toBeVisible();await page.screenshot({path:`../build/reports/dashboard-${width}.png`});}
  await page.getByRole('button',{name:'＋ 할 일 추가',exact:true}).click();await expect(page.getByLabel('일정 제목',{exact:true})).toBeVisible();await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();await page.getByRole('button',{name:'알림 기록',exact:true}).click();await expect(page.getByRole('button',{name:'모두 읽음'})).toBeVisible();
});

test('background session selection leaves home even for the same active chat',async({page})=>{
  const s=base();s.sessions[0].phase='running';await mount(page,s,false,true);await page.locator('.home-running').first().click();await expect(page.getByTestId('chat-'+a)).toBeVisible();expect(await commands(page,'interrupt')).toEqual([]);
});

test('eTL login and manual paste are explicit and removed technical copy stays absent',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();const dialog=page.getByRole('dialog');await expect(dialog).not.toContainText('로그인 정보는 Windows 계정으로 암호화');await expect(dialog).not.toContainText('첫 조회는 기준만 저장');await expect(dialog.getByLabel('eTL 액세스 토큰')).toHaveCount(0);await dialog.getByRole('button',{name:'서울대 로그인으로 연결'}).click();await expect.poll(()=>page.evaluate(()=>(window as any).__controls.some((c:any)=>c[0]==='etlLogin'))).toBe(true);await dialog.getByRole('button',{name:'토큰 직접 붙여넣기'}).click();await expect(dialog.getByLabel('eTL 액세스 토큰')).toBeVisible();
});

test('academic dialogs create manual classes and score distributions without moving the chat',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'시간표',exact:true}).click();let d=page.getByRole('dialog');await d.getByRole('button',{name:'수업 추가',exact:true}).click();await d.getByLabel('수업 과목명').fill('직접 수업');await d.getByLabel('월요일 수업').check();await d.getByRole('button',{name:'수업 저장',exact:true}).click();await expect(d.locator('.week-class')).toContainText('직접 수업');await page.screenshot({path:'../build/reports/school-timetable.png'});await d.getByRole('button',{name:'완료',exact:true}).click();await expect(page.getByTestId('chat-'+a)).toBeVisible();
  await page.getByRole('button',{name:'성적 통계',exact:true}).click();d=page.getByRole('dialog');await d.getByRole('button',{name:'통계 추가',exact:true}).click();await d.getByLabel('통계 제목').fill('중간고사');await d.getByLabel('평균',{exact:true}).fill('60');await d.getByRole('button',{name:'통계 저장',exact:true}).click();await expect(d.locator('.score-row')).toContainText('중간고사');await page.screenshot({path:'../build/reports/school-scores.png'});
});
test('write confirmation stays with its session and cancels when leaving the chat',async({page})=>{
  const s=base();s.sessions[0].phase='running';s.approvals=[{id:'request1',chatId:a,title:'일정 추가',preview:'미적분 시험\n12월 10일 14:00',expiresAt:Date.now()+90000},{id:'request2',chatId:b,title:'다른 대화 변경',preview:'다른 내용',expiresAt:Date.now()+90000}];await mount(page,s);await expect(page.getByLabel('비서의 변경 확인')).toContainText('미적분 시험');await expect(page.getByText('다른 대화 변경',{exact:true})).toHaveCount(0);await page.screenshot({path:'../build/reports/write-approval.png'});await page.getByRole('button',{name:'이 내용으로 변경',exact:true}).click();await expect.poll(()=>commands(page,'approveWrite')).toContainEqual({action:'approveWrite',id:'request1',approved:true});
  await page.getByRole('button',{name:'홈',exact:true}).click();await expect.poll(async()=>(await commands(page,'cancelApprovals')).length).toBeGreaterThan(0);
});
test('advanced preferences choose dark mode and keep modal controls visible',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();const d=page.getByRole('dialog');await d.getByLabel('친근한 반말로 대화').check();await d.getByLabel('방해 금지 시간',{exact:true}).check();await expect(d.getByLabel('방해 금지 시작')).toBeVisible();await d.getByRole('combobox',{name:'화면 테마'}).click();await page.getByRole('option',{name:'다크',exact:true}).click();await expect(page.locator('html')).toHaveAttribute('data-youngmini-theme','dark');await page.screenshot({path:'../build/reports/settings-dark.png'});await d.locator('.dialog-body').evaluate(el=>el.scrollTop=el.scrollHeight);await expect(d.getByRole('button',{name:'완료',exact:true})).toBeInViewport();await d.getByRole('button',{name:'버그 신고 ↗'}).click();await expect.poll(()=>page.evaluate(()=>(window as any).__controls)).toContainEqual(['openLink','https://open.kakao.com/o/sR3ebBYi']);
});
test('notice details keep their text after marking read and offer reviewed schedule actions',async({page})=>{
  const s=base();s.agenda.announcements=[{id:'10:20',courseId:10,title:'기말 시험 안내',body:'12월 시험의 범위는 10~17강입니다.',category:'시험',course:'전기에너지변환',at:Date.now()-1000,url:'https://myetl.snu.ac.kr/courses/10/discussion_topics/20',read:false}];await mount(page,s,false,true);await page.getByRole('button',{name:/기말 시험 안내/}).click();const d=page.getByRole('dialog');await expect(d).toContainText('10~17강');await d.getByRole('button',{name:'일정에 기록',exact:true}).click();await expect(d.getByLabel('일정 제목',{exact:true})).toHaveValue('기말 시험 안내');await expect(d.getByRole('checkbox',{name:'시험 일정',exact:true})).toBeChecked();expect((await commands(page,'savePersonal')).length).toBe(0);await page.screenshot({path:'../build/reports/notice-schedule-review.png'});
});

test('custom name restart is available beside exit in settings',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await page.getByLabel('비서 이름',{exact:true}).fill('공부 친구');await page.getByRole('button',{name:'이름 저장',exact:true}).click();const dialog=page.getByRole('dialog');await expect(dialog.getByRole('button',{name:'공부 친구 종료',exact:true})).toBeVisible();await dialog.getByRole('button',{name:'공부 친구 재시작',exact:true}).click();await expect.poll(()=>page.evaluate(()=>(window as any).__controls)).toContainEqual(['restart',undefined]);
});

test('Windows update banner shows reviewed release notes and a version-bound download action',async({page})=>{
  await mount(page,base());await page.evaluate(()=>(window as any).__shellPush({update:{available:{version:'0.5.2',url:'https://github.com/manig235/ETLAssistant/releases/download/windows-v0.5.2/youngmin-windows-x64-v0.5.2.zip',releaseUrl:'https://github.com/manig235/ETLAssistant/releases/tag/windows-v0.5.2',text:'Windows 0.5.2 업데이트가 있어요.',notes:'재시작 개선\n<script>window.hacked=true</script>',bytes:400000000},checking:false,error:null,checkedAt:Date.now(),remindAt:0}}));
  await page.getByRole('button',{name:'업데이트 보기',exact:true}).click();const d=page.getByRole('dialog');await expect(d.getByRole('heading',{name:'Windows 0.5.2 업데이트',exact:true})).toBeVisible();await expect(d).toContainText('재시작 개선');expect(await page.evaluate(()=>(window as any).hacked)).toBeUndefined();await d.getByRole('button',{name:'GitHub에서 받기 ↗',exact:true}).click();await expect.poll(()=>page.evaluate(()=>(window as any).__controls)).toContainEqual(['downloadUpdate','0.5.2']);await page.screenshot({path:'../build/reports/windows-update-prompt.png'});await d.getByRole('button',{name:'나중에 알림',exact:true}).click();await expect(page.getByLabel('Windows 업데이트 알림')).toHaveCount(0);await expect(page.getByTestId('chat-'+a)).toBeVisible();
});
test('Windows update notifications can be disabled in settings',async({page})=>{
  await mount(page,base());await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();const checkbox=page.getByRole('checkbox',{name:'새 Windows 버전 알림',exact:true});await checkbox.uncheck();await expect.poll(()=>commands(page,'schoolSettings')).toContainEqual({action:'schoolSettings',settings:{updates:false}});await expect(checkbox).not.toBeChecked();
});

const mealMenu=()=>({date:'2026-11-30',fetchedAt:Date.parse('2026-11-30T00:10:00Z'),restaurants:[
  {id:'student_center',name:'학생회관식당',phone:'880-5543',meals:{lunch:{items:[{name:'핫커리치킨텐더',price:6000,no_meat:false},{name:'콩나물밥&양념장',price:3000,no_meat:true}],hours:'11:00~14:30',busy:'11:50~12:20',notes:[]},dinner:{items:[{name:'제육김치두루치기',price:6000,no_meat:false}],hours:'17:00~19:00',busy:null,notes:[]}}},
  {id:'b302',name:'302동식당',phone:'880-1939',meals:{lunch:{items:[{name:'목살김치찌개',price:null,no_meat:false}],hours:'11:30~13:30',busy:null,notes:[]}}}]});
const withMeal=(s:State,patch:Partial<State['meal']>={})=>{s.meal={...s.meal,groups:[{area:'학생회관 주변',restaurants:[{id:'student_center',name:'학생회관식당'},{id:'cafeteria3',name:'3식당'}]},{area:'공대 쪽',restaurants:[{id:'b302',name:'302동식당'},{id:'b301',name:'301동식당'}]}],days:[{date:'2026-11-30',label:'오늘',menu:mealMenu()},{date:'2026-12-01',label:'내일',menu:null}],source:'서울대학교 생활협동조합 식단(snuco.snu.ac.kr)',...patch};return s;};
test('first run meal step saves chosen cafeterias and meals',async({page})=>{
  const s=withMeal(base());s.agenda.settings.onboarded=false;await mount(page,s,false,true);const dialog=page.getByRole('dialog');
  await dialog.getByRole('button',{name:'시작하기',exact:true}).click();await dialog.getByRole('button',{name:'다음',exact:true}).click();await dialog.getByRole('button',{name:'다음',exact:true}).click();
  await expect(dialog.getByRole('heading',{name:'자주 가는 식당을 골라 볼까요?'})).toBeVisible();await dialog.getByLabel('302동식당',{exact:true}).check();await dialog.getByLabel('아침 알림',{exact:true}).check();
  await page.screenshot({path:'../build/reports/meal-onboarding.png'});await dialog.getByRole('button',{name:'완료',exact:true}).click();
  await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{decision:'ON',restaurants:['b302'],enabled:{breakfast:true,lunch:true,dinner:true}}});
  await expect(page.getByRole('dialog')).toHaveCount(0);
});
test('notice AI summary is offered once to signed-in users and kept in settings',async({page})=>{
  const s=base();s.school.settings.aiSummary=null;await mount(page,s);const dialog=page.getByRole('dialog');
  await expect(dialog.getByRole('heading',{name:'공지 알림을 AI로 요약할까요?'})).toBeVisible();await expect(dialog).toContainText('OpenAI에 전달');
  await dialog.getByRole('button',{name:'켜기',exact:true}).click();await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect.poll(()=>commands(page,'schoolSettings')).toContainEqual({action:'schoolSettings',settings:{aiSummary:true}});
  await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await expect(page.getByRole('dialog').getByLabel('공지 알림 AI 요약',{exact:true})).toBeChecked();
});
test('notice AI summary is not asked before sign-in and the first-run switch defaults off',async({page})=>{
  const s=base();s.school.settings.aiSummary=null;s.loggedIn=false;s.agenda.settings.onboarded=false;await mount(page,s,false,true);const dialog=page.getByRole('dialog');
  await dialog.getByRole('button',{name:'시작하기',exact:true}).click();await dialog.getByRole('button',{name:'다음',exact:true}).click();
  await expect(dialog.getByLabel('공지 알림 AI 요약',{exact:true})).not.toBeChecked();await dialog.getByRole('button',{name:'다음',exact:true}).click();
  await expect.poll(()=>commands(page,'schoolSettings')).toContainEqual({action:'schoolSettings',settings:{aiSummarySeen:true}});
  await expect(page.getByRole('heading',{name:'공지 알림을 AI로 요약할까요?'})).toHaveCount(0);
});
test('existing users are asked once about cafeterias and can postpone or accept',async({page})=>{
  await mount(page,withMeal(base(),{askNow:true}));let dialog=page.getByRole('dialog');await expect(dialog.getByRole('heading',{name:'학식 메뉴도 알려 드릴까요?'})).toBeVisible();await expect(dialog.getByRole('button',{name:'알림 받기',exact:true})).toBeDisabled();
  await dialog.getByRole('button',{name:'나중에',exact:true}).click();await expect(page.getByRole('dialog')).toHaveCount(0);await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{later:true}});
  await page.reload();dialog=page.getByRole('dialog');await dialog.getByLabel('학생회관식당',{exact:true}).check();await page.screenshot({path:'../build/reports/meal-prompt.png'});await dialog.getByRole('button',{name:'알림 받기',exact:true}).click();
  await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{decision:'ON',restaurants:['student_center']}});await expect(page.getByRole('dialog')).toHaveCount(0);
});
test('meal prompt waits until the first-run guide is closed in another session',async({page})=>{
  const s=withMeal(base(),{askNow:true});s.agenda.settings.onboarded=false;await mount(page,s,false,true);
  await expect(page.getByRole('dialog').getByRole('heading')).toContainText('안녕하세요');await page.getByRole('button',{name:'나중에 설정',exact:true}).click();await expect(page.getByRole('dialog')).toHaveCount(0);
});
test('meal view shows favorites first per meal and refreshes on open',async({page})=>{
  const s=withMeal(base());s.meal.settings={...s.meal.settings,decision:'ON',restaurants:['b302','student_center']};await mount(page,s);
  await page.getByRole('button',{name:'학식',exact:true}).click();const dialog=page.getByRole('dialog');await expect(dialog.getByRole('heading',{name:'학식 메뉴'})).toBeVisible();
  await expect.poll(()=>commands(page,'mealRefresh')).toContainEqual({action:'mealRefresh'});
  await dialog.getByRole('tab',{name:'점심',exact:true}).click();await expect(dialog.locator('.meal-card').first()).toContainText('302동식당');await expect(dialog.locator('.meal-card').nth(1)).toContainText('콩나물밥&양념장 (고기 없음)');await expect(dialog.locator('.meal-card').nth(1)).toContainText('3,000원');
  await page.screenshot({path:'../build/reports/meal-view.png'});
  await dialog.getByRole('tab',{name:'저녁',exact:true}).click();await expect(dialog.locator('.meal-card')).toHaveCount(1);await expect(dialog.locator('.meal-card')).toContainText('제육김치두루치기');
  await dialog.getByRole('tab',{name:'내일',exact:true}).click();await expect(dialog).toContainText('아직 받은 메뉴가 없어요');
  await dialog.getByRole('button',{name:'새로고침',exact:true}).click();await expect.poll(()=>commands(page,'mealRefresh')).toContainEqual({action:'mealRefresh',force:true});
});
test('settings change meal alerts and the app icon color',async({page})=>{
  await mount(page,withMeal(base()));await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();const d=page.getByRole('dialog');
  await d.getByLabel('학식 메뉴 알림 받기',{exact:true}).check();await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{decision:'ON'}});
  await d.getByLabel('301동식당',{exact:true}).check();await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{restaurants:['b301']}});
  await d.getByLabel('점심 알림 시각',{exact:true}).fill('12:10');await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{minutes:{lunch:730}}});
  await d.getByLabel('주말에도 받기',{exact:true}).check();await expect.poll(()=>commands(page,'mealSettings')).toContainEqual({action:'mealSettings',settings:{weekends:true}});
  await d.getByRole('radio',{name:'숲 아이콘'}).click();await expect.poll(()=>page.evaluate(()=>(window as any).__controls)).toContainEqual(['appIcon','forest']);
  await expect(page.locator('html')).toHaveAttribute('data-app-icon','forest');await expect(d.getByRole('radio',{name:'숲 아이콘'})).toHaveAttribute('aria-checked','true');
  await expect(page.locator('.brand .robot .robot-body')).toHaveCSS('fill','rgb(124, 207, 174)');
  await page.screenshot({path:'../build/reports/settings-meal-icon.png'});
});

// 다크 테마에서 라이트용 고정 글자색·배경이 남아 글자가 안 보이던 문제(2026-12-02). 채워진 버튼(Montage 기본 색)과 비활성은 3:1, 그 밖은 4.5:1(큰 글자 3:1).
const lowContrast=(page:Page)=>page.evaluate(()=>{
  const c=document.createElement('canvas').getContext('2d',{willReadFrequently:true})!;
  const rgba=(v:string)=>{c.clearRect(0,0,1,1);c.fillStyle='#0000';c.fillStyle=v;c.fillRect(0,0,1,1);const d=c.getImageData(0,0,1,1).data;return [d[0],d[1],d[2],d[3]/255];};
  const over=(t:number[],b:number[])=>b.map((v,i)=>i<3?t[i]*t[3]+v*(1-t[3]):1);
  const lum=(x:number[])=>x.slice(0,3).reduce((sum,v,i)=>{v/=255;return sum+[.2126,.7152,.0722][i]*(v<=.03928?v/12.92:((v+.055)/1.055)**2.4);},0);
  const bad:string[]=[],walk=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),range=document.createRange();
  for(let n;(n=walk.nextNode());){
    const el=n.parentElement!;range.selectNodeContents(n);const box=range.getBoundingClientRect();
    if(!n.textContent!.trim()||box.width<2||box.height<2||el.closest('.katex-mathml')||!el.checkVisibility({opacityProperty:true,visibilityProperty:true}))continue;
    const layers:number[][]=[];let alpha=1;
    for(let e:Element|null=el;e;e=e.parentElement){const st=getComputedStyle(e),bg=rgba(st.backgroundColor);if(bg[3])layers.push(bg);if(bg[3]>=1)break;alpha*=+st.opacity;}
    const bg=layers.reduceRight((b,t)=>over(t,b),[255,255,255,1]),st=getComputedStyle(el),fg=rgba(st.color);fg[3]*=alpha;
    const x=lum(over(fg,bg)),y=lum(bg),ratio=(Math.max(x,y)+.05)/(Math.min(x,y)+.05),size=parseFloat(st.fontSize),button=el.closest('button');
    const relaxed=size>=24||size>=18.66&&+st.fontWeight>=700||!!el.closest(':disabled')||!!button&&rgba(getComputedStyle(button).backgroundColor)[3]>=1;
    if(ratio<(relaxed?3:4.5))bad.push(`${el.tagName}.${el.className} “${n.textContent!.trim().slice(0,20)}” ${ratio.toFixed(2)}`);
  }
  return bad;
});
test('dark theme keeps visible text readable on home, chat and settings',async({page})=>{
  const s=base(),now=Date.now();s.school.settings.theme='dark';s.sessions[0].error='연결이 잠시 끊겼어요.';
  s.sessions[0].messages=[{id:'q',role:'user',text:'정리해 줘'},{id:'m',role:'assistant',text:'## 시험 범위\n\n**굵게** [eTL](https://myetl.snu.ac.kr) `코드`\n\n> 인용\n\n| 문항 | 난이도 |\n| --- | --- |\n| 1 | 기본 |\n\n```\nx = 2\n```\n\n\\(L=M\\cos\\theta\\)'}];
  s.sessions[0].artifacts=[{id:'f1',name:'기말 대비.md',path:'generated/f1.md',bytes:1200,kind:'generated',messageId:'m'}];
  s.agenda.academic=[{id:'10:1',title:'과제 5',due:now+2*86400000,kind:'task',course:'전기에너지변환',done:false,score:null,url:'https://myetl.snu.ac.kr/courses/10/assignments/1'}];s.agenda.syncError='일부 과목을 확인하지 못했어요.';
  await mount(page,s,false,true);await expect(page.locator('html')).toHaveAttribute('data-youngmini-theme','dark');expect(await lowContrast(page)).toEqual([]);
  await page.getByRole('button',{name:'시험 대비',exact:true}).click();await expect(page.locator('.markdown table')).toBeVisible();expect(await lowContrast(page)).toEqual([]);
  await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();await expect(page.getByRole('dialog')).toBeVisible();expect(await lowContrast(page)).toEqual([]);
});

// README용 화면 두 장(라이트·다크). 평소에는 건너뛰고 README_SHOTS=1일 때만 찍는다.
test.describe('README screenshots',()=>{
  test.skip(!process.env.README_SHOTS,'README_SHOTS=1일 때만 찍어요');
  test.use({viewport:{width:1280,height:800}});
  for(const theme of ['light','dark'])test(`Windows app ${theme}`,async({page,browser})=>{
    const sheet=await browser.newPage();
    await sheet.setContent(`<style>body{font:18px 'Malgun Gothic',sans-serif;margin:56px 60px;color:#1b1d22}h1{font-size:30px;margin:0 0 6px}p.m{color:#6b7280;margin:0 0 26px}h2{font-size:20px;border-bottom:1px solid #d6dae1;padding-bottom:5px;margin:22px 0 10px}ol{padding-left:20px;line-height:1.75}li{margin-bottom:8px}.f{font-family:'Cambria Math',serif}</style>
      <h1>회로이론 기말 대비 모의고사</h1><p class="m">범위: 7~14주차 · 문제 6개 · 풀이 포함</p>
      <h2>1. 2차 회로의 과도 응답</h2><ol><li>RLC 직렬 회로에서 R = 4 Ω, L = 1 H, C = 0.25 F일 때 감쇠 형태를 판별하세요.</li><li>t = 0에서 스위치가 닫힌 뒤 <span class="f">v<sub>C</sub>(t)</span>를 구하세요.</li></ol>
      <h2>2. 페이저와 정현파 정상상태</h2><ol start="3"><li><span class="f">v(t) = 10 cos(100t + 30°)</span> V를 페이저로 나타내세요.</li><li>임피던스 <span class="f">Z = 3 + j4</span> Ω에 흐르는 전류의 크기와 위상을 구하세요.</li></ol>
      <h2>3. 교류 전력</h2><ol start="5"><li>평균 전력, 무효 전력, 역률을 구하세요.</li><li>역률을 0.95로 올리는 데 필요한 병렬 커패시터를 구하세요.</li></ol>`);
    const pdf=await sheet.pdf({format:'A4'});await sheet.close();
    const s=base(),c=s.sessions[0];s.school.settings.theme=theme;
    s.courses=[{id:10,name:'회로이론',term:'2026-2'},{id:11,name:'선형대수학',term:'2026-2'}];
    s.projects=[initialState.projects[0],{id:'course-10',name:'회로이론',kind:'course',courseIds:[10],instructions:''},{id:'course-11',name:'선형대수학',kind:'course',courseIds:[11],instructions:''}];
    s.sessions=[c,session(b,'선형대수 개념 질문','course-11'),session('00000000-0000-4000-8000-000000000003','이번 주 마감')];
    c.title='회로이론 기말 대비';c.projectId='course-10';s.activeProjectId='course-10';
    c.messages=[{id:'q',role:'user',text:'회로이론 기말 범위 정리하고 모의고사 PDF로 만들어줘'},{id:'m',role:'assistant',text:'강의계획서와 7~14주차 강의자료로 범위를 정리했어요.\n\n| 주차 | 범위 |\n| --- | --- |\n| 7~9 | 2차 회로의 과도 응답 |\n| 10~12 | 페이저, 정현파 정상상태 |\n| 13~14 | 교류 전력, 역률 개선 |\n\n범위에 맞춰 문제 6개와 풀이를 PDF로 만들었어요. 오른쪽에서 바로 볼 수 있어요.'}];
    c.artifacts=[{id:'exam',name:'회로이론 기말 모의고사.pdf',path:'generated/exam.pdf',bytes:pdf.length,kind:'generated',messageId:'m'}];
    await page.addInitScript(b64=>{const wait=setInterval(()=>{const api=(window as any).youngmini;if(!api)return;clearInterval(wait);api.readArtifact=async()=>({kind:'pdf',bytes:Uint8Array.from(atob(b64),ch=>ch.charCodeAt(0))});},0);},pdf.toString('base64'));
    await page.route(/\.mjs$/,async r=>{const res=await r.fetch();await r.fulfill({response:res,headers:{...res.headers(),'content-type':'text/javascript'}});}); // serve.cjs는 .mjs 형식을 몰라 PDF.js 워커가 막힌다
    await mount(page,s);
    await page.getByRole('button',{name:/회로이론 기말 모의고사.pdf/}).click();await expect(page.locator('.preview-panel canvas').first()).toBeVisible();await expect(page.getByText('PDF를 읽지 못했어요')).toHaveCount(0);
    await page.locator('.message-scroll').evaluate(el=>el.scrollTop=0);await page.waitForTimeout(800);
    await page.screenshot({path:`../../docs/readme/shots/windows/app-${theme}.png`});
  });
});
