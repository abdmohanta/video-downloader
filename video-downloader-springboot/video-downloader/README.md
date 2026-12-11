# ClipSave — Spring Boot Video Downloader

A Spring Boot application that downloads authorized direct HTTPS video-file URLs and public supported social-media post URLs. Social-media resolution uses an automatically managed portable `yt-dlp`; login walls, private content, DRM, and terms-restricted content are not bypassed.

## Requirements
- JDK 17+
- Maven 3.6+
- Internet access

For Instagram, YouTube, TikTok, Facebook, X/Twitter links, the application automatically downloads a portable resolver into:

```text
C:\Users\<user>\.video-downloader\tools\yt-dlp.exe
```

No system-wide `pip install`, PATH change, or manual `yt-dlp` setup is required. The executable is cached after the first social-media download. You may optionally configure a custom executable:

```properties
downloader.ytdlp=C:/Tools/yt-dlp.exe
```

## Run

```bash
mvn spring-boot:run
```

Open http://localhost:8080.

## API

`POST http://localhost:8080/api/download`

```json
{"url":"https://www.instagram.com/reel/EXAMPLE/"}
```

or:

```json
{"url":"https://your-host.example/path/video.mp4"}
```

Supported social hosts include Instagram, YouTube, TikTok, Facebook, X/Twitter. The endpoint streams the returned media as an attachment, accepts HTTPS URLs only, limits downloads to 10 GB, and rejects private/local network addresses.

## Security and limitations

- Download only content you own or are authorized to save.
- Social platforms may change extraction behavior or block automated access.
- Private and login-protected posts generally require platform login and are not supported.
- For public deployment, add authentication, rate limits, quotas, malware/content scanning, stronger DNS-rebinding protection, outbound allowlists, download timeouts, and temporary-file cleanup.
