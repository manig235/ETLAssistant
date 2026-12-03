// Real packaged Windows shell; isolated app data and mocked login APIs avoid changing startup.
const {_electron:electron}=require('playwright');
const {expect}=require('@playwright/test');
const fs=require('node:fs'),path=require('node:path'),os=require('node:os'),assert=require('node:assert/strict');
(async()=>{
  const data=fs.mkdtempSync(path.resolve(__dirname,'../../build/startup-native-'));
  const chatId='00000000-0000-4000-8000-000000000001';
  const address='https://example.test/guide?part=1#introduction';
  fs.writeFileSync(path.join(data,'appearance.json'),JSON.stringify({pet:false}));
  fs.writeFileSync(path.join(data,'school.json'),JSON.stringify({settings:{updates:false}}));
  fs.writeFileSync(path.join(data,'agenda.json'),JSON.stringify({settings:{onboarded:true}}));
  fs.mkdirSync(path.join(data,'chats'));
  fs.writeFileSync(path.join(data,'chats',chatId+'.json'),JSON.stringify({
    id:chatId,title:'링크 확인',thread:null,files:[],draft:'',
    messages:[{id:'reply',role:'assistant',text:`[수업 자료](${address})`}],
  }));
  let app;
  try {
    app=await electron.launch({executablePath:process.env.YOUNGMIN_SMOKE_EXE,args:['--startup'],env:{...process.env,YOUNGMIN_DATA_HOME:data},timeout:30000});
    console.log('Packaged startup fixture launched');
    const page=await app.firstWindow();await page.waitForFunction(()=>!!window.youngmini);
    await page.waitForFunction(async()=>(await window.youngmini.getState()).state.ready,{},{timeout:60000});
    assert.equal(await app.evaluate(({BrowserWindow})=>BrowserWindow.getAllWindows()[0].isVisible()),false);
    await app.evaluate(({app})=>{
      globalThis.login={openAtLogin:false,executableWillLaunchAtLogin:false};globalThis.loginWrites=[];
      app.getLoginItemSettings=()=>globalThis.login;
      app.setLoginItemSettings=options=>{globalThis.loginWrites.push(options);globalThis.login={openAtLogin:options.openAtLogin,executableWillLaunchAtLogin:options.enabled&&options.openAtLogin};};
    });
    await page.evaluate(()=>window.youngmini.control('show'));
    assert.equal(await app.evaluate(({BrowserWindow})=>BrowserWindow.getAllWindows()[0].isVisible()),true);
    await page.getByRole('button',{name:'연결 · 설정',exact:true}).click();
    const toggle=page.getByRole('checkbox',{name:'Windows 로그인 시 자동 실행',exact:true});
    await toggle.click();await page.waitForFunction(async()=>(await window.youngmini.getState()).shell.startup.enabled);assert.equal((await page.evaluate(()=>window.youngmini.getState())).shell.startup.enabled,true);
    const writes=await app.evaluate(()=>globalThis.loginWrites);
    assert.equal(writes.length,1);assert.equal(writes[0].path,path.resolve(process.env.YOUNGMIN_SMOKE_EXE));assert.deepEqual(writes[0].args,['--startup']);
    await toggle.click();await page.waitForFunction(async()=>!(await window.youngmini.getState()).shell.startup.enabled);assert.equal((await page.evaluate(()=>window.youngmini.getState())).shell.startup.enabled,false);
    console.log('PASS: packaged Windows --startup stays hidden with a ready backend; show opens settings; trusted IPC enables/disables the installed executable. No startup registry was changed.');

    await app.evaluate(({dialog,shell})=>{
      const fixture=globalThis.links={prompts:[],opened:[],answer:null};
      dialog.showMessageBox=(_parent,options)=>{
        fixture.prompts.push(options);
        return new Promise(resolve=>{fixture.answer=resolve;});
      };
      shell.openExternal=async url=>{fixture.opened.push(url);};
    });
    const readLinks=()=>app.evaluate(()=>({prompts:globalThis.links.prompts,opened:globalThis.links.opened}));
    await page.getByRole('button',{name:'버그 신고 ↗',exact:true}).click();
    await expect.poll(async()=>(await readLinks()).opened).toEqual(['https://open.kakao.com/o/sR3ebBYi']);
    assert.equal((await readLinks()).prompts.length,0);
    await page.getByRole('dialog').getByRole('button',{name:'완료',exact:true}).click();
    await page.getByRole('button',{name:'링크 확인',exact:true}).click();
    const link=page.getByRole('link',{name:'수업 자료',exact:true});
    await link.click();
    await expect.poll(async()=>(await readLinks()).prompts.length).toBe(1);
    const [prompt]=(await readLinks()).prompts;
    assert.equal(prompt.message,'https://example.test');
    assert.equal(prompt.detail,address);
    assert.equal(prompt.defaultId,prompt.cancelId);
    assert.equal(prompt.buttons[prompt.cancelId],'취소');
    await app.evaluate(()=>globalThis.links.answer({response:0}));

    await link.press('Enter');
    await expect.poll(async()=>(await readLinks()).prompts.length).toBe(2);
    assert.equal((await readLinks()).opened.length,1);
    await app.evaluate(()=>globalThis.links.answer({response:1}));
    await expect.poll(async()=>(await readLinks()).opened).toEqual(['https://open.kakao.com/o/sR3ebBYi',address]);
    console.log('PASS: packaged Markdown links show the destination, cancel without opening, and open only after confirmation.');
  } finally {
    if(app)await app.close().catch(()=>{});
    await fs.promises.rm(data,{recursive:true,force:true,maxRetries:40,retryDelay:100}).catch(error=>console.warn('Fixture cleanup:',error.message));
  }
})().catch(error=>{console.error(error);process.exitCode=1;});
