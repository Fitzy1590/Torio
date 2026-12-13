// Renders palette.png and contact sheets into ../
const { chromium } = require('playwright'); const path=require('path');
(async()=>{const b=await chromium.launch();const pg=await (await b.newContext({deviceScaleFactor:1})).newPage();
 const u=f=>'file://'+path.resolve(__dirname,f);
 await pg.setViewportSize({width:1680,height:900});await pg.goto(u('palette.html'));await pg.waitForSelector('body[data-ready]');
 console.log(JSON.stringify(await pg.evaluate(()=>window.__contrast)));
 await pg.screenshot({path:path.resolve(__dirname,'../palette-typography.png'),fullPage:true});
 for(const [m,f] of [['all','contact-sheet.png'],['player','compare-players.png']]){
  await pg.setViewportSize({width:1200,height:800});await pg.goto(u('contact.html')+'?m='+m);await pg.waitForSelector('body[data-ready]');
  await pg.screenshot({path:path.resolve(__dirname,'..',f),fullPage:true});}
 await b.close()})();
