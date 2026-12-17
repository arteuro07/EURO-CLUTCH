const json=(data,status=200)=>new Response(JSON.stringify(data),{status,headers:{"content-type":"application/json; charset=utf-8","cache-control":"no-store"}});
const validId=id=>/^[a-f0-9-]{36}$/i.test(id);
async function setStatus(env,id,data){await env.MEDIA.put("jobs/"+id+"/status.json",JSON.stringify({...data,updated_at:new Date().toISOString()}),{httpMetadata:{contentType:"application/json"}});}
async function getStatus(env,id){const o=await env.MEDIA.get("jobs/"+id+"/status.json");return o?JSON.parse(await o.text()):null;}
async function dispatch(env,id){const [owner,repo]=(env.GITHUB_REPOSITORY||"").split("/");if(!owner||!repo||!env.GITHUB_TOKEN)throw new Error("Configuration GitHub manquante");const r=await fetch("https://api.github.com/repos/"+owner+"/"+repo+"/dispatches",{method:"POST",headers:{"authorization":"Bearer "+env.GITHUB_TOKEN,"accept":"application/vnd.github+json","content-type":"application/json","x-github-api-version":"2022-11-28","user-agent":"EURO-CLUTCH-PRO-VFX"},body:JSON.stringify({event_type:"pro-vfx-job",client_payload:{job_id:id}})});if(!r.ok)throw new Error("GitHub dispatch refusé ("+r.status+")");}
export default {async fetch(request,env){
 const url=new URL(request.url),path=url.pathname;
 if(path.startsWith("/internal/")){
  if(!env.RENDER_SECRET||request.headers.get("authorization")!=="Bearer "+env.RENDER_SECRET)return json({error:"Unauthorized"},401);
  const m=path.match(/^\/internal\/jobs\/([a-f0-9-]{36})\/(source|result|failed|processing)$/);if(!m)return json({error:"Not found"},404);const [,id,action]=m;
  if(action==="source"&&request.method==="GET"){const o=await env.MEDIA.get("jobs/"+id+"/source.mp4");return o?new Response(o.body,{headers:{"content-type":"video/mp4","content-length":String(o.size)}}):json({error:"Source missing"},404);}
  if(action==="result"&&request.method==="POST"){const len=Number(request.headers.get("content-length")||0);if(!len||len>90*1024*1024)return json({error:"Output must be <= 90 MB"},413);await env.MEDIA.put("jobs/"+id+"/result.mp4",request.body,{httpMetadata:{contentType:"video/mp4"}});const o=await env.MEDIA.head("jobs/"+id+"/result.mp4");await setStatus(env,id,{status:"done",output_bytes:o?.size||len});return json({ok:true});}
  if(action==="processing"&&request.method==="POST"){await setStatus(env,id,{status:"processing"});return json({ok:true});}
  if(action==="failed"&&request.method==="POST"){const body=await request.json().catch(()=>({}));await setStatus(env,id,{status:"failed",error:String(body.error||"Render failed").slice(0,500)});return json({ok:true});}
  return json({error:"Method not allowed"},405);
 }
 if(path==="/api/upload"&&request.method==="POST"){
  const type=request.headers.get("content-type")||"";const len=Number(request.headers.get("content-length")||0);if(!type.startsWith("video/"))return json({error:"Format vidéo requis"},415);if(!len||len>80*1024*1024)return json({error:"Vidéo limitée à 80 Mo pour cette première version web"},413);
  const id=crypto.randomUUID();try{await env.MEDIA.put("jobs/"+id+"/source.mp4",request.body,{httpMetadata:{contentType:"video/mp4"}});await setStatus(env,id,{status:"queued",filename:decodeURIComponent(request.headers.get("x-file-name")||"gameplay.mp4").slice(0,120)});await dispatch(env,id);return json({id,status:"queued"});}catch(e){await setStatus(env,id,{status:"failed",error:String(e.message||e)});return json({error:"Impossible de lancer le rendu: "+e.message},502);}
 }
 const statusMatch=path.match(/^\/api\/jobs\/([a-f0-9-]{36})$/);if(statusMatch&&request.method==="GET"){const d=await getStatus(env,statusMatch[1]);return d?json(d):json({error:"Job inconnu"},404);}
 const resultMatch=path.match(/^\/api\/jobs\/([a-f0-9-]{36})\/result$/);if(resultMatch&&request.method==="GET"){const id=resultMatch[1],d=await getStatus(env,id);if(!d||d.status!=="done")return json({error:"Rendu non disponible"},409);const o=await env.MEDIA.get("jobs/"+id+"/result.mp4");return o?new Response(o.body,{headers:{"content-type":"video/mp4","content-disposition":'attachment; filename="EURO-CLUTCH-PRO-VFX.mp4"',"cache-control":"no-store"}}):json({error:"Fichier absent"},404);}
 return env.ASSETS.fetch(request);
}};
