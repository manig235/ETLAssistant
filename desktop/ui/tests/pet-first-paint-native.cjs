// Exercise the real Electron window with a deterministic delay in the pet renderer.
const {_electron: electron} = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

async function run() {
  const source = path.resolve(process.env.YOUNGMIN_SMOKE_APP || path.join(__dirname, '..'));
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'youngmini-pet-first-paint-'));
  const ui = path.join(root, 'ui');
  const data = path.join(root, 'data');
  let app;
  try {
    fs.mkdirSync(ui);
    fs.mkdirSync(data);
    fs.copyFileSync(path.join(source, 'package.json'), path.join(ui, 'package.json'));
    fs.cpSync(path.join(source, 'electron'), path.join(ui, 'electron'), {recursive: true});
    fs.cpSync(fs.realpathSync(path.join(source, 'dist')), path.join(ui, 'dist'), {recursive: true});
    fs.writeFileSync(path.join(data, 'appearance.json'), JSON.stringify({pet: false}));
    fs.writeFileSync(path.join(data, 'agenda.json'), JSON.stringify({settings: {onboarded: true}}));
    fs.writeFileSync(path.join(data, 'school.json'), JSON.stringify({settings: {updates: false}}));

    const indexPath = path.join(ui, 'dist/index.html');
    const index = fs.readFileSync(indexPath, 'utf8');
    const [entryTag, entryPath] = index.match(/<script type="module" crossorigin src="([^"]+)"><\/script>/) || [];
    assert(entryTag, 'Build the Vite renderer before running this test');
    fs.writeFileSync(indexPath, index.replace(entryTag, '<script type="module" src="./pet-paint-gate.mjs"></script>'));
    fs.writeFileSync(path.join(ui, 'dist/pet-paint-gate.mjs'), `
      if (new URLSearchParams(location.search).has('pet')) {
        document.documentElement.dataset.waitingForPetPaint = 'true';
        await new Promise(resolve => window.addEventListener('paint-pet', resolve, {once: true}));
      }
      await import(${JSON.stringify(entryPath)});
    `);

    app = await electron.launch({
      executablePath: process.env.YOUNGMIN_SMOKE_EXE,
      args: [ui],
      env: {...process.env, YOUNGMIN_DATA_HOME: data},
      timeout: 30000
    });
    const main = await app.firstWindow();
    await main.waitForFunction(async () => window.youngmini && (await window.youngmini.getState()).state.ready);
    const opened = app.waitForEvent('window', {timeout: 15000});
    await main.evaluate(() => window.youngmini.control('pet', true));
    const pet = await opened;
    const petWindow = await app.browserWindow(pet);
    await pet.waitForFunction(() => document.documentElement.dataset.waitingForPetPaint === 'true');
    assert.equal(await petWindow.evaluate(window => window.isVisible()), false, 'The pet must stay hidden before its renderer paints');

    await main.evaluate(() => window.youngmini.control('pet', false));
    await pet.evaluate(() => window.dispatchEvent(new Event('paint-pet')));
    await pet.locator('.pet-character').waitFor({state: 'attached'});
    await pet.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
    assert.equal(await petWindow.evaluate(window => window.isVisible()), false, 'A pending paint must respect a later disable');

    await main.evaluate(() => window.youngmini.control('pet', true));
    const painted = await petWindow.evaluate(async window => ({
      visible: window.isVisible(),
      cornerAlpha: (await window.webContents.capturePage()).toBitmap()[3]
    }));
    assert.deepEqual(painted, {visible: true, cornerAlpha: 0});
    console.log('PASS: first pet frame is transparent and pending paint respects the visibility setting.');
  } finally {
    if (app) await app.close();
    assert.equal(path.dirname(root), path.resolve(os.tmpdir()));
    fs.rmSync(root, {recursive: true, force: true, maxRetries: 20, retryDelay: 100});
  }
}

run().catch(error => { console.error(error); process.exitCode = 1; });
