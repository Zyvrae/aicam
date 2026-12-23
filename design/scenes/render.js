// node design/scenes/render.js : draws the sample scenes into the app's resources
const {chromium}=require('playwright'),fs=require('fs'),path=require('path');(async()=>{const b=await chromium.launch(),p=await b.newPage();p.on('pageerror',e=>{console.error(e);process.exitCode=1});
await p.goto('file://'+path.join(__dirname,'index.html'));for(const n of['dusk','snow','night','market']){const d=await p.evaluate(n=>{draw(n);return c.toDataURL('image/webp',.86)},n);
fs.writeFileSync(path.join(__dirname,'../../app/src/main/res/drawable-nodpi',`scene_${n}.webp`),Buffer.from(d.split(',')[1],'base64'))}await b.close()})()
