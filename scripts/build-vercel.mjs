import { copyFile, mkdir, readdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root=fileURLToPath(new URL('../',import.meta.url));
const source=path.join(root,'jredis-server/src/main/resources/web');
const output=path.join(root,'vercel-public');
await mkdir(output,{recursive:true});
// Explicit allowlist: no database, JAR, environment file or project source is published.
for(const name of ['index.html','style.css','app.js'])await copyFile(path.join(source,name),path.join(output,name));
const files=await readdir(output);
if(files.some(name=>!['index.html','style.css','app.js'].includes(name)))throw Error('Unexpected file in Vercel output; remove it before deployment.');
console.log('Built JRedis Studio: '+files.join(', '));
