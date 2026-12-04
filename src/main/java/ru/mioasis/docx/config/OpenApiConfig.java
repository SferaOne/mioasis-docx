package ru.mioasis.docx.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Конфигурация OpenAPI (Swagger) документации.
 */
@Configuration
public class OpenApiConfig {
    
    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
            .info(new Info()
                .title("Mioasis DOCX Render API")
                .version("1.0.0")
                .description("""
                    REST API для обработки шаблонов документов DOCX с поддержкой Jinja2-подобного синтаксиса.
                    \s
                    Поддерживаемые возможности:
                    \s
                    - Замена переменных: `{{ variable }}`, `{{ object.property }}`
                    - Циклы: `{% for item in items %}...{% endfor %}`
                    - Условные операторы: `{% if condition %}...{% endif %}`
                    - Включение файлов: `{% include file.docx %}`
                    - Импорт блоков: `{% from file.docx import block_name %}`
                    - Markdown текст: `{{md variable }}` (GFM-таблицы, зачёркивание, автолинки)
                    - HTML контент: `{{html variable }}`
                    - Изображения: `{{ variable | image }}` (HTTP, S3, FTP, local, data URI)
                    - Модификаторы: `{%fn upper(name) %}`, `{%fn date(pattern, value) %}`, и др.
                    \s
                    Обрабатывается только формат `.docx`.
                    """)
                .contact(new Contact()
                    .name("Mioasis Support")
                    .email("support@mioasis.ru")
                    .url("https://github.com/mioasis/mioasis-java"))
                .license(new License()
                    .name("MIT License")
                    .url("https://opensource.org/licenses/MIT"))
            )
            .servers(List.of(
                new Server()
                    .url("http://localhost:8080")
                    .description("Local server")
            ));
    }
}
