const fs=require('node:fs'),http=require('node:http'),crypto=require('node:crypto');
const ts=fs.readFileSync('tests/fixtures/guide-test.ts'),mp4=fs.readFileSync('scratch/live-release-069/fixture.mp4');
function sha(bytes){return crypto.createHash('sha256').update(bytes).digest('hex')};if(sha(ts)!=='f3ff67f303b641769a16a0adca37e80b8968150d10d0037ab5ef21b5076b5cc3'||sha(mp4)!=='416163260cd483f732462491f13eda2123826dc6f8b6984e31a664bb801c11f4')throw Error('fixture hash mismatch');
const manifest=(variant)=>Buffer.from('#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:4.000,\nnative-proof.ts'+(variant?'?case=variant':'')+'\n#EXT-X-ENDLIST\n');
http.createServer((req,res)=>{
 const u=new URL(req.url,'http://127.0.0.1:17861');const key=u.pathname+u.search;let bytes,type;
 if(!['GET','HEAD'].includes(req.method)){res.writeHead(405);return res.end()}
 if(key==='/native-proof.m3u8'){bytes=manifest(false);type='application/vnd.apple.mpegurl'}
 else if(key==='/native-proof.m3u8?case=variant'){bytes=manifest(true);type='application/x-mpegURL'}
 else if(key==='/native-proof.ts'||key==='/native-proof.ts?case=variant'){bytes=ts;type='video/mp2t'}
 else if(key==='/native-proof.mp4'){bytes=mp4;type='video/mp4'}
 else {res.writeHead(404);return res.end()}
 let start=0,end=bytes.length-1,code=200;const range=req.headers.range;
 let headers={'Content-Type':type,'Cache-Control':'no-store','Accept-Ranges':'bytes'};
 if(range){const m=/^bytes=(\d*)-(\d*)$/.exec(range);if(!m||(!m[1]&&!m[2])){res.writeHead(416,{'Content-Range':'bytes */'+bytes.length});return res.end()};if(!m[1]){start=Math.max(0,bytes.length-Number(m[2]));}else{start=Number(m[1]);if(m[2])end=Math.min(end,Number(m[2]))};if(!Number.isSafeInteger(start)||!Number.isSafeInteger(end)||start>end||start>=bytes.length){res.writeHead(416,{'Content-Range':'bytes */'+bytes.length});return res.end()};code=206;headers['Content-Range']=`bytes ${start}-${end}/${bytes.length}`;}
 headers['Content-Length']=String(end-start+1);console.log(req.method+' '+key+' '+(range||'-')+' '+code+' '+headers['Content-Length']);res.writeHead(code,headers);res.end(req.method==='HEAD'?undefined:bytes.subarray(start,end+1));
}).listen(17861,'127.0.0.1',()=>console.log('fixed native witness ready'));
