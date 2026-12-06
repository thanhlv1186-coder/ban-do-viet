import { chromium } from "playwright";
const views = [["hanoi",21.028,105.85,14],["laichau",22.39,103.47,12],["mienbac",21.5,105.5,7],["hoangsa",16.5,112.0,7],["truongsa",9.5,114.0,6],["vietnam",16,107,5]];
const b = await chromium.launch(); const pg = await b.newPage({viewport:{width:540,height:960}});
for (const [n,la,lo,z] of views) {
  await pg.goto(`http://127.0.0.1:8080/preview/index.html?lat=${la}&lon=${lo}&z=${z}`);
  try { await pg.waitForFunction(()=>document.title==="READY",{timeout:60000}); } catch(e) { console.log("timeout",n); }
  await pg.screenshot({path:`shots/${n}.png`}); console.log("ok",n);
}
await b.close();
