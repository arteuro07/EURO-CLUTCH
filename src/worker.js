const MAX_UPLOAD_BYTES=80*1024*1024;
const json=(data,status=200)=>new Response(JSON.stringify(data),{status,headers:{"content-type":"application/json; charset=utf-8","cache-control":"no-store"}});
const validId=id=>/^[a-f0-9-]{36}$/i.test(id);
async function setStatus(env,id,data){await env.MEDIA.put("jobs/"+id+"/status.json",JSON.stringify({...data,updated_at:new Date().toISOString()}),{httpMetadata:{contentType:"application/json"}});}
async function getStatus(env,id){const o=await env.MEDIA.get("jobs/"+id+"/status.json");return o?JSON.parse(await o.text()):null;}
async function dispatch(env,id){const [owner,repo]=(env.GITHUB_REPOSITORY||"").split("/");if(!owner||!repo||!env.GITHUB_TOKEN)throw new Error("Configuration GitHub manquante");const r=await fetch("https://api.github.com/repos/"+owner+"/"+repo+"/dispatches",{method:"POST",headers:{"authorization":"Bearer "+env.GITHUB_TOKEN,"accept":"application/vnd.github+json","content-type":"application/json","x-github-api-version":"2022-11-28","user-agent":"EURO-CLUTCH-PRO-VFX"},body:JSON.stringify({event_type:"pro-vfx-job",client_payload:{job_id:id}})});if(!r.ok)throw new Error("GitHub dispatch refusé ("+r.status+")");}
function safeFilename(value){try{return decodeURIComponent(value||"gameplay.mp4").replace(/[\u0000-\u001f\u007f]/g,"").slice(0,120)||"gameplay.mp4";}catch{return "gameplay.mp4";}}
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
 if(path==="/api/health"&&request.method==="GET")return json({ok:true,service:"EURO CLUTCH PRO VFX",upload_limit_bytes:MAX_UPLOAD_BYTES});
 if(path==="/api/upload"&&request.method==="POST"){
  const type=request.headers.get("content-type")||"";
  if(!type.toLowerCase().startsWith("video/"))return json({error:"Format vidéo requis"},415);
  const declared=Number(request.headers.get("content-length"));
  if(Number.isFinite(declared)&&declared>MAX_UPLOAD_BYTES)return json({error:"Vidéo limitée à 80 Mo pour cette version web"},413);
  if(!request.body)return json({error:"Corps du fichier absent"},400);
  const id=crypto.randomUUID();let stage="receiving";
  try{
   const rawLength=request.headers.get("content-length");
   let received=0;
   stage="storing";
   if(rawLength!==null&&Number.isSafeInteger(Number(rawLength))&&Number(rawLength)>0){
    const expected=Number(rawLength);
    if(expected>MAX_UPLOAD_BYTES)throw new Error("Vidéo supérieure à la limite de 80 Mo");
    const fixed=new FixedLengthStream(expected);
    const putPromise=env.MEDIA.put("jobs/"+id+"/source.mp4",fixed.readable,{httpMetadata:{contentType:"video/mp4"}});
    await Promise.all([
     request.body.pipeTo(fixed.writable),
     putPromise
    ]);
    received=expected;
   }else{
    const buffer=await request.arrayBuffer();
    received=buffer.byteLength;
    if(received>MAX_UPLOAD_BYTES)throw new Error("Vidéo supérieure à la limite de 80 Mo");
    if(received===0)throw new Error("Fichier vidéo vide");
    await env.MEDIA.put("jobs/"+id+"/source.mp4",buffer,{httpMetadata:{contentType:"video/mp4"}});
   }
   stage="status";
   await setStatus(env,id,{status:"queued",filename:safeFilename(request.headers.get("x-file-name")),source_bytes:received});
   stage="dispatch";
   await dispatch(env,id);
   return json({id,status:"queued",received_bytes:received});
  }catch(e){
   const message=String(e?.message||e||"Erreur inconnue").slice(0,500);
   console.error("EURO_CLUTCH_UPLOAD_ERROR",JSON.stringify({job_id:id,stage,error:message}));
   try{await setStatus(env,id,{status:"failed",stage,error:message});}catch(statusError){console.error("EURO_CLUTCH_STATUS_WRITE_ERROR",String(statusError?.message||statusError));}
   return json({error:"Échec pendant l’étape "+stage+": "+message,job_id:id,stage},502);
  }
 }
 const statusMatch=path.match(/^\/api\/jobs\/([a-f0-9-]{36})$/);if(statusMatch&&request.method==="GET"){const d=await getStatus(env,statusMatch[1]);return d?json(d):json({error:"Job inconnu"},404);}
 const resultMatch=path.match(/^\/api\/jobs\/([a-f0-9-]{36})\/result$/);if(resultMatch&&request.method==="GET"){const id=resultMatch[1],d=await getStatus(env,id);if(!d||d.status!=="done")return json({error:"Rendu non disponible"},409);const o=await env.MEDIA.get("jobs/"+id+"/result.mp4");return o?new Response(o.body,{headers:{"content-type":"video/mp4","content-disposition":'attachment; filename="EURO-CLUTCH-PRO-VFX.mp4"',"cache-control":"no-store"}}):json({error:"Fichier absent"},404);}
 return env.ASSETS.fetch(request);
}};
