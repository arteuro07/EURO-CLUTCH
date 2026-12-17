#!/usr/bin/env python3
"""EURO CLUTCH PRO VFX: analyse gameplay, build an OTIO edit, render a cinematic 9:16 cut."""
from __future__ import annotations
import argparse, json, math, os, subprocess, sys, tempfile, wave
from pathlib import Path
import cv2
import numpy as np

def run(cmd):
    p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if p.returncode:
        raise RuntimeError(f"Commande échouée: {' '.join(map(str, cmd))}\n{p.stderr[-3500:]}")
    return p.stdout.strip()

def probe(path):
    raw = run(["ffprobe","-v","error","-show_entries","format=duration:stream=codec_type,width,height,r_frame_rate","-of","json",str(path)])
    d=json.loads(raw); duration=float(d["format"]["duration"])
    v=next((s for s in d["streams"] if s["codec_type"]=="video"),{})
    has_audio=any(s["codec_type"]=="audio" for s in d["streams"])
    return duration,int(v.get("width",0)),int(v.get("height",0)),has_audio

def detect_scene_cuts(path):
    """Detect hard cuts with PySceneDetect; keep OpenCV analysis as fallback."""
    try:
        from scenedetect import AdaptiveDetector, detect
        scenes = detect(str(path), AdaptiveDetector())
        return sorted({round(scene[0].get_seconds(), 3) for scene in scenes[1:]})
    except Exception as exc:
        print(f"PySceneDetect indisponible, analyse OpenCV seule: {exc}", file=sys.stderr)
        return []

def analyse(path, sample_fps=3):
    duration,w,h,_=probe(path)
    scene_cuts=detect_scene_cuts(path)
    print(f"PySceneDetect: {len(scene_cuts)} changements de scène détectés.", flush=True)
    cap=cv2.VideoCapture(str(path))
    fps=cap.get(cv2.CAP_PROP_FPS) or 30
    step=max(1,int(fps/sample_fps))
    prev=None; prev_gray=None; rows=[]
    i=0
    while True:
        ok,frame=cap.read()
        if not ok: break
        if i % step == 0:
            small=cv2.resize(frame,(320,180),interpolation=cv2.INTER_AREA)
            gray=cv2.cvtColor(small,cv2.COLOR_BGR2GRAY)
            motion=0.0
            if prev_gray is not None:
                flow=cv2.calcOpticalFlowFarneback(prev_gray,gray,None,.5,3,15,3,5,1.2,0)
                motion=float(np.mean(np.sqrt(flow[...,0]**2+flow[...,1]**2)))
                diff=float(np.mean(cv2.absdiff(prev_gray,gray)))
            else: diff=0.0
            sharp=float(cv2.Laplacian(gray,cv2.CV_32F).var())
            # Motion + visual change + sharpness: prioritise actual gameplay action, not static menus.
            score=min(1.0, motion/7.0)*.58 + min(1.0,diff/32.0)*.32 + min(1.0,sharp/550.0)*.10
            rows.append({"t":i/fps,"score":round(score,5),"motion":round(motion,3),"change":round(diff,2)})
            prev_gray=gray
        i+=1
    cap.release()
    if not rows: raise RuntimeError("Aucune image vidéo décodable.")
    # Smooth scores, suppress isolated noise, then select high-action windows.
    scores=np.array([r["score"] for r in rows],dtype=np.float32)
    smooth=np.convolve(scores,np.ones(5,dtype=np.float32)/5,mode="same")
    threshold=max(float(np.quantile(smooth,.68)),.16)
    active=smooth>=threshold
    windows=[]; start=None
    times=[r["t"] for r in rows]
    for j,on in enumerate(active):
        if on and start is None: start=max(0.0,times[j]-2.2)
        if start is not None and (not on or j==len(active)-1):
            end=min(duration,times[j]+2.8)
            if end-start>=2.5: windows.append([start,end])
            start=None
    # Split candidate windows at hard cuts so one selected segment never bridges
    # two distinct scenes. Keep only useful fragments (>=2.5 s).
    if scene_cuts:
        cut_windows=[]
        for a,b in windows:
            points=[a]+[c for c in scene_cuts if a+0.35 < c < b-0.35]+[b]
            cut_windows.extend([[x,y] for x,y in zip(points,points[1:]) if y-x>=2.5])
        windows=cut_windows
    # Merge nearby windows; keep high scoring moments; total target up to 50 sec.
    merged=[]
    for a,b in windows:
        if merged and a-merged[-1][1] < 2.0 and not any(abs(c-a) < 0.4 for c in scene_cuts): merged[-1][1]=max(merged[-1][1],b)
        else: merged.append([a,b])
    ranked=sorted(merged,key=lambda x:float(np.mean([r["score"] for r in rows if x[0]<=r["t"]<=x[1]])),reverse=True)
    chosen=[]; total=0
    for a,b in ranked:
        length=min(b-a,12.0)
        if total+length>50: length=50-total
        if length<2.5: continue
        chosen.append([max(0,a),min(duration,a+length)])
        total+=length
        if total>=50: break
    chosen.sort()
    selected=sum(b-a for a,b in chosen)
    if duration <= 50.0 and selected < duration * 0.72:
        chosen=[[0.0,duration]]
    if not chosen: chosen=[[0,min(duration,30)]]
    return {"duration":duration,"width":w,"height":h,"sample_fps":sample_fps,
            "threshold":threshold,"scene_cuts":scene_cuts,
            "segments":[{"start":round(a,3),"end":round(b,3)} for a,b in chosen],
            "samples":rows}

