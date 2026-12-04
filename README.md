# Mioasis Java

REST API сервис на Spring Boot для обработки шаблонов документов DOCX с поддержкой Jinja2-подобного синтаксиса.

Обрабатывается только формат `.docx` (Microsoft Word). Поддержка XLSX удалена.

## Возможности

- **Pipeline архитектура** — теги обрабатываются цепочкой стратегий (`TagStrategy`)
- **Обработка на уровне XML** — рендеринг через Jinjava внутри ZIP-архива DOCX, обход ограничений Apache POI
- **Богатый синтаксис шаблонов** — переменные, циклы, условия, include/import, Markdown, HTML, изображения
- **Модификаторы значений** — форматирование дат и чисел, регистр, объединение списков
- **REST API + Swagger UI** — обработка шаблонов по HTTP
- **Локализация ошибок** (`en`/`ru`) с выводом в документ как комментарии Word

## Требования

- Java 21+
- Gradle 8+

## Быстрый старт

```bash
./gradlew build      # сборка + тесты
./gradlew bootRun    # запуск на http://localhost:8080
```

Обработка шаблона через API:

```bash
curl -X POST http://localhost:8080/api/templates/process \
  -F "template=@templates/template.docx" \
  -F 'data={"company": "My Company", "items": [{"name": "Item 1", "value": "100"}]}' \
  -o output.docx
```

При запуске `bootRun` автоматически срабатывает `ExampleRunner`, который обрабатывает `templates/template.docx` и записывает результат в `output/example-output.docx`.

## Документация

- [Быстрый старт](docs/quickstart.md) — от сборки до первого документа
- [Синтаксис шаблонов](docs/template-syntax.md) — справочник тегов и примеры
- [Модификаторы значений](docs/modifiers.md) — функции преобразования значений
- [REST API](docs/api-reference.md) — справочник эндпоинтов
- [Конфигурация](docs/configuration.md) — параметры приложения и изображений
- [Разработка](docs/development.md) — устройство движка, добавление стратегий и модификаторов
- [Устранение неполадок](docs/troubleshooting.md) — диагностика по симптомам
- [Архитектура](docs/ARCHITECTURE.md) — концепция и структура проекта

## Пример шаблона

Содержимое `templates/template.docx`:

```
Company: {{ company }}
Date: {{ date }}

{% for item in items %}
  {{ item.name }} — {{ item.value }}
{% endfor %}

{%fn date("yyyy MMMM d", {{date}}) %}
{{ stamp | image }}
```

Полный список тегов и примеры — в [справочнике синтаксиса](docs/template-syntax.md).

## Структура проекта

```
mioasis-docx/
├── templates/                        # Шаблоны (.docx, .md) и картинки
├── output/                           # Результаты обработки
├── docs/                             # Документация
└── src/
    ├── main/java/ru/mioasis/docx/
    │   ├── MioasisDocxApplication.java       # Точка входа Spring Boot
    │   ├── ExampleRunner.java            # Демо-обработка при запуске
    │   ├── api/                          # REST API и DTO
    │   │   ├── TemplateController.java
    │   │   └── dto/
    │   │       ├── ProcessTemplateRequest.java
    │   │       └── ProcessTemplateResponse.java
    │   ├── config/                       # OpenAPI/Swagger
    │   │   └── OpenApiConfig.java
    │   ├── document/                     # Абстракция документов
    │   │   ├── Document.java
    │   │   └── docx/
    │   │       ├── DocxDocument.java
    │   │       └── DocxProcessor.java
    │   └── engine/                       # Движок обработки
    │       ├── TemplateEngine.java
    │       ├── pipeline/                 # Pipeline инфраструктура
    │       │   ├── TagStrategy.java
    │       │   ├── PipelineContext.java
    │       │   ├── EngineError.java
    │       │   ├── ErrorRenderer.java
    │       │   └── ErrorMessages.java
    │       ├── tag/                      # Стратегии тегов
    │       │   ├── includes/             # {% include %}, {% from %}
    │       │   ├── jinjava/              # Jinja2 рендеринг
    │       │   ├── markdown/             # Markdown
    │       │   ├── html/                 # HTML
    │       │   ├── image/                # Изображения
    │       │   ├── modifier/             # Модификаторы значений
    │       │   ├── placeholder/          # Placeholder (отключена)
    │       │   └── loops/                # Loops (отключена)
    │       └── utils/                    # Утилиты
    │           ├── HtmlToXwpf.java
    │           └── CellCopier.java
    └── test/java/ru/mioasis/docx/        # JUnit 5 тесты
```

## Лицензия

MIT
