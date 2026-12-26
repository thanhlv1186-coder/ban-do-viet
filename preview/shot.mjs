import { chromium } from "playwright";
const views = [["street_hanoi",21.028,105.85,15,"street"],["street_laichau",22.39,103.47,13,"street"],["street_mienbac",21.5,105.5,8,"street"],["dark_hanoi",21.028,105.85,15,"dark"]];
const b = await chromium.launch(); const pg = await b.newPage({viewport:{width:540,height:960}});
for (const [n,la,lo,z,th] of views) {
  await pg.goto(`http://127.0.0.1:8080/preview/index.html?lat=${la}&lon=${lo}&z=${z}&theme=${th}`);
  try { await pg.waitForFunction(()=>document.title==="READY",{timeout:60000}); } catch(e) { console.log("timeout",n); }
  await pg.screenshot({path:`shots/${n}.png`}); console.log("ok",n);
}
await b.close();
