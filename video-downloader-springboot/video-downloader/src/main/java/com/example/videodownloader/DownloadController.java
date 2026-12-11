package com.example.videodownloader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api")
public class DownloadController {
    private static final Object YTDLP_LOCK = new Object();

    private final String ytDlpExecutable;

    public DownloadController(@Value("${downloader.ytdlp:}") String ytDlpExecutable) {
        this.ytDlpExecutable = ytDlpExecutable == null ? "" : ytDlpExecutable.trim();
    }

    public record DownloadProgress(String stage, String message, int percent, long downloadedBytes, long totalBytes, long speedBytesPerSecond) {}

    private final ConcurrentMap<String, DownloadProgress> progress = new ConcurrentHashMap<>();

    @PostMapping("/download")
    public ResponseEntity<StreamingResponseBody> download(@Valid @RequestBody DownloadRequest request) throws Exception {
        URI uri = validateUrl(request.url());
        String jobId = request.jobId();

        if (jobId != null && !jobId.isBlank()) {
            progress.put(jobId, new DownloadProgress("preparing", "Preparing source URL...", 5, 0, 0, 0));
        }

        if (isSupportedSocialUrl(uri)) {
            return downloadFromSocialPage(uri, jobId);
        }

        HttpURLConnection connection = null;
        Path temp = null;
        try {
            // Follow redirects manually so every destination URL is validated.
            for (int redirect = 0; redirect <= 5; redirect++) {
                connection = openConnection(uri);
                int status = connection.getResponseCode();

                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null || location.isBlank()) {
                        throw new IllegalArgumentException("The source returned a redirect without a destination URL.");
                    }
                    if (redirect == 5) {
                        throw new IllegalArgumentException("Too many redirects while opening the video URL.");
                    }
                    uri = validateUrl(uri.resolve(location).toString());
                    continue;
                }

                if (status < 200 || status >= 300) {
                    throw new IllegalArgumentException("Source did not return a downloadable file (HTTP " + status + ").");
                }
                break;
            }

            if (connection == null) {
                throw new IllegalArgumentException("Source did not return a downloadable file.");
            }
            String type = connection.getContentType();
            if (type == null || !(type.toLowerCase(Locale.ROOT).startsWith("video/")
                    || type.toLowerCase(Locale.ROOT).startsWith("application/octet-stream"))) {
                throw new IllegalArgumentException("The URL must point directly to a video file (for example, an MP4), or use a supported social-media page URL.");
            }

