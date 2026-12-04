package ru.mioasis.docx.engine.tag.image;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/**
 * Загрузка изображений из разных источников (строка в JSON):
 *
 * <ul>
 *   <li>{@code https://...} / {@code http://...} — HTTP GET (в т.ч. QR-генераторы)</li>
 *   <li>{@code data:image/png;base64,...} — data-URI</li>
 *   <li>{@code file:///path} или относительный/абсолютный путь</li>
 *   <li>{@code ftp://user:pass@host/path/img.png} — FTP</li>
 *   <li>{@code s3://bucket/key} — S3 (публичный URL или credentials из env)</li>
 * </ul>
 *
 * Таймаут и User-Agent настраиваются системными свойствами:
 * {@code mioasis.image.connectTimeoutMs}, {@code mioasis.image.readTimeoutMs}.
 */
@Slf4j
public class ImageLoader {

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(
        Long.getLong("mioasis.image.connectTimeoutMs", 10_000L)
    );
    private static final Duration REQUEST_TIMEOUT = Duration.ofMillis(
        Long.getLong("mioasis.image.readTimeoutMs", 30_000L)
    );

    private static final Pattern S3_URI = Pattern.compile(
        "^s3://([^/]+)/(.+)$", Pattern.CASE_INSENSITIVE
    );

    private final HttpClient httpClient;
    private final String baseDir;

    public ImageLoader(String baseDir) {
        this.baseDir = baseDir;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    /**
     * Загружает байты изображения из произвольного source-строки.
     */
    public byte[] load(String source) throws IOException {
        if (source == null || source.isBlank()) {
            throw new IOException("Empty image source");
        }
        source = source.trim();
        String lower = source.toLowerCase(Locale.ROOT);

        if (lower.startsWith("data:")) {
            return loadDataUri(source);
        }
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return loadHttp(source);
        }
        if (lower.startsWith("ftp://") || lower.startsWith("ftps://")) {
            return loadFtp(source);
        }
        if (lower.startsWith("s3://")) {
            return loadS3(source);
        }
        if (lower.startsWith("file:")) {
            return loadFileUri(source);
        }
        // локальный путь
        return loadLocalFile(source);
    }

    // ---------- data: ----------

