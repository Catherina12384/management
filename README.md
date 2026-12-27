# Invoice OCR

Spring Boot (Windows) -> http://localhost:8000 -> Docker: FastAPI + LiteParse 2.26.0 + OCRia Nano

This is the whole project except the Maven wrapper (mvnw, mvnw.cmd, .mvn): copy those from your generated project.
No Python, LiteParse or ImageMagick is needed on Windows for the app.

PowerShell:

    docker compose up -d --build --wait
    $env:APP_PASSWORD="choose-a-strong-one"
    .\mvnw spring-boot:run

In a second window:

    curl.exe http://localhost:8000/health
    curl.exe -u owner -F "file=@invoice.jpg" http://localhost:8080/api/invoices/extract

OCR logs: `docker compose logs ocr`

Variables: APP_PASSWORD (required), OCR_URL (optional, default http://localhost:8000).
Gemini is off (`gemini.enabled=false`).
