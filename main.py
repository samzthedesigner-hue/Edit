import os, secrets, shutil, subprocess, tempfile, threading
from typing import List

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse
from starlette.background import BackgroundTask

app = FastAPI(title="Audio API")
API_KEY = os.getenv("API_KEY")  # read from Render
MAX_MB = int(os.getenv("MAX_MB", "500"))
LOCK = threading.Lock()  # one FFmpeg job at a time
SAFE = "mp3,wav,mov,ogg,flac,aac,matroska,amr"
FORMATS = {"mp3": "audio/mpeg", "wav": "audio/wav"}


def auth(x_api_key: str = Header("")):
    if not API_KEY or not secrets.compare_digest(x_api_key.encode(), API_KEY.encode()):
        raise HTTPException(401, "Invalid API key")


def save(upload: UploadFile, folder: str, name: str) -> str:
    path, size = os.path.join(folder, name), 0
    with open(path, "wb") as out:
        while chunk := upload.file.read(1024 * 1024):
            size += len(chunk)
            if size > MAX_MB * 1024 * 1024:
                raise HTTPException(413, f"File exceeds {MAX_MB} MB")
            out.write(chunk)
    return path


def run(files, args, fmt):
    if fmt not in FORMATS:
        raise HTTPException(400, "format must be mp3 or wav")
    folder = tempfile.mkdtemp()
    try:
        cmd = ["ffmpeg", "-y", "-nostdin", "-loglevel", "error"]
        for i, f in enumerate(files):
            cmd += ["-protocol_whitelist", "file", "-format_whitelist", SAFE,
                    "-i", save(f, folder, f"in{i}")]
        out = os.path.join(folder, f"out.{fmt}")
        cmd += args + ["-vn", "-ar", "44100", "-threads", "1", out]
        with LOCK:
            result = subprocess.run(cmd, capture_output=True, timeout=3600)
        if result.returncode != 0:
            raise HTTPException(400, result.stderr.decode(errors="ignore")[-300:])
    except subprocess.TimeoutExpired:
        shutil.rmtree(folder, ignore_errors=True)
        raise HTTPException(504, "Processing took too long")
    except Exception:
        shutil.rmtree(folder, ignore_errors=True)
        raise
    return FileResponse(out, media_type=FORMATS[fmt], filename=f"output.{fmt}",
                        background=BackgroundTask(shutil.rmtree, folder, True))


@app.get("/")
def health():
    return {"status": "ok"}


@app.post("/convert", dependencies=[Depends(auth)])
def convert(file: UploadFile = File(...), format: str = Form("mp3")):
    return run([file], [], format)


@app.post("/trim", dependencies=[Depends(auth)])
def trim(file: UploadFile = File(...), start: float = Form(0, ge=0),
         end: float = Form(..., gt=0), format: str = Form("mp3")):
    if end <= start:
        raise HTTPException(400, "end must be greater than start")
    return run([file], ["-ss", str(start), "-to", str(end)], format)


@app.post("/merge", dependencies=[Depends(auth)])
def merge(files: List[UploadFile] = File(...), format: str = Form("mp3")):
    n = len(files)
    if not 2 <= n <= 5:
        raise HTTPException(400, "Send 2 to 5 files")
    graph = "".join(
        f"[{i}:a]aformat=sample_rates=44100:channel_layouts=stereo[a{i}];"
        for i in range(n))
    graph += "".join(f"[a{i}]" for i in range(n)) + f"concat=n={n}:v=0:a=1[out]"
    return run(files, ["-filter_complex", graph, "-map", "[out]"], format)


@app.post("/denoise", dependencies=[Depends(auth)])
def denoise(file: UploadFile = File(...), strength: int = Form(12, ge=1, le=40),
            format: str = Form("mp3")):
    return run([file], ["-af", f"highpass=f=80,afftdn=nr={strength}:nf=-35"], format)


@app.post("/edit", dependencies=[Depends(auth)])
def edit(file: UploadFile = File(...), volume: float = Form(1.0, ge=0, le=5),
         speed: float = Form(1.0, ge=0.5, le=2), normalize: bool = Form(False),
         fade_in: float = Form(0, ge=0, le=30), format: str = Form("mp3")):
    filters = [f"volume={volume}", f"atempo={speed}"]
    if fade_in:
        filters.append(f"afade=t=in:d={fade_in}")
    if normalize:
        filters.append("loudnorm")
    return run([file], ["-af", ",".join(filters)], format)