            temp = Files.createTempFile("video-download-", ".bin");
            try (InputStream in = connection.getInputStream();
                 OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    out.write(buffer, 0, n);
                }
            }

            if (jobId != null && !jobId.isBlank()) {
                progress.put(jobId, new DownloadProgress("preparing", "Source prepared. Starting browser transfer...", 95, 0, Files.size(temp), 0));
            }

            Path completed = temp;
            String filename = safeFilename(uri);
            StreamingResponseBody body = output -> copyWithProgress(completed, output, jobId);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(Files.size(completed))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                    .body(body);
        } catch (Exception ex) {
            if (temp != null) Files.deleteIfExists(temp);
            throw ex;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private ResponseEntity<StreamingResponseBody> downloadFromSocialPage(URI uri, String jobId) throws Exception {
        String executable = ensureYtDlpAvailable();
        Path directory = Files.createTempDirectory("social-video-download-");
        Path logFile = directory.resolve("yt-dlp.log");
        try {
            String template = directory.resolve("%(title)s-%(id)s.%(ext)s").toString();
            ProcessBuilder builder = new ProcessBuilder(
                    executable,
                    "--no-playlist",
                    "--no-warnings",
                    "-f", "b/best",
                    "-o", template,
                    uri.toString()
            );
            builder.redirectErrorStream(true);
            builder.redirectOutput(logFile.toFile());

            Process process;
            try {
                process = builder.start();
            } catch (IOException ex) {
                throw new IllegalArgumentException("The media resolver could not start. Internet access is required when preparing the downloader.");
            }

            if (jobId != null && !jobId.isBlank()) {
                progress.put(jobId, new DownloadProgress("preparing", "Resolving and downloading the original media...", 35, 0, 0, 0));
            }
            process.waitFor();

            if (process.exitValue() != 0) {
                String log = Files.exists(logFile) ? Files.readString(logFile, StandardCharsets.UTF_8) : "";
                String detail = log.strip();
                if (detail.length() > 500) detail = detail.substring(detail.length() - 500);
                throw new IllegalArgumentException("Could not download this post. The video may be private, unavailable, restricted, or require login." +
                        (detail.isBlank() ? "" : " Details: " + detail));
            }

            Path downloaded;
            try (Stream<Path> files = Files.list(directory)) {
                downloaded = files
                        .filter(Files::isRegularFile)
                        .filter(path -> !path.getFileName().toString().equals(logFile.getFileName().toString()))
                        .filter(path -> path.toString().toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mkv|webm|mov|m4a|mp3)$"))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("The resolver completed, but no downloaded media file was found."));
            }

            long size = Files.size(downloaded);
            if (jobId != null && !jobId.isBlank()) {
                progress.put(jobId, new DownloadProgress("preparing", "Original media resolved. Starting browser transfer...", 95, 0, size, 0));
            }

            Path completedDirectory = directory;
            String filename = safeFilename(downloaded.getFileName().toString());
            StreamingResponseBody body = output -> {
                try { copyWithProgress(downloaded, output, jobId); }
                finally {
                    try (Stream<Path> files = Files.walk(completedDirectory)) {
                        files.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                            try { Files.deleteIfExists(path); } catch (IOException ignored) { }
                        });
                    } catch (IOException ignored) { }
                }
            };

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(size)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                    .body(body);
        } catch (Exception ex) {
            try (Stream<Path> files = Files.exists(directory) ? Files.walk(directory) : Stream.empty()) {
                files.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException ignored) { }
                });
            } catch (IOException ignored) { }
            throw ex;
        }
    }

    private String ensureYtDlpAvailable() throws Exception {
        if (!ytDlpExecutable.isBlank() && !"yt-dlp".equalsIgnoreCase(ytDlpExecutable)) {
            if (Files.isExecutable(Paths.get(ytDlpExecutable))) return ytDlpExecutable;
            throw new IllegalArgumentException("Configured media resolver was not found: " + ytDlpExecutable);
        }

        synchronized (YTDLP_LOCK) {
            Path cache = Paths.get(System.getProperty("user.home"), ".video-downloader", "tools");
            Files.createDirectories(cache);

            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            String fileName;
            String downloadUrl;
            if (os.contains("win")) {
                fileName = "yt-dlp.exe";
                downloadUrl = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe";
            } else if (os.contains("mac")) {
                fileName = "yt-dlp_macos";
                downloadUrl = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_macos";
            } else {
                fileName = "yt-dlp_linux";
                downloadUrl = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux";
            }

            Path executable = cache.resolve(fileName);
            if (Files.isRegularFile(executable) && Files.size(executable) > 1024 * 1024) {
                if (!os.contains("win")) executable.toFile().setExecutable(true);
                return executable.toAbsolutePath().toString();
            }

            Path partial = cache.resolve(fileName + ".download");
            Files.deleteIfExists(partial);
            try {
                downloadFile(downloadUrl, partial);
                if (Files.size(partial) < 1024 * 1024) {
                    throw new IllegalArgumentException("The media resolver download was incomplete. Check internet access.");
                }
                Files.move(partial, executable, StandardCopyOption.REPLACE_EXISTING);
                if (!os.contains("win") && !executable.toFile().setExecutable(true)) {
                    throw new IllegalArgumentException("Could not make the media resolver executable.");
                }
                return executable.toAbsolutePath().toString();
            } catch (Exception ex) {
                Files.deleteIfExists(partial);
                throw new IllegalArgumentException("Could not prepare the built-in media resolver. Check internet access. " + ex.getMessage(), ex);
            }
        }
    }

    private void downloadFile(String downloadUrl, Path target) throws IOException {
        URI uri = URI.create(downloadUrl);
        for (int redirect = 0; redirect <= 5; redirect++) {
            HttpURLConnection connection = openConnection(uri);
            int status = connection.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isBlank()) throw new IOException("The resolver download returned no destination URL.");
                uri = uri.resolve(location);
                continue;
            }
            if (status < 200 || status >= 300) {
                connection.disconnect();
                throw new IOException("Resolver download failed with HTTP " + status);
            }
            try (InputStream input = connection.getInputStream();
                 OutputStream output = Files.newOutputStream(target)) {
                input.transferTo(output);
            } finally {
                connection.disconnect();
            }
            return;
        }
        throw new IOException("Too many redirects while downloading the resolver.");
    }

    private HttpURLConnection openConnection(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(120000);
        connection.setRequestProperty("User-Agent", "AuthorizedMediaDownloader/1.0");
        return connection;
    }

    private URI validateUrl(String raw) throws Exception {
        URI uri;
        try { uri = URI.create(raw.trim()); }
        catch (Exception e) { throw new IllegalArgumentException("Please enter a valid direct video URL or social-media post URL."); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Only public HTTPS URLs are accepted.");
        }
        String host = uri.getHost();
        if (host.equalsIgnoreCase("localhost") || host.endsWith(".localhost")) {
            throw new IllegalArgumentException("Local addresses are not allowed.");
        }
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress()) {
                throw new IllegalArgumentException("Private or local network addresses are not allowed.");
            }
        }
        return uri;
    }

    private boolean isSupportedSocialUrl(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("instagram.com") || host.endsWith(".instagram.com")
                || host.equals("youtube.com") || host.endsWith(".youtube.com") || host.equals("youtu.be")
                || host.equals("tiktok.com") || host.endsWith(".tiktok.com")
                || host.equals("facebook.com") || host.endsWith(".facebook.com")
                || host.equals("x.com") || host.endsWith(".x.com")
                || host.equals("twitter.com") || host.endsWith(".twitter.com");
    }

    private String safeFilename(URI uri) {
        String path = uri.getPath();
        return safeFilename(path == null || path.isBlank() ? "video.mp4" : path.substring(path.lastIndexOf('/') + 1));
    }

    private String safeFilename(String sourceName) {
        String name = sourceName.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (name.isBlank() || !name.contains(".")) name = "video.mp4";
        return name.length() > 100 ? name.substring(name.length() - 100) : name;
    }

    @ExceptionHandler({IllegalArgumentException.class})
    public ResponseEntity<String> badRequest(Exception ex) {
        return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(ex.getMessage() == null ? "Invalid request." : ex.getMessage());
    }

    @GetMapping("/progress/{jobId}")
    public DownloadProgress progress(@PathVariable String jobId) {
        DownloadProgress current = progress.get(jobId);
        return current == null ? new DownloadProgress("preparing", "Preparing download...", 0, 0, 0, 0) : current;
    }

    private void copyWithProgress(Path source, OutputStream output, String jobId) throws IOException {
        long total = Files.size(source);
        long transferred = 0;
        long started = System.nanoTime();

        if (jobId != null && !jobId.isBlank()) {
            progress.put(jobId, new DownloadProgress("downloading", "Downloading original file...", 0, 0, total, 0));
        }

        try (InputStream input = Files.newInputStream(source)) {
            byte[] buffer = new byte[1024 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                transferred += read;

                if (jobId != null && !jobId.isBlank()) {
                    long elapsed = Math.max(1, System.nanoTime() - started);
                    long speed = transferred * 1_000_000_000L / elapsed;
                    int percent = total == 0 ? 100 : (int) Math.min(100, transferred * 100 / total);
                    progress.put(jobId, new DownloadProgress("downloading", "Downloading original file...", percent, transferred, total, speed));
                }
            }
            output.flush();
        } finally {
            Files.deleteIfExists(source);
            if (jobId != null && !jobId.isBlank()) {
                progress.put(jobId, new DownloadProgress("completed", "Download complete.", 100, total, total, 0));
            }
        }
    }
}
