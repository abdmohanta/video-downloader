# ClipSave — Spring Boot Video Downloader

A small Spring Boot application that downloads **direct HTTPS video-file URLs** (for example, an authorized `.mp4` link). It does not extract media from Instagram, YouTube, or other platform pages, and it does not bypass DRM, login walls, or private-content controls.

## Requirements
- JDK 17+
- Maven 3.6+
- Internet access to retrieve an authorized public HTTPS media URL

## Run in IntelliJ / Eclipse
1. Extract the ZIP.
2. Import the folder as an existing Maven project.
3. Make sure the project SDK is Java 17.
4. Run `VideoDownloaderApplication.java`.
5. Open http://localhost:8080.

## Run from terminal
```bash
mvn spring-boot:run
```

## API
`POST http://localhost:8080/api/download`

JSON body:
```json
{"url":"https://your-host.example/path/video.mp4"}
```

The endpoint streams the returned file as an attachment. It accepts HTTPS URLs only, does not follow redirects, rejects private/local IP addresses, and limits downloads to 500 MB.

## Important limitations / production hardening
- The source must expose a direct video file URL and permit downloading. A YouTube watch URL or Instagram post/reel page URL is not a direct file URL.
- The application preserves source quality; it cannot turn a low-resolution source into genuine 1080p.
- This starter project is for local learning. Before public deployment, add authentication, rate limits, per-user quotas, malware/content scanning, robust DNS-rebinding protection, outbound network allowlists, download time limits, and managed temporary-file cleanup. Do not expose an unrestricted URL-fetching endpoint to the public internet.
