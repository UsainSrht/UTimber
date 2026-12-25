// usage: node mkcfg.cjs in out "tree.key=value" ...
const fs=require("fs");const [,,inp,out,...sets]=process.argv;
let lines=fs.readFileSync(inp,"utf8").split(/\r?\n/);
for(const s of sets){const [path,val]=s.split("=");const [tree,key]=path.split(".");
  let i=lines.findIndex(l=>l==="  "+tree+":");if(i<0)throw "no tree "+tree;
  let j=i+1,done=false;for(;j<lines.length&&(lines[j].startsWith("    ")||lines[j].startsWith("      "));j++){
    if(lines[j].startsWith("    "+key+":")){lines[j]="    "+key+": "+val;done=true;break;}}
  if(!done)throw "no key "+s;}
fs.writeFileSync(out,lines.join("\r\n"));
