import { createHash, timingSafeEqual } from 'node:crypto';

const MAX_REQUEST=1024*1024;
const MAX_RESPONSE=3*1024*1024;
class GatewayError extends Error {
  constructor(status,message){super(message);this.status=status;}
}
function reply(res,status,body){
  res.statusCode=status;
  res.setHeader('Content-Type','application/json; charset=utf-8');
  res.setHeader('Cache-Control','no-store');
  res.setHeader('X-Content-Type-Options','nosniff');
  res.end(JSON.stringify(body));
}
function backendURL(value){
  let url;
  try{url=new URL(value);}catch{throw new GatewayError(503,'JREDIS_BACKEND_URL must be a valid HTTPS origin.');}
  if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash||url.pathname!=='/')
    throw new GatewayError(503,'JREDIS_BACKEND_URL must be an HTTPS origin without credentials, query or path.');
  const host=url.hostname.toLowerCase();
  if(host==='localhost'||host.endsWith('.localhost')||host==='[::1]'||host==='0.0.0.0'||/^127\./.test(host))
    throw new GatewayError(503,'The Vercel backend must be a reachable HTTPS server, not localhost.');
  return url;
}
function authenticated(header,digest){
  if(typeof header!=='string'||!header.startsWith('Bearer ')||header.length>1024)return false;
  const actual=createHash('sha256').update(header.slice(7)).digest();
  return timingSafeEqual(actual,Buffer.from(digest,'hex'));
}
async function requestBody(req){
  const length=req.headers['content-length'];
  if(length!==undefined&&(!/^\d+$/.test(String(length))||Number(length)>MAX_REQUEST))throw new GatewayError(413,'Request exceeds 1 MiB.');
  if(Buffer.isBuffer(req.body)||req.body instanceof Uint8Array){
    if(req.body.length>MAX_REQUEST)throw new GatewayError(413,'Request exceeds 1 MiB.');
    return Buffer.from(req.body);
  }
  if(req.body!==undefined&&req.body!==null)throw new GatewayError(400,'A binary RESP body is required.');
  const chunks=[];let total=0;
  for await(const chunk of req){const bytes=Buffer.from(chunk);total+=bytes.length;if(total>MAX_REQUEST)throw new GatewayError(413,'Request exceeds 1 MiB.');chunks.push(bytes);}
  return Buffer.concat(chunks);
}
async function responseBody(response){
  if(Number(response.headers.get('content-length'))>MAX_RESPONSE)throw new GatewayError(502,'Backend response exceeds 3 MiB. Use the Java SDK for large values.');
  const chunks=[];let total=0;
  if(response.body)for await(const chunk of response.body){total+=chunk.length;if(total>MAX_RESPONSE)throw new GatewayError(502,'Backend response exceeds 3 MiB. Use the Java SDK for large values.');chunks.push(Buffer.from(chunk));}
  return Buffer.concat(chunks).toString('utf8');
}

/** Fixed upstream routes, no retries, no redirects and no browser-controlled upstream URLs. */
export function createProxy(route,{env=process.env,fetchImpl=globalThis.fetch}={}){
  if(!['status','command'].includes(route))throw Error('Invalid gateway route');
  return async function handler(req,res){
    try{
      const method=route==='status'?'GET':'POST';
      if(req.method!==method){res.setHeader('Allow',method);reply(res,405,{error:method+' required'});return;}
      if(!env.JREDIS_BACKEND_URL||!env.JREDIS_DASHBOARD_PASSWORD_SHA256){
        reply(res,503,{error:'Configure JREDIS_BACKEND_URL and JREDIS_DASHBOARD_PASSWORD_SHA256 in Vercel, then redeploy.',setupRequired:true});return;
      }
      const digest=env.JREDIS_DASHBOARD_PASSWORD_SHA256;
      if(!/^[0-9a-f]{64}$/i.test(digest))throw new GatewayError(503,'JREDIS_DASHBOARD_PASSWORD_SHA256 must be a 64-character SHA-256 hex digest.');
      const upstream=backendURL(env.JREDIS_BACKEND_URL);
      if(!authenticated(req.headers.authorization,digest)){reply(res,401,{error:'Authentication required'});return;}
      const input=new URL(req.url,'https://dashboard.invalid');
      const forwardedHeaders={Authorization:req.headers.authorization,Accept:'application/json'};
      let body;
      if(route==='command'){
        const origin=req.headers.origin;
        if(origin){
          let parsed;try{parsed=new URL(origin);}catch{throw new GatewayError(403,'Invalid origin');}
          if(parsed.protocol!=='https:'||parsed.host!==req.headers.host||parsed.origin!==origin)throw new GatewayError(403,'Invalid origin');
        }
        if(req.headers['content-type']!=='application/octet-stream')throw new GatewayError(415,'Binary RESP request required');
        const db=input.searchParams.get('db')??'0';
        if(!/^(?:[0-9]|1[0-5])$/.test(db)||input.searchParams.getAll('db').length>1)throw new GatewayError(400,'Database must be 0 through 15');
        upstream.searchParams.set('db',db);
        body=await requestBody(req);
        forwardedHeaders['Content-Type']='application/octet-stream';
      }
      upstream.pathname='/api/'+route;
      const response=await fetchImpl(upstream,{method,headers:forwardedHeaders,body,redirect:'manual',signal:AbortSignal.timeout(10000)});
      if(response.status>=300&&response.status<400)throw new GatewayError(502,'Backend redirects are not allowed. Configure its final HTTPS origin.');
      if(!response.headers.get('content-type')?.includes('application/json'))throw new GatewayError(502,'Backend did not return the JRedis JSON API. Check the HTTPS reverse proxy.');
      let result;
      try{result=JSON.parse(await responseBody(response));}catch(error){if(error instanceof GatewayError)throw error;throw new GatewayError(502,'Invalid backend JSON response');}
      if(route==='status'&&response.ok){
        if(result.jredis_version!=='1.0.0')throw new GatewayError(502,'Backend is not a supported JRedis instance.');
        result.connection_label='Remote JRedis · TCP '+result.tcp_port;
      }
      reply(res,response.status,result);
    }catch(error){
      const status=error instanceof GatewayError?error.status:502;
      reply(res,status,{error:error instanceof GatewayError?error.message:'Backend request failed or timed out. A submitted write may have executed; verify before retrying.',...(status===503?{setupRequired:true}:{})});
    }
  };
}
