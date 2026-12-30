const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// Only a single internally issued guest visit can exercise the immutable in-process source.
class NativeSearchFixture {
    constructor(directory) { this.directory=directory; this.issued=false; this.accepted=null; this.grant=null; }
    checkedDirectory() {
        const root=path.join(os.tmpdir(),'IVIDS-ReleaseProof','scratch');
        const d=this.directory;
        if (typeof d!=='string'||path.dirname(d)!==root||!/^desktop-parity-[a-f0-9]{32}$/.test(path.basename(d))) return false;
        try { const marker=path.join(d,'guest-fixture.marker'); return fs.realpathSync(root)===root&&fs.realpathSync(d)===d&&fs.realpathSync(marker)===marker&&fs.statSync(marker).isFile()&&fs.statSync(marker).size===20&&fs.readFileSync(marker,'utf8')==='synthetic data only\n'; } catch { return false; }
    }
    guestCurrent() {
        if(!this.checkedDirectory()) return false;
        const library=path.join(this.directory,'library-v1.json');
        try { if(fs.realpathSync(library)!==library||fs.statSync(library).size>65536) return false; const data=JSON.parse(fs.readFileSync(library,'utf8')); return data.activeId==='anon'&&Array.isArray(data.profiles)&&data.profiles.length===1&&data.profiles[0].id==='anon'; } catch { return false; }
    }
    issue(settings, directory, session, owner, ownerIsCurrent) {
        if (this.issued||owner!=='anon'||!ownerIsCurrent()||directory!==this.directory||!this.guestCurrent()||settings.account!=null||settings.resume?.section!=='Search'||settings.resume.query!==''||Object.keys(settings.resume).sort().join(',')!=='query,section'||!(/^[a-f0-9-]{36}$/).test(session)) return null;
        const token=crypto.randomBytes(32).toString('hex');
        const digest=crypto.createHash('sha256').update(token).digest('hex');
        const grant={version:1,owner:'anon',session,tokenDigest:digest};
        const file=path.join(directory,'native-search-grant.json');
        fs.writeFileSync(file,JSON.stringify(grant),{flag:'wx',mode:0o600});
        if(fs.realpathSync(file)!==file) return null;
        this.grant=JSON.stringify(grant);
        this.issued=true;
        return {IVIDS_NATIVE_SEARCH_PROOF:'fixed-v1',IVIDS_SEARCH_TOKEN:token};
    }
    accept(code,marker,mounted,stopReason,owner,ownerIsCurrent) {
        if (!this.issued||this.accepted||code!==0||marker!==''||mounted!==true||stopReason!==null||owner!=='anon'||!ownerIsCurrent()||!this.guestCurrent()) return false;
        try {
            for(const name of ['native-search-grant.json','native-search-claim.json']) { const file=path.join(this.directory,name); if(fs.realpathSync(file)!==file||!fs.statSync(file).isFile()||fs.statSync(file).size!==Buffer.byteLength(this.grant)||fs.readFileSync(file,'utf8')!==this.grant) return false; }
            const file=path.join(this.directory,'native-search-receipt.json');
            if(fs.realpathSync(file)!==file||fs.statSync(file).size>4096) return false;
            const proof=JSON.parse(fs.readFileSync(file,'utf8'));
            const expected={loadMore:true,card:true,back:true,restored:true,order:['tv:1','movie:1','movie:2','tv:3'],counts:{movie1:1,tv1:1,movie2:1,tv2:1,details:1}};
            if(JSON.stringify(proof)!==JSON.stringify(expected)) return false;
            for(const name of ['empty','results','detail','restored']) { const img=path.join(this.directory,'native-search-'+name+'.png'); if(fs.realpathSync(img)!==img||fs.statSync(img).size<1024||fs.statSync(img).size>16*1024*1024||fs.readFileSync(img).toString('ascii',1,4)!=='PNG') return false; }
            this.accepted=proof; return true;
        } catch { return false; }
    }
}
module.exports={NativeSearchFixture};
