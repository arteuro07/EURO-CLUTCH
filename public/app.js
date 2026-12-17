const file=document.querySelector("#file"),drop=document.querySelector("#drop"),start=document.querySelector("#start"),nameEl=document.querySelector("#filename"),job=document.querySelector("#job"),title=document.querySelector("#jobTitle"),statusText=document.querySelector("#statusText"),bar=document.querySelector("#bar"),download=document.querySelector("#download");
let selected=null,pollTimer=null,uploadRequest=null;
const ACTIVE_JOB_KEY="euro_clutch_active_job_v1";
const MAX_BYTES=80*1024*1024;
file.addEventListener("change",()=>setFile(file.files[0]));
function setFile(f){
 if(!f)return;
 selected=f;
 nameEl.textContent=f.name+" · "+(f.size/1048576).toFixed(1)+" Mo";
 start.disabled=!(f.size<=MAX_BYTES&&(f.type.startsWith("video/")||/\\.(mp4|mov|m4v|webm)$/i.test(f.name)));
 if(f.size>MAX_BYTES)nameEl.textContent+=" — dépasse la limite de 80 Mo";
}
["dragenter","dragover"].forEach(e=>drop.addEventListener(e,x=>{x.preventDefault();drop.classList.add("drag")}));
["dragleave","drop"].forEach(e=>drop.addEventListener(e,x=>{x.preventDefault();drop.classList.remove("drag")}));
drop.addEventListener("drop",e=>setFile(e.dataTransfer.files[0]));
function uploadWithProgress(blob){
 return new Promise((resolve,reject)=>{
  const xhr=new XMLHttpRequest();uploadRequest=xhr;
  xhr.timeout=180000;
  xhr.upload.addEventListener("loadstart",()=>{
   bar.style.width="5%";
   statusText.textContent="Connexion établie · démarrage du transfert…";
  });
  xhr.upload.addEventListener("progress",e=>{
   if(e.lengthComputable){
    const pct=Math.min(90,Math.round(e.loaded/e.total*90));
    bar.style.width=Math.max(8,pct)+"%";
    statusText.textContent="Transfert vers Cloudflare R2… "+(e.loaded/1048576).toFixed(2)+" / "+(e.total/1048576).toFixed(2)+" Mo";
   }
  });
  xhr.addEventListener("loadstart",()=>{statusText.textContent="Requête envoyée · attente de Cloudflare…";});
  xhr.addEventListener("load",()=>{
   uploadRequest=null;
   let data={};try{data=JSON.parse(xhr.responseText||"{}")}catch{}
   if(xhr.status>=200&&xhr.status<300)resolve(data);
   else reject(new Error(data.error||("Erreur HTTP "+xhr.status+(xhr.statusText?" — "+xhr.statusText:""))));
  });
  xhr.addEventListener("error",()=>{uploadRequest=null;reject(new Error("Échec réseau navigateur (HTTP "+xhr.status+", readyState "+xhr.readyState+"). Aucune réponse exploitable de /api/upload."))});
  xhr.addEventListener("timeout",()=>{uploadRequest=null;reject(new Error("Délai d’envoi dépassé après 180 secondes."))});
  xhr.addEventListener("abort",()=>{uploadRequest=null;reject(new Error("Envoi annulé."))});
  xhr.open("POST","/api/upload",true);
  xhr.setRequestHeader("Content-Type",selected.type||"video/mp4");
  xhr.setRequestHeader("X-File-Name",encodeURIComponent(selected.name));
  statusText.textContent="Envoi de la requête vers Cloudflare…";
  xhr.send(blob);
 });
}
start.addEventListener("click",async()=>{
 if(!selected||selected.size>MAX_BYTES)return;
 start.disabled=true;job.classList.remove("hidden");download.classList.add("hidden");
 title.textContent="Envoi du gameplay";statusText.textContent="Préparation du transfert sécurisé…";bar.style.width="3%";
 try{
  const data=await uploadWithProgress(selected);
  if(!data.id)throw new Error(data.error||"Réponse serveur invalide : identifiant de rendu absent.");
  localStorage.setItem(ACTIVE_JOB_KEY,data.id);
  title.textContent="Rendu en cours";statusText.textContent="Vidéo reçue · job "+data.id+" · analyse puis rendu cinéma";bar.style.width="94%";
  poll(data.id);
 }catch(e){
  title.textContent="Échec de l’envoi";statusText.textContent="Erreur : "+(e.message||"Erreur inconnue");
  bar.style.width="0%";start.disabled=false;
 }
});
async function poll(id){
 clearTimeout(pollTimer);
 try{
  const r=await fetch("/api/jobs/"+id,{cache:"no-store"});
  let d={};try{d=await r.json()}catch{}
  if(!r.ok)throw new Error(d.error||("Erreur HTTP "+r.status+" lors de la vérification du rendu"));
  if(d.status==="done"){
   title.textContent="Rendu terminé";statusText.textContent="Master cinéma prêt · "+(d.output_bytes/1048576).toFixed(1)+" Mo";
   bar.style.width="100%";download.href="/api/jobs/"+id+"/result";download.classList.remove("hidden");localStorage.removeItem(ACTIVE_JOB_KEY);return;
  }
  if(d.status==="failed"){localStorage.removeItem(ACTIVE_JOB_KEY);throw new Error(d.error||"Le moteur de rendu a échoué.");}
  const pct=d.status==="queued"?95:d.status==="processing"?97:94;
  bar.style.width=pct+"%";
  statusText.textContent=d.status==="queued"?"Vidéo stockée · en attente du moteur GitHub Actions…":"Analyse optique et rendu cinéma sur GitHub Actions…";
  pollTimer=setTimeout(()=>poll(id),5000);
 }catch(e){
  title.textContent="Suivi temporairement indisponible";statusText.textContent=(e.message||"Vérification impossible.")+" · nouvelle tentative automatique dans 8 s.";
  pollTimer=setTimeout(()=>poll(id),8000);
 }
}

// Reprendre automatiquement le suivi après actualisation ou réouverture du navigateur.
(function restoreActiveJob(){
 const id=localStorage.getItem(ACTIVE_JOB_KEY);
 if(!id)return;
 job.classList.remove("hidden");download.classList.add("hidden");start.disabled=true;
 title.textContent="Reprise du rendu en cours";statusText.textContent="Retrouvé · reconnexion au suivi du job "+id+"…";bar.style.width="94%";
 poll(id);
})();
