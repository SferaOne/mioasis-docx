package ru.mioasis.docx.engine.tag.image;

import com.hubspot.jinjava.interpret.JinjavaInterpreter;
import com.hubspot.jinjava.lib.filter.Filter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;

/**
 * Jinjava-фильтр {@code {{ variable | image }}}.
 * <p>
 * Значение переменной — строка-источник или объект {@code {"url":"..."}}:
 * http(s), data:, file, ftp, s3, локальный путь, GET-генераторы (QR и т.п.).
 * Байты кладутся в imageStore, возвращается ключ {@code pic_...} для ImageStrategy.
 */
@Slf4j
public class ImageFilter implements Filter {

    private final Map<String, byte[]> imageStore;
    private final ImageLoader loader;

    public ImageFilter(Map<String, byte[]> imageStore) {
        this(imageStore, null);
    }

    public ImageFilter(Map<String, byte[]> imageStore, String baseDir) {
        this.imageStore = imageStore;
        this.loader = new ImageLoader(baseDir);
    }

    @Override
    public String getName() {
        return "image";
    }

    @Override
    public Object filter(Object var, JinjavaInterpreter interpreter, String... args) {
        if (var == null) {
            log.warn("Image filter received null value");
            return "";
        }

        String source = coerceSource(var);
        if (source == null || source.isEmpty()) {
            log.warn("Image filter received empty source");
            return "";
        }

        try {
            byte[] imageBytes = loader.load(source);
            String key = "pic_" + UUID.randomUUID();
            imageStore.put(key, imageBytes);
            log.debug("Image loaded: {} -> {} ({} bytes)", ImageLoader.sanitizeUrl(source), key, imageBytes.length);
            return key;
        } catch (Exception e) {
            log.error("Failed to load image from: {}", ImageLoader.sanitizeUrl(source), e);
            return "";
        }
    }

    @SuppressWarnings("unchecked")
    private static String coerceSource(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) raw;
            for (String key : List.of("url", "src", "href", "path", "uri")) {
                Object v = map.get(key);
                if (v != null && !v.toString().isBlank()) {
                    return v.toString().trim();
                }
            }
            return null;
        }
        return raw.toString().trim();
    }
}
