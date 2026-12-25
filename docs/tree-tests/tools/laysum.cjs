const fs=require("fs");
const fam=f=>/_poplar/.test(f)?"poplar":f.replace(/_bees_0002_leaf_litter|_bees_\d+|_bees|_leaf_litter|_no_vine|_planted|_bonemeal|_creaking|_0002/g,"");
const load=file=>{const m={};fs.readFileSync(file,"utf8").trim().split(/\r?\n/).slice(1).forEach(l=>{const c=l.split(",");const g=+c[2];const b=g<=2?"0-2":g<=5?"3-5":"6-10";
 const k=fam(c[0])+"|"+b;const a=m[k]=m[k]||[0,0,0,0,0,0,0,0,0];const v=c.slice(3).map(Number);for(let i=0;i<9;i++)a[i]+=v[i];});return m;};
const o=load(process.argv[2]),n=load(process.argv[3]);
const p=(a,b)=>b?Math.round(100*a/b)+"%":"-";
const fmt=a=>({felled:p(a[1],a[0]),logsLeft:p(a[2],a[0]),lvLeft:p(a[4],a[3]),nbrLogs:p(a[5],a[0]),nbrLv:a[0]?Math.round(a[7]/a[0]):"-"});
console.log("tree             gaps   felled      floatLogs   ownLeavesLeft  nbrLogCuts   nbrLeaves/cut   (old -> new)");
const keys=[...new Set(Object.keys(n))].sort((x,y)=>{const [fx,bx]=x.split("|"),[fy,by]=y.split("|");return fx.localeCompare(fy)||["0-2","3-5","6-10"].indexOf(bx)-["0-2","3-5","6-10"].indexOf(by);});
for(const k of keys){const a=fmt(o[k]||[0,0,0,0,0,0,0,0,0]),b=fmt(n[k]);const [f,g]=k.split("|");
 console.log(f.padEnd(17)+g.padEnd(7)+(a.felled+"->"+b.felled).padEnd(12)+(a.logsLeft+"->"+b.logsLeft).padEnd(12)+(a.lvLeft+"->"+b.lvLeft).padEnd(15)+(a.nbrLogs+"->"+b.nbrLogs).padEnd(13)+(a.nbrLv+"->"+b.nbrLv));}
