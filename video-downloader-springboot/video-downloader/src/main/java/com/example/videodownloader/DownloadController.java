package com.example.videodownloader;

import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class DownloadController {
    private static final long MAX_BYTES = 500L * 1024 * 1024;

    @PostMapping("/download")
    public ResponseEntity<?> download(@Valid @RequestBody DownloadRequest request) throws Exception {
        URI uri = validateUrl(request.url());
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(120000);
        connection.setRequestProperty("User-Agent", "AuthorizedMediaDownloader/1.0");

        Path temp = null;
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IllegalArgumentException("Source did not return a downloadable file (HTTP " + status + ").");
            }
            String type = connection.getContentType();
            if (type == null || !(type.toLowerCase(Locale.ROOT).startsWith("video/")
                    || type.toLowerCase(Locale.ROOT).startsWith("application/octet-stream"))) {
                throw new IllegalArgumentException("The URL must point directly to a video file (for example, an MP4).");
            }
            long length = connection.getContentLengthLong();
            if (length > MAX_BYTES) throw new IllegalArgumentException("File is larger than the 500 MB limit.");

            temp = Files.createTempFile("video-download-", ".bin");
            long total = 0;
            try (InputStream in = connection.getInputStream();
                 OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_BYTES) throw new IllegalArgumentException("File is larger than the 500 MB limit.");
                    out.write(buffer, 0, n);
                }
            }

            Path completed = temp;
            String filename = safeFilename(uri);
            StreamingResponseBody body = output -> {
                try { Files.copy(completed, output); }
                finally { Files.deleteIfExists(completed); }
            };
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(Files.size(completed))
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(filename).build().toString())
                    .body(body);
        } catch (Exception ex) {
            if (temp != null) Files.deleteIfExists(temp);
            throw ex;
        } finally {
            connection.disconnect();
        }
    }

    private URI validateUrl(String raw) throws Exception {
        URI uri;
        try { uri = URI.create(raw.trim()); }
        catch (Exception e) { throw new IllegalArgumentException("Please enter a valid direct video URL."); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Only public HTTPS direct-file URLs are accepted.");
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

    private String safeFilename(URI uri) {
        String path = uri.getPath();
        String name = (path == null || path.isBlank()) ? "video.mp4" : path.substring(path.lastIndexOf('/') + 1);
        name = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (name.isBlank() || !name.contains(".")) name = "video.mp4";
        return name.length() > 100 ? name.substring(name.length() - 100) : name;
    }

    @ExceptionHandler({IllegalArgumentException.class})
    public ResponseEntity<String> badRequest(Exception ex) {
        return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(ex.getMessage());
    }
}
