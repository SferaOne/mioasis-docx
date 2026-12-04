package ru.mioasis.docx.engine;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import ru.mioasis.docx.engine.pipeline.EngineError;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.tag.includes.IncludeStrategy;
import ru.mioasis.docx.engine.tag.markdown.MarkdownStrategy;
import ru.mioasis.docx.engine.tag.html.HtmlStrategy;
import ru.mioasis.docx.engine.tag.image.ImageStrategy;
import ru.mioasis.docx.engine.tag.jinjava.JinjavaStrategy;
import ru.mioasis.docx.engine.tag.modifier.ModifierStrategy;
import ru.mioasis.docx.engine.tag.modifier.FnBlockPreprocessorStrategy;
// LoopStrategy и PlaceholderStrategy отключены — заменены на JinjavaStrategy.
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.ErrorRenderer;

/**
 * Основной движок обработки шаблонов.
 * Собирает pipeline стратегий на основе анализа содержимого шаблона
 * и выполняет их последовательно.
 */
@Slf4j
@RequiredArgsConstructor
public class TemplateEngine {
    
    private final Path templatePath;
    private final Map<String, Object> data;
    private final List<TagStrategy> customStrategies;
    private String errorLanguage = "en";

    public TemplateEngine(Path templatePath, Map<String, Object> data) {
        this.templatePath = templatePath;
        this.data = data != null ? data : new HashMap<>();
        this.customStrategies = new ArrayList<>();
    }

    /**
     * Добавляет пользовательскую стратегию
     */
    public TemplateEngine withStrategy(TagStrategy strategy) {
        if (strategy != null) {
            customStrategies.add(strategy);
        }
        return this;
    }

    /**
     * Устанавливает язык сообщений об ошибках (en или ru).
     */
    public TemplateEngine withErrorLanguage(String language) {
        this.errorLanguage = language != null ? language : "en";
        return this;
    }
    
    /**
     * Определяет формат документа по расширению файла
     */
    private PipelineContext.DocumentFormat detectFormat() {
        String fileName = templatePath.getFileName().toString().toLowerCase();
        if (fileName.endsWith(".docx")) {
            return PipelineContext.DocumentFormat.DOCX;
        } else {
            throw new IllegalArgumentException("Unsupported template format: " + fileName);
        }
    }
    
    /**
     * Анализирует шаблон и определяет, какие стратегии нужны
     */
    private List<TagStrategy> determineStrategies(Path templatePath, PipelineContext.DocumentFormat format) {
        List<TagStrategy> strategies = new ArrayList<>();
        
        try {
            String content = extractTemplateContent(templatePath, format);
            Set<String> tags = extractTags(content);
            
            log.debug("Detected tags in template: {}", tags);
            log.debug("Template content length={}, has '{{%fn': {}", content.length(), content.contains("{%fn"));
            
            // Include: {% include file.docx %} или {% from file.docx import block %}
            if (tags.contains("include")) {
                strategies.add(new IncludeStrategy());
            }
            
            // Markdown: {{md variable }}
            if (tags.contains("markdown")) {
                strategies.add(new MarkdownStrategy());
            }

            // HTML: {{html variable }}
            if (tags.contains("html")) {
                strategies.add(new HtmlStrategy());
            }
            
            // Jinjava: стандартные теги {{ var }}, {% for %}, {% if %}
            // Jinjava обрабатывает placeholder и loop теги через сырой XML
            if (tags.contains("placeholder") || tags.contains("loop") || tags.contains("jinjava")) {
                strategies.add(new JinjavaStrategy());
            }
            
            // Image: {{ variable | image }} — обработка изображений после Jinjava
            if (tags.contains("image")) {
                strategies.add(new ImageStrategy());
            }
            
            // Modifier: {%fn modifierName(args) %} — преобразование значений
            if (tags.contains("modifier")) {
                strategies.add(new FnBlockPreprocessorStrategy());
                strategies.add(new ModifierStrategy());
            }
/*
// Condition: {% if %}, {% elif %}, {% else %}, {% endif %}
            if (tags.contains("condition")) {
                strategies.add(new ConditionStatementStrategy());
            }

            // Choice: {% switch %}, {% case %}, {% default %}, {% endswitch %}
            if (tags.contains("choice")) {
                strategies.add(new ChoiceStatementStrategy());
            }
*/
            // --- Отключённые стратегии (заменены Jinjava) ---
            // LoopStrategy и PlaceholderStrategy остаются в коде, но не добавляются в pipeline.
            // Для их включения уберите jinjava и раскомментируйте:
            // if (tags.contains("loop")) { strategies.add(new LoopStrategy()); }
            // if (tags.contains("placeholder")) { strategies.add(new PlaceholderStrategy()); }
            
        } catch (IOException e) {
            log.warn("Could not analyze template, adding default strategies: {}", e.getMessage());
            strategies.add(new IncludeStrategy());
            strategies.add(new MarkdownStrategy());
            strategies.add(new HtmlStrategy());
            strategies.add(new JinjavaStrategy());
            strategies.add(new ImageStrategy());
            strategies.add(new FnBlockPreprocessorStrategy());
            strategies.add(new ModifierStrategy());
//            strategies.add(new ChoiceStatementStrategy());
        }
        
        // Добавляем пользовательские стратегии
        strategies.addAll(customStrategies);
        
        return strategies;
    }
    
    /**
     * Извлекает содержимое шаблона для анализа
     */
    private String extractTemplateContent(Path templatePath, PipelineContext.DocumentFormat format) throws IOException {
        if (format == PipelineContext.DocumentFormat.DOCX) {
            return extractDocxContent(templatePath);
        } else {
            throw new IllegalArgumentException("Unsupported template format: " + format);
        }
    }
    
