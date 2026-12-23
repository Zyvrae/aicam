// node render.js  -> viewfinder-states.png (all five) and one png per state
const {chromium}=require('playwright'),path=require('path');(async()=>{const b=await chromium.launch(),p=await b.newPage({viewport:{width:2220,height:995},deviceScaleFactor:2});
p.on('pageerror',e=>{console.error(e);process.exitCode=1});await p.goto('file://'+path.join(__dirname,'index.html'));await p.waitForFunction('document.title=="done"');
await p.screenshot({path:path.join(__dirname,'viewfinder-states.png')});
const out=process.argv[2];if(out)for(const[i,s]of['idle','scanning','guiding','ready','recording'].entries())await p.screenshot({path:path.join(out,s+'.png'),clip:{x:24+i*440,y:24,width:412,height:915}});await b.close()})()
