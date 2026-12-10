'use strict';
const $=id=>document.getElementById(id);
let password='',database=0,cursor='0',currentKey=null,currentType='string',last=null,activeView='overview',historyIndex=0,setupRequired=false;
const samples=[],history=[];
const fmt=n=>Number(n||0).toLocaleString();
const bytes=n=>{n=Number(n||0);return n<1024?n+' B':n<1048576?(n/1024).toFixed(1)+' KB':(n/1048576).toFixed(1)+' MB';};
const headers=()=>password?{Authorization:'Bearer '+password}:{};
function notice(message,error=false){$('notice').textContent=message;$('notice').className=error?'error':'';$('notice').hidden=false;clearTimeout(notice.timer);notice.timer=setTimeout(()=>$('notice').hidden=true,6000);}
async function fetchJSON(url,options={}){
  const response=await fetch(url,{...options,headers:{...headers(),...options.headers}});
  if(response.status===401){password='';$('auth').hidden=false;throw Error('Enter the database password to connect.');}
  const body=await response.json();if(body.setupRequired){setupRequired=true;$('deployment-setup').hidden=false;}
  if(!response.ok)throw Error(body.error||'Request failed');return body;
}
function encode(parts){const enc=new TextEncoder(),segments=[enc.encode('*'+parts.length+'\r\n')];for(const value of parts){const b=enc.encode(String(value));segments.push(enc.encode('$'+b.length+'\r\n'),b,enc.encode('\r\n'));}let length=segments.reduce((n,b)=>n+b.length,0),out=new Uint8Array(length),offset=0;for(const b of segments){out.set(b,offset);offset+=b.length;}return out;}
async function command(...parts){const body=await fetchJSON('/api/command?db='+database,{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:encode(parts)});if(body.result&&body.result.error)throw Error(body.result.error);return body.result;}
function show(view){activeView=view;document.querySelectorAll('.view').forEach(el=>el.hidden=el.id!==view);document.querySelectorAll('.nav').forEach(el=>el.classList.toggle('active',el.dataset.view===view));$('breadcrumb').textContent={overview:'Overview',explorer:'Data explorer',terminal:'Command terminal',operations:'Persistence & config'}[view];if(view==='explorer')loadKeys(true);if(view==='terminal')$('command-input').focus();}
document.querySelectorAll('.nav').forEach(button=>button.addEventListener('click',()=>show(button.dataset.view)));
document.querySelectorAll('.nav').forEach(button=>button.addEventListener('click',()=>window.scrollTo({top:0})));
$('open-explorer').onclick=()=>show('explorer');
for(let i=0;i<16;i++){const option=document.createElement('option');option.value=i;option.textContent='db'+i;$('database').append(option);}
$('database').onchange=()=>{database=Number($('database').value);$('terminal-db').textContent=database;currentKey=null;$('editor-form').hidden=true;$('collection-value').hidden=true;loadKeys(true);};
async function refresh(){
  if(setupRequired||(!$('auth').hidden&&!password))return;
  try{
    const m=await fetchJSON('/api/status');$('auth').hidden=true;$('status-dot').classList.add('online');$('connection-text').textContent='Connected';$('address').textContent=m.connection_label||'127.0.0.1:'+m.tcp_port;
    const now=performance.now(),total=Number(m.total_commands_processed),ops=last?Math.max(0,(total-last.total)/((now-last.at)/1000)):0;last={total,at:now};samples.push(ops);if(samples.length>60)samples.shift();
    $('metric-keys').textContent=fmt(m.keys);$('metric-memory').textContent=bytes(m.stored_payload_bytes);$('metric-ops').textContent=last&&samples.length>1?fmt(Math.round(ops)):'—';
    const hits=Number(m.keyspace_hits),misses=Number(m.keyspace_misses);$('metric-hit').textContent=hits+misses?((hits/(hits+misses))*100).toFixed(1)+'%':'—';
    $('uptime').textContent=Math.floor(Number(m.uptime_in_seconds)/3600)+'h '+Math.floor(Number(m.uptime_in_seconds)%3600/60)+'m '+Number(m.uptime_in_seconds)%60+'s';
    $('clients').textContent=fmt(m.connected_clients);$('expired').textContent=fmt(m.expired_keys);$('evicted').textContent=fmt(m.evicted_keys);$('heap').textContent=bytes(m.jvm_heap_used_bytes);
    $('health').textContent=m.persistence_healthy==='true'?'HEALTHY':'WRITE BLOCKED';$('config-policy').textContent=m.eviction_policy;$('config-limit').textContent=Number(m.max_payload_bytes)===0?'Unlimited':bytes(m.max_payload_bytes);$('config-persistence').textContent=m.persistence_healthy==='true'?'Healthy':'Failed · repair storage';
    const max=Math.max(1,...samples),points=samples.map((n,i)=>[10+i*580/Math.max(1,samples.length-1),145-n/max*125]);$('chart-line').setAttribute('points',points.map(p=>p.join(',')).join(' '));$('chart-area').setAttribute('d','M10,150 L'+points.map(p=>p.join(',')).join(' L')+' L'+points.at(-1)[0]+',150 Z');$('activity').querySelector('text').textContent='Peak '+Math.round(max)+' commands/s';
  }catch(error){$('status-dot').classList.remove('online');$('connection-text').textContent='Disconnected';if(!$('auth').hidden)return;notice(error.message,true);}
}
$('auth-form').onsubmit=async event=>{event.preventDefault();password=$('password').value;$('password').value='';await refresh();};
async function loadKeys(reset){
  try{
    if(reset){cursor='0';$('key-rows').replaceChildren();}
    const result=await command('SCAN',cursor,'MATCH',$('search').value||'*','COUNT','100');cursor=result[0];
    for(const key of result[1]){
      const [type,ttl]=await Promise.all([command('TYPE',key),command('TTL',key)]);if(type==='none')continue;
      const tr=document.createElement('tr'),name=document.createElement('td'),button=document.createElement('button');button.className='key-button';button.textContent=key||'(empty key)';button.onclick=()=>inspect(key,type);name.append(button);tr.append(name);
      for(const text of [type,ttl===-1?'Persistent':ttl+'s']){const td=document.createElement('td');td.textContent=text;tr.append(td);}$('key-rows').append(tr);
    }
    const count=$('key-rows').children.length;$('key-count').textContent='('+count+' shown)';$('empty-keys').hidden=count>0;$('empty-keys').textContent=cursor==='0'?'No matching keys in this database. Create one to get started.':'No matches on this page. Load more to keep scanning.';$('load-more').hidden=cursor==='0';
  }catch(error){notice(error.message,true);}
}
$('search-form').onsubmit=event=>{event.preventDefault();loadKeys(true);};$('refresh-keys').onclick=()=>loadKeys(true);$('load-more').onclick=()=>loadKeys(false);
async function inspect(key,type){
  try{
    currentKey=key;currentType=type;$('selected-key').textContent=key||'(empty key)';$('selected-type').textContent=type.toUpperCase();$('edit-key').value=key;$('edit-key').readOnly=true;$('edit-ttl').value='';$('edit-ttl').parentElement.hidden=type!=='string';$('delete-key').hidden=false;
    $('editor-description').textContent='UTF-8 display. Use the Java SDK or a RESP client to inspect arbitrary binary content without conversion.';$('editor-form').hidden=false;$('edit-value').parentElement.hidden=type!=='string';$('save-key').hidden=type!=='string';
    const read={string:['GET',key],list:['LRANGE',key,'0','99'],hash:['HGETALL',key],set:['SMEMBERS',key],zset:['ZRANGE',key,'0','99','WITHSCORES']}[type];
    const value=await command(...read);$('collection-value').hidden=type==='string';if(type==='string')$('edit-value').value=value??'';else $('collection-value').textContent=JSON.stringify(value,null,2);
  }catch(error){notice(error.message,true);}
}
$('new-key').onclick=()=>{currentKey=null;currentType='string';$('selected-key').textContent='New string';$('selected-type').textContent='STRING';$('editor-form').hidden=false;$('edit-key').readOnly=false;$('edit-key').value='';$('edit-value').value='';$('edit-ttl').value='';$('edit-ttl').parentElement.hidden=false;$('edit-value').parentElement.hidden=false;$('save-key').hidden=false;$('collection-value').hidden=true;$('delete-key').hidden=true;$('edit-key').focus();};
$('editor-form').onsubmit=async event=>{
  event.preventDefault();try{const key=$('edit-key').value,ttl=$('edit-ttl').value;const args=['SET',key,$('edit-value').value];if(ttl)args.push('EX',ttl);else if(currentKey!==null)args.push('KEEPTTL');await command(...args);notice('String saved.');$('delete-key').hidden=false;await loadKeys(true);await inspect(key,'string');refresh();}catch(error){notice(error.message,true);}
};
$('delete-key').onclick=async()=>{if(currentKey===null||!confirm('Delete key '+JSON.stringify(currentKey)+'?'))return;try{await command('DEL',currentKey);currentKey=null;$('editor-form').hidden=true;$('collection-value').hidden=true;$('selected-key').textContent='Key deleted';await loadKeys(true);refresh();}catch(error){notice(error.message,true);}};
function tokenize(line){const tokens=[];let token='',quote='',escape=false,started=false;for(const c of line){if(escape){token+=({n:'\n',r:'\r',t:'\t'}[c]??c);escape=false;started=true;}else if(c==='\\'){escape=true;started=true;}else if(quote){if(c===quote)quote='';else token+=c;}else if(c==='"'||c==="'"){quote=c;started=true;}else if(/\s/.test(c)){if(started){tokens.push(token);token='';started=false;}}else{token+=c;started=true;}}if(quote||escape)throw Error('Unclosed quote or escape.');if(started)tokens.push(token);if(!tokens.length)throw Error('Enter a command.');return tokens;}
function terminalLine(text,className){const line=document.createElement('div');line.textContent=text;line.className=className;$('terminal-output').append(line);while($('terminal-output').children.length>300)$('terminal-output').firstElementChild.remove();$('terminal-output').scrollTop=$('terminal-output').scrollHeight;}
$('terminal-form').onsubmit=async event=>{event.preventDefault();const line=$('command-input').value;$('command-input').value='';let parts;try{parts=tokenize(line);}catch(error){terminalLine(error.message,'terminal-error');return;}if(parts[0].toUpperCase()!=='AUTH'){history.push(line);terminalLine('db'+database+' > '+line,'terminal-command');}else terminalLine('AUTH [redacted]','terminal-command');historyIndex=history.length;try{const result=await command(...parts);terminalLine(result===null?'(nil)':typeof result==='object'?JSON.stringify(result,null,2):String(result),'terminal-result');refresh();}catch(error){terminalLine('(error) '+error.message,'terminal-error');}};
$('command-input').onkeydown=event=>{if(event.key==='ArrowUp'||event.key==='ArrowDown'){event.preventDefault();historyIndex=Math.max(0,Math.min(history.length,historyIndex+(event.key==='ArrowUp'?-1:1)));$('command-input').value=history[historyIndex]||'';}};
$('clear-terminal').onclick=()=>$('terminal-output').replaceChildren();
$('seed').onclick=async()=>{const button=$('seed');button.disabled=true;try{for(const c of [['SET','demo:session:aditya','active','EX','3600'],['HSET','demo:profile','name','Aditya','role','Backend engineer'],['RPUSH','demo:cart','Mechanical keyboard','Java book'],['SADD','demo:skills','Java','Databases','Concurrency'],['ZADD','demo:leaderboard','2500','Aditya','1800','Alex','2100','Sam']])await command(...c);notice('Demo dataset created in db'+database+'.');$('search').value='demo:*';show('explorer');refresh();}catch(error){notice(error.message,true);}finally{button.disabled=false;}};
$('checkpoint').onclick=async()=>{const button=$('checkpoint');button.disabled=true;try{await command('SAVE');notice('Snapshot saved and journal compacted.');refresh();}catch(error){notice(error.message,true);}finally{button.disabled=false;}};
refresh();setInterval(()=>{if(!document.hidden)refresh();},2000);
