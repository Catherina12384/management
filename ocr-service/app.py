"""Small HTTP wrapper around the LiteParse CLI."""
import logging
import os
import subprocess
import tempfile
import threading
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, File, HTTPException, UploadFile

BACKEND = os.getenv("OCR_BACKEND", "ocria-nano")
TIMEOUT = int(os.getenv("OCR_TIMEOUT_SECONDS", "90"))
MAX_BYTES = 10 * 1024 * 1024
SIGNATURES = {b"%PDF-": ".pdf", b"\xff\xd8\xff": ".jpg", b"\x89PNG\r\n\x1a\n": ".png"}
slot = threading.Semaphore(1)  # one OCR job at a time keeps memory predictable
log = logging.getLogger("uvicorn.error")


def run_ocr(data: bytes, suffix: str) -> str:
    with tempfile.TemporaryDirectory() as tmp:
        source, target = Path(tmp, "input" + suffix), Path(tmp, "output.md")
        source.write_bytes(data)
        done = subprocess.run(
            ["lit", "parse", str(source), "--ocr-backend", BACKEND,
             "--format", "markdown", "-o", str(target)],
            capture_output=True, text=True, timeout=TIMEOUT)
        if done.returncode != 0 or not target.exists():
            raise RuntimeError(done.stderr[-2000:] or "lit failed")
        return target.read_text(encoding="utf-8")


def self_test() -> None:
    """Proves the engine can really read an image."""
    with tempfile.TemporaryDirectory() as tmp:
        image = Path(tmp, "test.png")
        subprocess.run(["convert", "-size", "900x250", "xc:white", "-font", "DejaVu-Sans",
                        "-pointsize", "72", "-gravity", "center",
                        "-annotate", "0", "INVOICE 12345", str(image)], check=True)
        text = run_ocr(image.read_bytes(), ".png")
    if "12345" not in text:
        raise RuntimeError(f"OCR self-test read: {text!r}")


@asynccontextmanager
async def lifespan(_: FastAPI):
    try:
        self_test()
    except Exception as error:
        if BACKEND != "ocria-nano":
            raise
        log.warning("Self-test failed (%s). Pulling ocria-nano.", error)
        subprocess.run(["lit", "models", "pull", "ocria-nano"], check=True, timeout=600)
        self_test()
    log.info("OCR ready (%s)", BACKEND)
    yield


app = FastAPI(lifespan=lifespan)


@app.get("/health")
def health():
    return {"status": "ok", "backend": BACKEND}


@app.post("/ocr")
def ocr(file: UploadFile = File(...)):
    data = file.file.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES:
        raise HTTPException(413, "File is larger than 10 MB")
    suffix = next((ext for sig, ext in SIGNATURES.items() if data.startswith(sig)), None)
    if suffix is None:
        raise HTTPException(400, "Upload a PDF, JPG or PNG")
    with slot:
        try:
            text = run_ocr(data, suffix)
        except subprocess.TimeoutExpired:
            raise HTTPException(504, "OCR timed out")
        except Exception:
            log.exception("OCR failed")
            raise HTTPException(422, "Could not read this file")
    if not text.strip():
        raise HTTPException(422, "No text found, retake the photo")
    return {"markdown": text}
