// Scratch: Chromium's CPU (every process of it) over 10 s at rest, with the tenets file's GIF in view, and without it.
const { chromium } = require('playwright');
const gif = 'https://i.pinimg.com/originals/b6/03/87/b60387ca59bbe2c1f6681cfe6cdfb25f.gif';
const page = (img) => `data:text/html,<!doctype html><body style="background:%231e1e1e;color:%23ddd;font:14px sans-serif">
<h1>Project tenets</h1><p>Text above the picture.</p>${img ? `<img src="${gif}">` : ''}<p>Text below.</p></body>`;
async function cpu(cdp) { const { processInfo } = await cdp.send('SystemInfo.getProcessInfo'); return processInfo.reduce((t, p) => t + p.cpuTime, 0); }
(async () => {
  for (const headless of [true]) for (const img of [true, false, true, false]) {
    const b = await chromium.launch({ headless });
    const cdp = await b.newBrowserCDPSession();
    const p = await (await b.newContext({ viewport: { width: 1400, height: 820 } })).newPage();
    await p.goto(page(img)); await p.waitForLoadState('networkidle'); await p.waitForTimeout(3000);
    const c0 = await cpu(cdp), t0 = Date.now();
    await p.waitForTimeout(10000);
    const s = (Date.now() - t0) / 1000, c = (await cpu(cdp)) - c0;
    console.log(`browser ${img ? 'gif' : 'text only'}: ${(100 * c / s).toFixed(1)}% of a core over ${s.toFixed(1)} s`);
    await b.close();
  }
})();
