package ru.mioasis.docx;

import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.context.annotation.*;
import ru.mioasis.docx.engine.TemplateEngine;

/**
 * Пример использования TemplateEngine
 */
@Configuration
@EnableAutoConfiguration
public class ExampleRunner implements ApplicationRunner {
    
    @Value("${mioasis.errors.language:en}")
    private String errorLanguage;
    
    @Override
    public void run(ApplicationArguments args) throws Exception {
        // Создаём данные для шаблона
        Map<String, Object> data = new HashMap<>();
        data.put("company", "My Company");
        data.put("date", "2024-01-15");
        
        // Создаём список элементов для loop
        List<Map<String, String>> items = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            Map<String, String> item = new HashMap<>();
            item.put("name", "Item " + i);
            item.put("value", String.valueOf(i * 100));
            items.add(item);
        }
        data.put("items", items);
        
        // Создаём markdown текст
        data.put("paragraph_5", "**Bold text** and *italic text* in markdown | Month | Savings |\n" +
                "| -------- | ------- |\n" +
                "| January | $250 |\n" +
                "| February | $80 |\n" +
                "| March | $420 |");
        
        // Изображения: путь к файлу или URL
        // data.put("stamp", "pictures/stamp.png");
        // data.put("sign", "https://example.com/pictures/sign.png");
        data.put("stamp", "templates/pictures/stamp.png");
        data.put("sign", "templates/pictures/sign.png");
        data.put("value", 25);
        data.put("value_1", "success_25");
        data.put("value_2", "success_str");
        data.put("value_3", "default");
        data.put("number", 3);
        data.put("a", 5);
        data.put("b", 3);
        data.put("c", 10);
        data.put("total", "45673.23456");
        data.put("userName", "joHn dOe");
        data.put("userSurname", "Tornton");
        //data.put("sign", "templates/sign.png");
        data.put("paragraph_6", "<p><b>Heloo</b>world <i>piece and shit</i></p><p>Trakgdjhfgashlkg</p>");
        data.put("paragraph_7", "    <table>\n" +
                "      <tr>\n" +
                "        <td>Наименование</td>\n" +
                "        <td>Some value</td>\n" +
                "      </tr>\n" +
                "      <tr>\n" +
                "        <td>Item 255</td>\n" +
                "        <td>255</td>\n" +
                "      </tr>\n" +
                "      <tr>\n" +
                "        <td>Item 768</td>\n" +
                "        <td>Абырвалг</td>\n" +
                "      </tr>\n" +
                "      <tr>\n" +
                "        <td>Item 876</td>\n" +
                "        <td>767</td>\n" +
                "      </tr>\n" +
                "      <tr>\n" +
                "        <td>Item 143</td>\n" +
                "        <td>09567</td>\n" +
                "      </tr>\n" +
                "    </table>");
        
        // Путь к шаблону (должен существовать)
        Path templatePath = Paths.get("./templates/template.docx");
        if (!Files.exists(templatePath)) {
            System.out.println("Template not found: " + templatePath);
            System.out.println("Creating example template structure...");
            createExampleTemplate(templatePath);
        }
        
        // Создаём выходной файл
        Path outputPath = Paths.get("./output/example-output.docx");
        Files.createDirectories(outputPath.getParent());
        
        // Обрабатываем шаблон
        try {
            TemplateEngine engine = new TemplateEngine(templatePath, data)
                .withErrorLanguage(errorLanguage);
            Path resultPath = engine.process(outputPath);
            System.out.println("Template processed successfully: " + resultPath);
        } catch (Exception e) {
            System.err.println("Error processing template: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * Создаёт пример структуры шаблона (для демонстрации)
     */
    private void createExampleTemplate(Path templatePath) {
        System.out.println("Example template structure:");
        System.out.println("{{company}}");
        System.out.println("Date: {{date}}");
        System.out.println();
        System.out.println("Table with loop:");
        System.out.println("{%tr for item in items %}");
        System.out.println("  {{item.name}} - {{item.value}}");
        System.out.println("{%tr endfor %}");
        System.out.println();
        System.out.println("Include:");
        System.out.println("{% include note.docx %}");
        System.out.println();
        System.out.println("Import block:");
        System.out.println("{% from part_2.docx import block_2 %}");
        System.out.println();
        System.out.println("Markdown:");
        System.out.println("{{md paragraph_5}}");
    }
}