    private String extractDocxContent(Path templatePath) throws IOException {
        if (!Files.exists(templatePath)) {
            throw new FileNotFoundException("Template file not found: " + templatePath.toAbsolutePath());
        }
        // Извлекаем текст из DOCX для анализа тегов
        try (var zip = new java.util.zip.ZipInputStream(new FileInputStream(templatePath.toFile()))) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().equals("word/document.xml")) {
                    String xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    String text = extractPlainTextFromXml(xml);
                    // Извлекаем значения атрибутов name="..." для обнаружения тегов
                    // изображений ({{ var | image }} находится в атрибуте name, а не в <w:t>)
                    Matcher nameAttrMatcher = Pattern.compile("name=\"([^\"]+)\"").matcher(xml);
                    while (nameAttrMatcher.find()) {
                        text += " " + nameAttrMatcher.group(1);
                    }
                    // Добавляем сырой XML для обнаружения {%fn — он не разбивается Word'ом
                    // в сыром XML {%fn сохраняется как единая строка
                    text += " " + xml;
                    
                    // Логируем для отладки
                    log.debug("extractDocxContent: plain text length={}, has '{{%fn': {}", 
                        extractPlainTextFromXml(xml).length(), xml.contains("{%fn"));
                    return text;
                }
            }
        }
        return "";
    }
    
    /**
     * Извлекает plain text из XML, удаляя все теги.
     * Необходимо потому что Word разбивает теги по разным XML-ранам:
     * <w:t>{</w:t></w:r><w:r><w:t>%tr for ...</w:t>
     * В сыром XML строка "{%tr" не найдётся, но после очистки — найдётся.
     */
    private String extractPlainTextFromXml(String xml) {
        // Извлекаем текст из <w:t> тегов (DOCX)
        StringBuilder text = new StringBuilder();
        Pattern tPattern = Pattern.compile("<w?:?t[^>]*>(.*?)</w?:?t>", Pattern.DOTALL);
        Matcher m = tPattern.matcher(xml);
        while (m.find()) {
            text.append(m.group(1));
        }
        return text.toString();
    }
    
    /**
     * Извлекает уникальные теги из содержимого
     */
    private Set<String> extractTags(String content) {
        Set<String> tags = new HashSet<>();
        
        // Placeholder: {{ variable }} (включая jinjava {{ var }})
        if (content.contains("{{")) {
            tags.add("placeholder");
            tags.add("jinjava");
        }
        
        // Loop: {%tr for ... %} (старый формат) или {% for ... %} (jinjava)
        if (content.contains("{%tr") || content.contains("{%tc") || content.contains("{% for")) {
            tags.add("loop");
            tags.add("jinjava");
        }
        
        // Jinjava: {% if ... %}, {% endif %}, {% endfor %}
        if (content.contains("{% if") || content.contains("{% endif") || content.contains("{% endfor")) {
            tags.add("jinjava");
        }
        
        // Include: {% include ... %} или {% from ... import ... %}
        if (content.contains("{% include") || content.contains("{% from")) {
            tags.add("include");
        }
        
        // Markdown: {{md variable }}
        if (content.contains("{{md")) {
            tags.add("markdown");
        }

        // HTML: {{html variable }}
        if (content.contains("{{html")) {
            tags.add("html");
        }

        // Image: {{ variable | image }} — фильтр изображений
        if (content.contains("| image") || content.contains("|image")) {
            tags.add("image");
        }

        // Modifier: {%fn modifierName(args) %} — преобразование значений
        if (content.contains("{%fn")) {
            tags.add("modifier");
        }
/*
        // Choice: {% switch %}, {%switch %} — с пробелом или без
        if (content.contains("{% switch") || content.contains("{%switch")) {
            tags.add("choice");
        }
*/
        return tags;
    }
    
    /**
     * Обрабатывает шаблон и возвращает путь к результирующему файлу
     */
    public Path process(Path outputPath) throws IOException {
        log.info("Processing template: {}", templatePath);
        
        PipelineContext.DocumentFormat format = detectFormat();
        List<TagStrategy> strategies = determineStrategies(templatePath, format);
        
        // Создаём документ
        DocxDocument document = new DocxDocument(templatePath);
        
        // Собираем pipeline из стратегий
        PipelineContext context = PipelineContext.builder()
            .data(data)
            .document(document)
            .format(format)
            .strategies(strategies)
            .errorLanguage(errorLanguage)
            .build();
        
        // Выполняем pipeline — стратегии вызываются автоматически в порядке приоритета
        context.execute();
        
        // Рендерим ошибки в документ
        renderErrors(context, document);
        
        // Сохраняем результат
        document.save(outputPath);
        
        log.info("Template processed successfully: {}", outputPath);
        return outputPath;
    }
    
    /**
     * Рендерит накопленные ошибки в документ.
     * Для DOCX — добавляет как комментарии, привязанные к строкам.
     */
    private void renderErrors(PipelineContext context, Object document) {
        List<EngineError> errors = context.getErrors();
        if (errors == null || errors.isEmpty()) {
            return;
        }
        
        log.info("Rendering {} error(s) into document", errors.size());
        
        ErrorRenderer errorRenderer = new ErrorRenderer(errors, context.getErrorLanguage());
        
        try {
            if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
                DocxDocument docxDoc = (DocxDocument) document;
                errorRenderer.renderErrorsInDocx(docxDoc);
            }
        } catch (Exception e) {
            log.error("Failed to render errors in document: {}", e.getMessage(), e);
        }
    }
}