    private byte[] loadDataUri(String source) throws IOException {
        int comma = source.indexOf(',');
        if (comma < 0) {
            throw new IOException("Invalid data URI (no comma)");
        }
        String meta = source.substring(5, comma); // after "data:"
        String payload = source.substring(comma + 1);
        if (meta.toLowerCase(Locale.ROOT).contains(";base64")) {
            try {
                return Base64.getDecoder().decode(payload);
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid base64 in data URI", e);
            }
        }
        // URL-encoded payload
        return URLDecoder.decode(payload, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
    }

    // ---------- http(s) GET — в т.ч. QR API ----------

    private byte[] loadHttp(String url) throws IOException {
        log.debug("HTTP GET image: {}", sanitizeUrl(url));
        try {
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", "mioasis-xlsx/0.1")
                .header("Accept", "image/*,*/*")
                .GET()
                .build();

            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for " + sanitizeUrl(url));
            }
            byte[] body = response.body();
            if (body == null || body.length == 0) {
                throw new IOException("Empty response body from " + sanitizeUrl(url));
            }
            // эвристика: не HTML-ошибка
            String ct = response.headers().firstValue("Content-Type").orElse("");
            if (ct.contains("text/html") && body.length < 50_000) {
                log.warn("Content-Type is text/html for image URL {}, may not be an image", sanitizeUrl(url));
            }
            return body;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while downloading " + sanitizeUrl(url), e);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid URL: " + sanitizeUrl(url), e);
        }
    }

    // ---------- ftp ----------

    private byte[] loadFtp(String url) throws IOException {
        log.debug("FTP get image: {}", sanitizeUrl(url));
        URL u = URI.create(url).toURL();
        URLConnection conn = u.openConnection();
        conn.setConnectTimeout((int) CONNECT_TIMEOUT.toMillis());
        conn.setReadTimeout((int) REQUEST_TIMEOUT.toMillis());
        try (InputStream is = conn.getInputStream()) {
            byte[] bytes = is.readAllBytes();
            if (bytes.length == 0) {
                throw new IOException("Empty FTP response for " + sanitizeUrl(url));
            }
            return bytes;
        }
    }

    // ---------- s3://bucket/key ----------

    private byte[] loadS3(String source) throws IOException {
        Matcher m = S3_URI.matcher(source);
        if (!m.matches()) {
            throw new IOException("Invalid S3 URI, expected s3://bucket/key: " + source);
        }
        String bucket = m.group(1);
        String key = m.group(2);

        // 1) Явный endpoint из env (для MinIO / custom)
        //    MIOASIS_S3_ENDPOINT=https://s3.example.com
        String endpoint = System.getenv("MIOASIS_S3_ENDPOINT");
        if (endpoint == null || endpoint.isBlank()) {
            endpoint = System.getProperty("mioasis.s3.endpoint", "");
        }

        String region = firstNonBlank(
            System.getenv("AWS_REGION"),
            System.getenv("AWS_DEFAULT_REGION"),
            System.getProperty("mioasis.s3.region"),
            "us-east-1"
        );

        List<String> candidates = new ArrayList<>();
        if (endpoint != null && !endpoint.isBlank()) {
            String base = endpoint.endsWith("/") ? endpoint.substring(0, endpoint.length() - 1) : endpoint;
            // path-style: https://endpoint/bucket/key
            candidates.add(base + "/" + bucket + "/" + key);
            // virtual-hosted on custom endpoint
            candidates.add(base.replace("://", "://" + bucket + ".") + "/" + key);
        }
        // AWS virtual-hosted
        candidates.add("https://" + bucket + ".s3." + region + ".amazonaws.com/" + key);
        candidates.add("https://" + bucket + ".s3.amazonaws.com/" + key);
        // path-style
        candidates.add("https://s3." + region + ".amazonaws.com/" + bucket + "/" + key);

        IOException last = null;
        for (String candidate : candidates) {
            try {
                log.debug("Trying S3 via HTTP: {}", candidate);
                return loadHttp(candidate);
            } catch (IOException e) {
                last = e;
                log.debug("S3 candidate failed: {} — {}", candidate, e.getMessage());
            }
        }
        throw new IOException(
            "Failed to load s3://" + bucket + "/" + key
                + " (tried public HTTPS endpoints; for private buckets set public-read or MIOASIS_S3_ENDPOINT)",
            last
        );
    }

    // ---------- file:// ----------

    private byte[] loadFileUri(String source) throws IOException {
        try {
            Path path = Paths.get(URI.create(source));
            if (!Files.exists(path)) {
                throw new FileNotFoundException("File not found: " + path);
            }
            return Files.readAllBytes(path);
        } catch (IllegalArgumentException e) {
            // file:/C:/... on Windows etc.
            String pathPart = source.substring("file:".length());
            while (pathPart.startsWith("//")) pathPart = pathPart.substring(1);
            return loadLocalFile(pathPart);
        }
    }

    // ---------- local path ----------

    private byte[] loadLocalFile(String source) throws IOException {
        List<Path> candidates = new ArrayList<>();
        Path direct = Paths.get(source);
        candidates.add(direct);
        if (baseDir != null && !baseDir.isBlank()) {
            candidates.add(Paths.get(baseDir, source));
            candidates.add(Paths.get(baseDir, "pictures", source));
        }
        candidates.add(Paths.get("templates", source));
        candidates.add(Paths.get("templates", "pictures", source));
        candidates.add(Paths.get(System.getProperty("user.dir", "."), source));

        for (Path path : candidates) {
            if (Files.isRegularFile(path)) {
                log.debug("Reading local image: {}", path.toAbsolutePath());
                return Files.readAllBytes(path);
            }
        }
        throw new FileNotFoundException("Image file not found: " + source
            + " (searched relative to baseDir=" + baseDir + ")");
    }

    // ---------- helpers ----------

    /** Прячет пароль в ftp://user:pass@host */
    static String sanitizeUrl(String url) {
        if (url == null) return null;
        return url.replaceAll("://([^:/@]+):([^@/]+)@", "://$1:***@");
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    /**
     * Определяет расширение файла по URL/пути и magic bytes.
     */
    public static String detectExtension(byte[] bytes, String source) {
        if (source != null) {
            String lower = source.toLowerCase(Locale.ROOT);
            // убрать query string
            int q = lower.indexOf('?');
            if (q > 0) lower = lower.substring(0, q);
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpeg";
            if (lower.endsWith(".gif")) return "gif";
            if (lower.endsWith(".bmp")) return "bmp";
            if (lower.endsWith(".webp")) return "webp";
            if (lower.endsWith(".png")) return "png";
            if (lower.contains("image/jpeg") || lower.contains("image/jpg")) return "jpeg";
            if (lower.contains("image/png")) return "png";
            if (lower.contains("image/gif")) return "gif";
            if (lower.contains("image/webp")) return "webp";
        }
        if (bytes != null && bytes.length >= 4) {
            if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8) return "jpeg";
            if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 0x50) return "png";
            if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return "gif";
            if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F') return "webp";
        }
        return "png";
    }
}