def make_phonk(path, duration, offset=0.0, bpm=150, sample_rate=44100):
    """Generate an original phonk-inspired instrumental without commercial samples."""
    n=max(1,int(duration*sample_rate))
    t=(np.arange(n,dtype=np.float32)/sample_rate)+float(offset)
    beat=60.0/bpm
    phase=np.mod(t,beat)
    audio=np.zeros(n,dtype=np.float32)
    beat_index=np.floor(t/beat).astype(np.int64)
    kick_mask=phase < 0.34
    kt=phase[kick_mask]
    freq=48.0+95.0*np.exp(-kt*28.0)
    kick=np.sin(2*np.pi*freq*kt)*np.exp(-kt*10.5)
    audio[kick_mask]+=0.88*np.tanh(kick*2.8)
    snare_phase=np.mod(t-beat,2*beat)
    sm=(snare_phase>=0)&(snare_phase<0.16)&((beat_index%4)==2)
    if np.any(sm):
        st=snare_phase[sm]
        noise=np.random.default_rng(7).standard_normal(np.count_nonzero(sm)).astype(np.float32)
        audio[sm]+=0.25*noise*np.exp(-st*22)+0.16*np.sin(2*np.pi*185*st)*np.exp(-st*18)
    eighth=np.mod(t,beat/2)
    cm=(eighth<0.075)&((beat_index%2)==1)
    if np.any(cm):
        ct=eighth[cm]
        motif=np.where((beat_index[cm]//2)%4==0,620.0,np.where((beat_index[cm]//2)%4==2,740.0,550.0))
        bell=np.sin(2*np.pi*motif*ct)+0.45*np.sin(2*np.pi*motif*1.48*ct)
        audio[cm]+=0.17*bell*np.exp(-ct*13)
    bass=np.sin(2*np.pi*55.0*t+0.25*np.sin(2*np.pi*0.5*t))
    audio+=0.13*bass
    fade=min(0.025,duration/4)
    if fade>0:
        k=max(1,int(fade*sample_rate))
        audio[:k]*=np.linspace(0,1,k,dtype=np.float32)
        audio[-k:]*=np.linspace(1,0,k,dtype=np.float32)
    peak=float(np.max(np.abs(audio))) or 1.0
    pcm=(np.clip(audio*(0.88/peak),-1,1)*32767).astype("<i2")
    with wave.open(str(path),"wb") as wf:
        wf.setnchannels(1); wf.setsampwidth(2); wf.setframerate(sample_rate); wf.writeframes(pcm.tobytes())


def render(source, analysis, output, quality="cinema"):
    segs=analysis["segments"]
    tmp=Path(tempfile.mkdtemp(prefix="eurovfx_"))
    pieces=[]
    try:
        for n,s in enumerate(segs):
            target=tmp/f"part_{n:02d}.mp4"
            # Smart vertical crop: fill 1080x1920 without stretching; cinematic grade,
            # local contrast, restrained neon edge pass, vignette and clean H.264.
            vf=("scale=1080:1920:force_original_aspect_ratio=increase,"
                "crop=1080:1920,setsar=1,"
                "eq=contrast=1.12:saturation=1.28:brightness=0.015:gamma=0.98,"
                "unsharp=5:5:0.65:3:3:0.25,"
                "split[base][edge];"
                "[edge]edgedetect=low=0.08:high=0.22,format=rgba,"
                "colorchannelmixer=rr=0.10:gg=0.80:bb=1.0:aa=0.20[neon];"
                "[base][neon]blend=all_mode=screen:all_opacity=0.30,"
                "vignette=PI/5,format=yuv420p")
            if quality=="cinema":
                vf += ",hqdn3d=1.2:1.0:3:3"
            seg_duration=float(s["end"]-s["start"])
            music=tmp/f"phonk_{n:02d}.wav"
            make_phonk(music,seg_duration,offset=float(s["start"]))
            run(["ffmpeg","-y","-ss",str(s["start"]),"-i",str(source),"-i",str(music),
                 "-t",str(seg_duration),"-vf",vf,"-map","0:v:0","-map","1:a:0",
                 "-af","loudnorm=I=-14:TP=-1.0:LRA=9","-c:a","aac","-b:a","192k",
                 "-c:v","libx264","-preset","slow","-crf","17","-profile:v","high",
                 "-pix_fmt","yuv420p","-shortest","-movflags","+faststart",str(target)])
            pieces.append(target)
        listing=tmp/"concat.txt"
        listing.write_text("".join(f"file '{p.as_posix()}'\n" for p in pieces),encoding="utf-8")
        run(["ffmpeg","-y","-f","concat","-safe","0","-i",str(listing),"-c","copy","-movflags","+faststart",str(output)])
    finally:
        import shutil; shutil.rmtree(tmp,ignore_errors=True)

def write_otio(source, analysis, path):
    try:
        import opentimelineio as otio
        timeline=otio.schema.Timeline(name="EURO CLUTCH PRO VFX — CINEMA")
        track=otio.schema.Stack(name="Main")
        video=otio.schema.Track(name="Gameplay",kind=otio.schema.TrackKind.Video)
        for s in analysis["segments"]:
            clip=otio.schema.Clip(name=f"Action {s['start']:.2f}s",
                media_reference=otio.schema.ExternalReference(target_url=Path(source).resolve().as_uri()),
                source_range=otio.opentime.TimeRange(
                    otio.opentime.RationalTime(s["start"],1),
                    otio.opentime.RationalTime(s["end"]-s["start"],1)))
            video.append(clip)
        track.append(video); timeline.tracks=track
        otio.adapters.write_to_file(timeline,str(path))
    except Exception as e:
        print(f"OTIO indisponible, JSON EDL conservé: {e}",file=sys.stderr)

def main():
    ap=argparse.ArgumentParser()
    ap.add_argument("--input",required=True); ap.add_argument("--output",default="EURO_CLUTCH_PRO_VFX.mp4")
    ap.add_argument("--quality",choices=["cinema"],default="cinema")
    args=ap.parse_args()
    src=Path(args.input); out=Path(args.output); out.parent.mkdir(parents=True,exist_ok=True)
    print("EURO CLUTCH PRO VFX — analyse optique en cours…",flush=True)
    result=analyse(src)
    report=out.with_suffix(".analysis.json"); report.write_text(json.dumps(result,indent=2),encoding="utf-8")
    otio_path=out.with_suffix(".otio"); write_otio(src,result,otio_path)
    print(f"Segments sélectionnés: {len(result['segments'])}",flush=True)
    for s in result["segments"]: print(f"  {s['start']:.1f}s → {s['end']:.1f}s")
    print("Rendu CINEMA 9:16…",flush=True)
    render(src,result,out,args.quality)
    print(f"EXPORT_OK={out.resolve()}",flush=True)
if __name__=="__main__": main()
