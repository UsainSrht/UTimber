const fs=require("fs");
const sec=(f,title)=>{const L=fs.readFileSync(f,"utf8").split(/\r?\n/);const i=L.findIndex(l=>l.startsWith(title));const out={};
 for(let j=i+2;j<L.length&&L[j].trim()&&!L[j].startsWith("===");j++){const m=L[j].match(/^(.{34})\s+(\d+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)\s+(\S+)/);if(m)out[m[1].trim()]=m.slice(2);}return out;};
const title=process.argv[2];
// usage: node rtcmp.cjs "=== A. CUT AT EVERY BOTTOM LOG, PER TRUNK" old.txt new.txt
const o=sec(process.argv[3]||"RT_old.txt",title),n=sec(process.argv[4]||"RT_new.txt",title);
console.log("".padEnd(26)+"cuts".padEnd(6)+"felled".padEnd(12)+"floatLog%".padEnd(11)+"nbrLog%".padEnd(11)+"nbrLeaf5+%".padEnd(12)+"avgNbrLeaf".padEnd(13)+"ownLeft%".padEnd(11)+"floatCap%".padEnd(11)+"avgMs");
for(const k of Object.keys(n)){const a=o[k]||[],b=n[k];const c=(i,w)=>((a[i]||"-")+">"+b[i]).padEnd(w);
 console.log(k.padEnd(26)+b[0].padEnd(6)+c(1,12)+c(2,11)+c(4,11)+c(6,12)+c(7,13)+c(8,11)+c(9,11)+c(10,10));}
